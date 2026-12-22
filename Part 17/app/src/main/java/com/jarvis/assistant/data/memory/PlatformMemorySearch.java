package com.jarvis.assistant.data.memory;

import android.annotation.TargetApi;
import android.app.appsearch.AppSearchBatchResult;
import android.app.appsearch.AppSearchManager;
import android.app.appsearch.AppSearchResult;
import android.app.appsearch.AppSearchSchema;
import android.app.appsearch.AppSearchSession;
import android.app.appsearch.BatchResultCallback;
import android.app.appsearch.GenericDocument;
import android.app.appsearch.PutDocumentsRequest;
import android.app.appsearch.SearchResult;
import android.app.appsearch.SearchResults;
import android.app.appsearch.SearchSpec;
import android.app.appsearch.SetSchemaRequest;
import android.app.appsearch.SetSchemaResponse;
import android.content.Context;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * API 31+ private, short-lived index pilot. Only ephemeral keyed word digests and
 * snapshot ordinals enter AppSearch. Room remains the source of truth.
 * This blocking, deadline-bounded method must run on a background thread.
 */
@androidx.annotation.RequiresApi(31)
@TargetApi(31)
public final class PlatformMemorySearch {
    public static final int MAX_DOCUMENTS = 128;
    private static final String DB = "jarvis_memory_pilot_v1";
    private static final String TYPE = "MemoryTerms";
    private static final String TOKENS = "tokens";
    private static final Executor DIRECT = Runnable::run;
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private PlatformMemorySearch() {}

    /** Null means unavailable, busy, failed or past the deadline. Never log query data. */
    public static Set<Integer> search(Context context, List<List<String>> documents, List<String> query) {
        if (documents.isEmpty() || documents.size() > MAX_DOCUMENTS || query.size() < 2 ||
                query.size() > 8 || !BUSY.compareAndSet(false, true)) return null;
        AppSearchSession session = null;
        SearchResults results = null;
        CompletableFuture<AppSearchSession> opened = new CompletableFuture<>();
        String namespace = UUID.randomUUID().toString();
        SearchSpec spec = null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1800);
        try {
            spec = new SearchSpec.Builder()
                    .addFilterNamespaces(namespace).addFilterSchemas(TYPE)
                    .setTermMatch(SearchSpec.TERM_MATCH_EXACT_ONLY).setResultCountPerPage(32).build();
            AppSearchManager manager = context.getSystemService(AppSearchManager.class);
            if (manager == null) return null;
            manager.createSearchSession(new AppSearchManager.SearchContext.Builder(DB).build(), DIRECT, result -> {
                if (result.isSuccess()) {
                    AppSearchSession value = result.getResultValue();
                    if (!opened.complete(value)) value.close();
                } else opened.completeExceptionally(new IllegalStateException("AppSearch unavailable"));
            });
            session = await(opened, deadline);
            AppSearchSchema schema = new AppSearchSchema.Builder(TYPE)
                    .addProperty(new AppSearchSchema.StringPropertyConfig.Builder(TOKENS)
                            .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_REPEATED)
                            .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_EXACT_TERMS)
                            .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_PLAIN)
                            .build()).build();
            SetSchemaRequest schemaRequest = new SetSchemaRequest.Builder().addSchemas(schema)
                    .setSchemaTypeDisplayedBySystem(TYPE, false).build();
            CompletableFuture<AppSearchResult<SetSchemaResponse>> schemaFuture = new CompletableFuture<>();
            session.setSchema(schemaRequest, DIRECT, DIRECT, schemaFuture::complete);
            checked(await(schemaFuture, deadline));

            // A new key per query means even a delayed/failed cleanup leaves no reusable
            // plaintext word dictionary, stable user identifiers, or key in the index.
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            java.util.Arrays.fill(key, (byte) 0);
            List<GenericDocument> docs = new ArrayList<>();
            for (int i = 0; i < documents.size(); i++) {
                List<String> words = documents.get(i);
                if (words.isEmpty()) continue;
                String[] hashed = new String[words.size()];
                for (int j = 0; j < words.size(); j++) hashed[j] = digest(mac, words.get(j));
                docs.add(new GenericDocument.Builder<>(namespace, Integer.toString(i), TYPE)
                        .setTtlMillis(60_000L).setPropertyString(TOKENS, hashed).build());
            }
            if (docs.isEmpty()) return new HashSet<>();
            CompletableFuture<AppSearchBatchResult<String, Void>> put = new CompletableFuture<>();
            session.put(new PutDocumentsRequest.Builder().addGenericDocuments(docs).build(), DIRECT,
                    new BatchResultCallback<String, Void>() {
                        @Override public void onResult(AppSearchBatchResult<String, Void> result) { put.complete(result); }
                        @Override public void onSystemError(Throwable error) {
                            put.completeExceptionally(new IllegalStateException("AppSearch put failed"));
                        }
                    });
            if (!await(put, deadline).isSuccess()) return null;
            List<String> expr = new ArrayList<>();
            for (String word : query) expr.add(digest(mac, word));
            results = session.search(String.join(" ", expr), spec);
            Set<Integer> found = new HashSet<>();
            // Read up to five 32-result pages (including a final empty page).
            for (int page = 0; page < 5; page++) {
                CompletableFuture<AppSearchResult<List<SearchResult>>> next = new CompletableFuture<>();
                results.getNextPage(DIRECT, next::complete);
                List<SearchResult> items = checked(await(next, deadline));
                if (items.isEmpty()) return found;
                for (SearchResult item : items) {
                    GenericDocument doc = item.getGenericDocument();
                    if (!namespace.equals(doc.getNamespace())) continue;
                    int ordinal = Integer.parseInt(doc.getId());
                    if (ordinal >= 0 && ordinal < documents.size()) found.add(ordinal);
                }
            }
            return null; // never treat a potentially truncated page set as complete
        } catch (Exception ignored) {
            return null;
        } finally {
            // Cancel a late session open, and close any value that completed after our timeout.
            if (session == null) {
                if (!opened.cancel(false) && !opened.isCompletedExceptionally()) {
                    try { AppSearchSession late = opened.getNow(null); if (late != null) late.close(); }
                    catch (Exception ignored) {}
                }
            }
            if (results != null) try { results.close(); } catch (Exception ignored) {}
            if (session != null) {
                try {
                    CompletableFuture<AppSearchResult<Void>> removed = new CompletableFuture<>();
                    if (spec != null) {
                        session.remove("", spec, DIRECT, removed::complete);
                        removed.get(250, TimeUnit.MILLISECONDS);
                    }
                } catch (Exception ignored) {
                    // Unique namespace + short TTL + discarded key remain the fallback cleanup.
                } finally { try { session.close(); } catch (Exception ignored) {} }
            }
            BUSY.set(false);
        }
    }

    private static <T> T await(CompletableFuture<T> future, long deadline) throws Exception {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new TimeoutException();
        return future.get(remaining, TimeUnit.NANOSECONDS);
    }

    private static <T> T checked(AppSearchResult<T> result) {
        if (!result.isSuccess()) throw new IllegalStateException("AppSearch operation failed");
        return result.getResultValue();
    }

    private static String digest(Mac mac, String word) {
        byte[] data = mac.doFinal(word.getBytes(StandardCharsets.UTF_8));
        char[] output = new char[25]; // short ASCII token, 96 bits + letter prefix
        output[0] = 'h';
        for (int i = 0; i < 12; i++) {
            output[1 + 2 * i] = HEX[(data[i] & 0xff) >>> 4];
            output[2 + 2 * i] = HEX[data[i] & 15];
        }
        return new String(output);
    }
}

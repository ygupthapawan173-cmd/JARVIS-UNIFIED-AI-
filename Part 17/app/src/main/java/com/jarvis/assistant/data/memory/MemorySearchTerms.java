package com.jarvis.assistant.data.memory;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded, locale-independent word matching; never interpret search operators or wildcards. */
public final class MemorySearchTerms {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern SAFE_QUERY = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\s]+");
    private static final int MAX_FIELD_CHARS = 2048;
    private static final int MAX_WORDS = 128;
    private MemorySearchTerms() {}

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    public static List<String> query(String input) {
        if (input == null || input.length() > 160) return new ArrayList<>();
        String clean = normalize(input.trim());
        if (!SAFE_QUERY.matcher(clean).matches()) return new ArrayList<>();
        List<String> words = words(clean);
        return words.size() >= 2 && words.size() <= 8 ? words : new ArrayList<>();
    }

    public static List<String> words(String... fields) {
        Set<String> unique = new LinkedHashSet<>();
        for (String field : fields) {
            if (field == null) continue;
            Matcher m = WORD.matcher(normalize(field.substring(0, Math.min(field.length(), MAX_FIELD_CHARS))));
            while (m.find() && unique.size() < MAX_WORDS) unique.add(m.group());
            if (unique.size() >= MAX_WORDS) break;
        }
        return new ArrayList<>(unique);
    }

    public static boolean matches(List<String> document, List<String> query) {
        return query.size() >= 2 && document.containsAll(query);
    }
}

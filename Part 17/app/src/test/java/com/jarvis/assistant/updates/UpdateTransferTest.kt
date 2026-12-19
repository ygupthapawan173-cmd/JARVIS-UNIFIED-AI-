package com.jarvis.assistant.updates

import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateTransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes = ByteArray(150001) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private val asset = JSONObject().put("size", bytes.size).put("sha256", sha)

    @Test fun reuseRechecksIdentityAndDamagedCacheIsReplaced() = runBlocking {
        var requests = 0
        var identities = 0
        val progress = mutableListOf<Int>()
        suspend fun download() = UpdateTransfer.obtain(folder.root, asset, { file ->
            requests++
            UpdateTransfer.copy(bytes.inputStream(), file, bytes.size.toLong()) { progress.add(it) }
        }, { identities++ })
        val first = download()
        assertEquals(listOf(43, 87, 100), progress)
        assertEquals(first, download())
        assertEquals(1, requests)
        assertEquals(2, identities)
        first.writeBytes(ByteArray(bytes.size))
        assertArrayEquals(bytes, download().readBytes())
        assertEquals(2, requests)
        assertEquals(3, identities)
        val rejected = runCatching {
            UpdateTransfer.obtain(folder.root, asset, { requests++ }, { throw IllegalArgumentException("signer") })
        }
        assertTrue(rejected.isFailure)
        assertFalse(first.exists())
        assertEquals(2, requests)
    }

    @Test fun partialInterruptedAndUnsignedFilesAreNeverRetained() = runBlocking {
        for (kind in 0..4) {
            val result = runCatching {
                UpdateTransfer.obtain(folder.root, asset, { file ->
                    when (kind) {
                        0 -> file.writeBytes(bytes.copyOf(5))
                        1 -> { file.writeBytes(bytes); throw CancellationException("stop") }
                        2 -> UpdateTransfer.copy(bytes.inputStream(), file, 100) {}
                        3 -> file.writeBytes(ByteArray(bytes.size))
                        else -> file.writeBytes(bytes)
                    }
                }, { error("Rejected package identity") })
            }
            assertTrue(result.isFailure)
            assertEquals(0, folder.root.listFiles()!!.size)
        }
    }

    @Test fun cancellationInterruptsBlockedHttpCall() = runBlocking {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val base = OkHttpClient().newCall(Request.Builder().url("https://example.invalid/").build())
        val call = object : Call by base {
            override fun execute(): Response {
                started.countDown()
                cancelled.await(5, TimeUnit.SECONDS)
                throw IOException("Stopped")
            }
            override fun cancel() { cancelled.countDown() }
        }
        val job = launch(Dispatchers.IO) { call.readUpdate { it.code } }
        assertTrue(started.await(3, TimeUnit.SECONDS))
        job.cancel()
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
        job.join()
        assertTrue(job.isCancelled)
    }
}

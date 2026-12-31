package com.jarvis.assistant.updates

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Response
import org.json.JSONObject

/** Called on Dispatchers.IO. Cancelling the owning view also interrupts a blocked socket read. */
internal suspend fun <T> Call.readUpdate(read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        if (continuation.isActive) {
            continuation.resumeWith(runCatching { execute().use(read) })
        }
    }

internal object UpdateTransfer {
    fun copy(input: InputStream, file: File, expected: Long, progress: (Int) -> Unit) {
        var size = 0L
        var last = -1
        file.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                require(size <= expected) { "APK is larger than expected" }
                out.write(buffer, 0, count)
                val percent = (size * 100 / expected).toInt()
                if (percent != last) {
                    last = percent
                    progress(percent)
                }
            }
        }
    }

    private suspend fun verifyBytes(file: File, asset: JSONObject) {
        val digest = MessageDigest.getInstance("SHA-256")
        val ctx = currentCoroutineContext()
        require(file.length() == asset.getLong("size")) { "Incomplete APK. Retry the update." }
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ctx.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        UpdateManifest.verifyPayload(asset, file.length(), hash)
    }

    /** Serialized by SecureApkUpdater. Always check both the bytes and Android package identity. */
    suspend fun obtain(
        directory: File, asset: JSONObject,
        fetch: suspend (File) -> Unit, verifyIdentity: (File) -> Unit
    ): File {
        val hash = asset.getString("sha256")
        require(hash.matches(Regex("[a-f0-9]{64}")))
        val cached = File(directory, "jarvis-$hash.apk")
        directory.listFiles()?.filter { it.isFile && it.name.startsWith("jarvis-") &&
            (it.extension == "part" || (it.extension == "apk" && it != cached &&
                System.currentTimeMillis() - it.lastModified() > 86_400_000L)) }?.forEach { it.delete() }
        if (cached.isFile) {
            val intact = try {
                verifyBytes(cached, asset)
                true
            } catch (e: IllegalArgumentException) {
                cached.delete()
                false
            }
            if (intact) {
                try {
                    verifyIdentity(cached)
                } catch (e: Exception) {
                    cached.delete()
                    throw e
                }
                return cached
            }
        }
        val free = directory.usableSpace
        require(free == 0L || asset.getLong("size") <= free - 8L * 1024 * 1024) {
            "Insufficient free space for the APK. Free storage and retry."
        }
        val partial = File.createTempFile("jarvis-", ".part", directory)
        try {
            fetch(partial)
            currentCoroutineContext().ensureActive()
            verifyBytes(partial, asset)
            check(partial.renameTo(cached)) { "Cannot save the downloaded APK" }
            try {
                verifyIdentity(cached)
            } catch (e: Exception) {
                cached.delete()
                throw e
            }
            return cached
        } finally {
            partial.delete()
        }
    }
}

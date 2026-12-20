package com.jarvis.assistant.pro

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Limit the bytes read, rather than loading a potentially huge document and then truncating it. */
internal object PluginImportLimits {
    const val MAX_BYTES = 2_000_000

    fun readUtf8(input: InputStream, limit: Int = MAX_BYTES): String {
        require(limit in 1..MAX_BYTES) { "Invalid plugin import size limit." }
        val out = ByteArrayOutputStream(minOf(limit, 8192))
        val buffer = ByteArray(8192)
        while (true) {
            val remaining = limit - out.size()
            val n = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
            if (n < 0) break
            if (n == 0) {
                val single = input.read()
                if (single < 0) break
                require(remaining > 0) { "Plugin file exceeds the size limit." }
                out.write(single)
            } else {
                require(n <= remaining) { "Plugin file exceeds the size limit." }
                out.write(buffer, 0, n)
            }
        }
        return PluginUtf8.decode(out.toByteArray())
    }
}

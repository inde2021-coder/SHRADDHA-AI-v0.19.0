package com.Lia.assistant.data

import okhttp3.ResponseBody
import java.io.IOException

/** Reads provider/backend responses with a hard byte ceiling, including unknown-length streams. */
object BoundedHttpResponse {
    const val DEFAULT_MAX_BYTES = 1_048_576

    @Throws(IOException::class)
    fun read(body: ResponseBody?, maxBytes: Int = DEFAULT_MAX_BYTES): String {
        if (body == null) return ""
        require(maxBytes in 1..4_194_304) { "Invalid HTTP response size limit." }
        if (body.contentLength() > maxBytes.toLong()) {
            throw IOException("HTTP response exceeded the configured size limit.")
        }
        val input = body.byteStream()
        val scratch = ByteArray(8_192)
        val output = ByteArray(maxBytes + 1)
        var total = 0
        try {
            while (true) {
                val count = input.read(scratch, 0, minOf(scratch.size, output.size - total))
                if (count < 0) break
                if (count == 0) continue
                if (count > maxBytes - total) {
                    throw IOException("HTTP response exceeded the configured size limit.")
                }
                System.arraycopy(scratch, 0, output, total, count)
                total += count
            }
            return String(output, 0, total, Charsets.UTF_8)
        } finally {
            scratch.fill(0)
            output.fill(0)
            runCatching { input.close() }
        }
    }
}

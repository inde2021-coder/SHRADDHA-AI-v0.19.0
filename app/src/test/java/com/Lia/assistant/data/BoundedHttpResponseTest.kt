package com.Lia.assistant.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class BoundedHttpResponseTest {
    @Test
    fun readsSmallResponse() {
        val body = "ok".toByteArray().toResponseBody("text/plain".toMediaType())
        assertEquals("ok", BoundedHttpResponse.read(body, 8))
    }

    @Test
    fun rejectsDeclaredOversizedResponse() {
        val body = ByteArray(16).toResponseBody("application/json".toMediaType())
        assertThrows(IOException::class.java) { BoundedHttpResponse.read(body, 8) }
    }

    @Test
    fun rejectsUnknownLengthStreamWhenItExceedsLimit() {
        val body = object : ResponseBody() {
            private val data = Buffer().write(ByteArray(16) { 65 })
            override fun contentType() = "text/plain".toMediaType()
            override fun contentLength() = -1L
            override fun source() = data
        }
        assertThrows(IOException::class.java) { BoundedHttpResponse.read(body, 8) }
    }
}

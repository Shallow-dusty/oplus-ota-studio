package dev.shallowdusty.oplusotastudio.ota

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

class HttpRangeReader(private val client: OkHttpClient, url: String) {
    private val request = Request.Builder().url(url)
        .header("User-Agent", "Mozilla/5.0 (Linux; Android 16) OPlusOTAStudio/2")
        .header("Accept-Encoding", "identity")
        .build()
    private val sizeLock = Mutex()
    private var cachedLength: Long? = null

    suspend fun length(): Long = sizeLock.withLock {
        cachedLength ?: fetch(0, 1, null) { input, size ->
            input.read()
            size
        }.also { cachedLength = it }
    }

    suspend fun readRange(offset: Long, length: Int): ByteArray {
        require(length >= 0)
        if (length == 0) return ByteArray(0)
        return useRange(offset, length.toLong()) { input ->
            ByteArray(length).also { DataInputStream(input).readFully(it) }
        }
    }

    suspend fun readRangeTo(offset: Long, length: Long, sink: OutputStream) {
        require(length >= 0)
        if (length > 0) useRange(offset, length) { it.copyTo(sink) }
    }

    internal suspend fun <T> useRange(offset: Long, length: Long, read: (InputStream) -> T): T {
        val size = length()
        require(offset >= 0 && length > 0 && offset <= size && length <= size - offset) { "Range outside file" }
        return fetch(offset, length, size) { input, _ -> read(input) }
    }

    private suspend fun <T> fetch(
        offset: Long, count: Long, expectedSize: Long?, read: (InputStream, Long) -> T,
    ): T {
        val end = offset + (count - 1)
        return client.newCall(request.newBuilder().header("Range", "bytes=$offset-$end").build()).consume { response ->
            if (response.code != 206) throw IOException("Expected HTTP 206 for Range, received ${response.code}")
            val parts = response.header("Content-Range")?.let(CONTENT_RANGE::matchEntire)?.groupValues
            val size = parts?.get(3)?.toLongOrNull()
            if (size == null || parts[1].toLongOrNull() != offset || parts[2].toLongOrNull() != end ||
                size <= end || (expectedSize != null && size != expectedSize)
            ) throw IOException("Invalid Content-Range")
            // The OPlus CDN sends raw bytes but mislabels their encoding as a charset.
            // Range boundaries and body length are still validated independently.
            val encoding = response.header("Content-Encoding")?.trim() ?: "identity"
            if (!encoding.equals("identity", true) && !encoding.equals("UTF-8", true)) {
                throw IOException("Range response is not identity encoded")
            }
            val declaredLength = response.body.contentLength()
            if (declaredLength != -1L && declaredLength != count) throw IOException("Invalid Range body length")
            val body = response.body.byteStream()
            val input = RangeInput(body, count)
            val result = read(input, size)
            if (input.remaining != 0L || body.read() != -1) throw IOException("Range body length mismatch")
            result
        }
    }

    private class RangeInput(private val input: InputStream, var remaining: Long) : InputStream() {
        override fun read(): Int {
            if (remaining == 0L) return -1
            val byte = input.read()
            if (byte == -1) throw EOFException("Truncated Range body")
            remaining--
            return byte
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (remaining == 0L) return -1
            val n = input.read(bytes, offset, minOf(remaining, length.toLong()).toInt())
            if (n == -1) throw EOFException("Truncated Range body")
            remaining -= n
            return n
        }
    }

    private companion object {
        val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
    }
}

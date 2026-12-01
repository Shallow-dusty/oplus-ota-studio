package dev.shallowdusty.oplusotastudio.ota

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RemoteZipAndMetadataTest {
    private val name = "META-INF/com/android/metadata"
    private val text = "post-timestamp=1700000000\npost-security-patch-level=2026-10-01\npre-device=device\nota-type=AB\n"

    @Test fun `reads stored and deflated metadata with a maximum ZIP comment`() = runBlocking<Unit> {
        for (stored in listOf(true, false)) {
            val zip = zipBytes(name, text.encodeToByteArray(), stored, "z".repeat(65535))
            MockWebServer().apply { start() }.use { server ->
                val ranges = servedBytes(server, zip)
                val remote = RemoteZipReader(ranges)
                assertNull(remote.findEntry("missing.bin"))
                assertEquals(if (stored) 0 else 8, remote.findEntry(name)?.compressionMethod)
                val meta = OtaMetadataReader(remote).read()!!
                assertEquals(Instant.ofEpochSecond(1700000000L), meta.buildTime)
                assertEquals("2026-10-01", meta.securityPatch)
                assertEquals("device", meta.preDevice)
                assertEquals("AB", meta.otaType)
            }
        }
    }

    @Test fun `ZIP64 record and extra fields locate a sparse entry above 6 GiB`() = runBlocking<Unit> {
        val bytes = text.encodeToByteArray()
        val fileName = name.encodeToByteArray()
        val local = le(30 + fileName.size + bytes.size) {
            putInt(0, 0x04034b50)
            putShort(26, fileName.size.toShort())
            position(30)
            put(fileName).put(bytes)
        }
        val localOffset = 6L * 1024 * 1024 * 1024 + 512
        val centralOffset = localOffset + local.size
        val cd = le(46 + fileName.size + 28) {
            putInt(0, 0x02014b50)
            putInt(20, -1)
            putInt(24, -1)
            putShort(28, fileName.size.toShort())
            putShort(30, 28)
            putInt(42, -1)
            position(46)
            put(fileName).putShort(1).putShort(24)
                .putLong(bytes.size.toLong()).putLong(bytes.size.toLong()).putLong(localOffset)
        }
        val end64Offset = centralOffset + cd.size
        val end = le(56 + 20 + 22) {
            putInt(0, 0x06064b50)
            putLong(4, 44)
            putLong(24, 1)
            putLong(32, 1)
            putLong(40, cd.size.toLong())
            putLong(48, centralOffset)
            putInt(56, 0x07064b50)
            putLong(64, end64Offset)
            putInt(72, 1)
            putInt(76, 0x06054b50)
            putInt(84, -1)
            putInt(88, -1)
            putInt(92, -1)
        }
        MockWebServer().apply { start() }.use { server ->
            val span = local + cd + end
            val sparse = servedRange(server, localOffset + span.size) { offset, count ->
                assertTrue(count <= 65557)
                ByteArray(count) { i ->
                    val index = offset + i - localOffset
                    if (index in 0 until span.size.toLong()) span[index.toInt()] else 0
                }
            }
            val zip = RemoteZipReader(sparse)
            val entry = zip.findEntry(name)!!
            assertEquals(localOffset, entry.localHeaderOffset)
            assertEquals(localOffset + 30 + fileName.size, entry.dataOffset)
            assertEquals(bytes.size.toLong(), entry.uncompressedSize)
            assertEquals("device", OtaMetadataReader(zip).read()?.preDevice)
        }
    }

    @Test fun `rejects ignored ranges and mismatched content range`() {
        MockWebServer().apply { start() }.use { server ->
            val reader = HttpRangeReader(OkHttpClient(), server.url("/ota.zip").toString())
            server.enqueue(MockResponse(code = 200, body = "zip"))
            server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 1-1/3").body("i").build())
            repeat(2) { assertThrows(IOException::class.java) { runBlocking { reader.length() } } }
        }
    }

    @Test fun `accepts raw bytes mislabeled UTF-8 by OPlus CDN but still rejects actual encodings`() = runBlocking<Unit> {
        MockWebServer().apply { start() }.use { server ->
            fun range(start: Int, end: Int, encoding: String, body: ByteArray) =
                MockResponse.Builder().code(206).addHeader("Content-Range", "bytes $start-$end/4")
                    .addHeader("Content-Encoding", encoding).body(Buffer().write(body)).build()
            server.enqueue(range(0, 0, "UTF-8", byteArrayOf(0)))
            val raw = byteArrayOf(0, 0xff.toByte(), 0x80.toByte())
            server.enqueue(range(1, 3, "utf-8", raw))
            server.enqueue(range(1, 3, "gzip", raw))
            server.enqueue(range(1, 3, "UTF-8", byteArrayOf(0)))
            val reader = HttpRangeReader(OkHttpClient(), server.url("/ota.zip").toString())
            assertEquals(4L, reader.length())
            assertArrayEquals(raw, reader.readRange(1, 3))
            repeat(2) { assertInstanceOf(IOException::class.java, runCatching { reader.readRange(1, 3) }.exceptionOrNull()) }
        }
    }

    private fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
}

internal fun zipBytes(name: String, bytes: ByteArray, stored: Boolean = true, comment: String = ""): ByteArray =
    ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip ->
            zip.setComment(comment)
            val entry = ZipEntry(name)
            if (stored) {
                entry.method = ZipEntry.STORED
                entry.size = bytes.size.toLong()
                entry.crc = CRC32().apply { update(bytes) }.value
            }
            zip.putNextEntry(entry)
            zip.write(bytes)
            zip.closeEntry()
        }
    }.toByteArray()

internal fun servedBytes(server: MockWebServer, bytes: ByteArray) =
    servedRange(server, bytes.size.toLong()) { start, count -> bytes.copyOfRange(start.toInt(), start.toInt() + count) }

internal fun servedRange(server: MockWebServer, size: Long, read: (Long, Int) -> ByteArray): HttpRangeReader {
    val range = Regex("bytes=(\\d+)-(\\d+)")
    server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val values = request.headers["Range"]?.let(range::matchEntire)?.groupValues
                ?: return MockResponse(code = 400)
            val start = values[1].toLong()
            val end = values[2].toLong()
            if (start > end || end >= size || end - start >= Int.MAX_VALUE) return MockResponse(code = 416)
            return MockResponse.Builder().code(206)
                .addHeader("Content-Range", "bytes $start-$end/$size")
                .body(Buffer().write(read(start, (end - start + 1).toInt())))
                .build()
        }
    }
    return HttpRangeReader(OkHttpClient(), server.url("/ota.zip").toString())
}

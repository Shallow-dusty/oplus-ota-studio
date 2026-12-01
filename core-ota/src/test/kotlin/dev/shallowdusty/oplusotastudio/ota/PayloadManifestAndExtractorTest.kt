package dev.shallowdusty.oplusotastudio.ota

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

class PayloadManifestAndExtractorTest {
    @TempDir lateinit var folder: File
    private val replace = byteArrayOf(1, 2, 3, 4, 9, 10, 11, 12)
    private val bzipPlain = byteArrayOf(5, 6, 7, 8)
    private val xzPlain = byteArrayOf(13, 14, 15, 16)
    private val image = bzipPlain + replace.copyOfRange(0, 4) + ByteArray(4) +
        replace.copyOfRange(4, 8) + xzPlain + ByteArray(4)

    @Test fun `parses v2 and extracts scattered compressed and zero extents`() = runBlocking<Unit> {
        MockWebServer().apply { start() }.use { server ->
            val ranges = servedBytes(server, fixture())
            val manifest = PayloadManifestParser(RemoteZipReader(ranges)).read()
            assertEquals(4L, manifest.blockSize)
            assertEquals(0L, manifest.minorVersion)
            assertEquals(1700000000L, manifest.maxTimestamp)
            assertEquals("2026-10-01", manifest.securityPatchLevel)
            val partition = manifest.partitions.single()
            assertEquals("init_boot", partition.name)
            assertEquals(image.size.toLong(), partition.size)
            assertEquals(hash(image).toHexString(), partition.sha256)
            assertEquals(listOf(0L, 1L, 8L, 6L, 7L), partition.operations.map { it.type })
            val out = File(folder, "init_boot.img")
            val progress = mutableListOf<Int>()
            assertEquals(partition.sha256, PartitionExtractor(ranges, manifest).extractTo(partition, out) { done, total ->
                assertEquals(5, total)
                progress += done
            })
            assertArrayEquals(image, out.readBytes())
            assertEquals((0..5).toList(), progress)
            val stream = ByteArrayOutputStream()
            PartitionExtractor(ranges, manifest).extractTo(partition, stream)
            assertArrayEquals(image, stream.toByteArray())
        }
    }

    @Test fun `bad final checksum or delta operation removes incomplete output`() {
        listOf(
            fixture(hash = ByteArray(32)) to PartitionExtractionException.Reason.ChecksumMismatch,
            fixture(firstType = 4) to PartitionExtractionException.Reason.DeltaOperation,
            fixture(firstType = 99) to PartitionExtractionException.Reason.UnsupportedOperation,
        ).forEach { (zip, reason) ->
            MockWebServer().apply { start() }.use { server ->
                val ranges = servedBytes(server, zip)
                val out = File(folder, "failure.img").apply { createNewFile() }
                val error = assertThrows(PartitionExtractionException::class.java) {
                    runBlocking {
                        val manifest = PayloadManifestParser(RemoteZipReader(ranges)).read()
                        PartitionExtractor(ranges, manifest).extractTo(manifest.partitions.single(), out)
                    }
                }
                assertEquals(reason, error.reason)
                assertFalse(out.exists())
            }
        }
    }

    @Test fun `cancellation cleans up and compressed payload containers are rejected`() = runBlocking<Unit> {
        MockWebServer().apply { start() }.use { server ->
            val ranges = servedBytes(server, fixture())
            val manifest = PayloadManifestParser(RemoteZipReader(ranges)).read()
            val out = File(folder, "cancel.img")
            val job = launch {
                PartitionExtractor(ranges, manifest).extractTo(manifest.partitions.single(), out) { done, _ ->
                    if (done == 1) throw CancellationException("test")
                }
            }
            job.join()
            assertTrue(job.isCancelled)
            assertFalse(out.exists())
        }
        MockWebServer().apply { start() }.use { server ->
            val ranges = servedBytes(server, zipBytes("payload.bin", ByteArray(64), stored = false))
            val error = runCatching { PayloadManifestParser(RemoteZipReader(ranges)).read() }.exceptionOrNull()
            assertInstanceOf(IOException::class.java, error)
        }
    }

    private fun fixture(hash: ByteArray = hash(image), firstType: Long = 0): ByteArray {
        val bzip = ByteArrayOutputStream().also { out ->
            BZip2CompressorOutputStream(out).use { it.write(bzipPlain) }
        }.toByteArray()
        val xz = ByteArrayOutputStream().also { out ->
            XZOutputStream(out, LZMA2Options(0)).use { it.write(xzPlain) }
        }.toByteArray()
        fun op(type: Long, offset: Int, bytes: ByteArray, vararg blocks: Long): ByteArray {
            return num(1, type) + num(2, offset.toLong()) + num(3, bytes.size.toLong()) +
                blocks.fold(ByteArray(0)) { all, block -> all + field(6, num(1, block) + num(2, 1)) } +
                if (bytes.isEmpty()) ByteArray(0) else field(8, hash(bytes))
        }
        val operations = listOf(
            op(firstType, 0, replace, 1, 3),
            op(1, replace.size, bzip, 0),
            op(8, replace.size + bzip.size, xz, 4),
            op(6, 0, ByteArray(0), 2),
            op(7, 0, ByteArray(0), 5),
        ).fold(ByteArray(0)) { all, op -> all + field(8, op) }
        val partition = field(1, "init_boot".encodeToByteArray()) +
            field(7, num(1, image.size.toLong()) + field(2, hash)) + operations
        val manifest = num(3, 4) + num(12, 0) + field(13, partition) + num(14, 1700000000) +
            field(18, "2026-10-01".encodeToByteArray()) + num(101, 255) + field(102, byteArrayOf(4)) +
            varint(103L * 8 + 1) + ByteArray(8) + varint(104L * 8 + 5) + ByteArray(4)
        val signature = byteArrayOf(0, 0, 0)
        val header = ByteBuffer.allocate(24).put("CrAU".encodeToByteArray()).putLong(2)
            .putLong(manifest.size.toLong()).putInt(signature.size).array()
        return zipBytes("payload.bin", header + manifest + signature + replace + bzip + xz)
    }

    private fun num(field: Int, value: Long) = varint(field * 8L) + varint(value)
    private fun field(field: Int, value: ByteArray) = varint(field * 8L + 2) + varint(value.size.toLong()) + value
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun varint(value: Long): ByteArray {
        var current = value
        val out = ByteArrayOutputStream()
        while (current >= 128) {
            out.write(current.toInt() and 127 or 128)
            current = current ushr 7
        }
        out.write(current.toInt())
        return out.toByteArray()
    }
}

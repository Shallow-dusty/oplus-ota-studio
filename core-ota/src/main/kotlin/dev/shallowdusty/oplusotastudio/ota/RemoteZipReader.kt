package dev.shallowdusty.oplusotastudio.ota

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ZipEntryInfo(
    val name: String,
    val localHeaderOffset: Long,
    val dataOffset: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val compressionMethod: Int,
)

class RemoteZipReader(internal val ranges: HttpRangeReader) {
    private data class Directory(val offset: Long, val contents: ByteBuffer)
    private val directoryLock = Mutex()
    private var cachedDirectory: Directory? = null

    suspend fun findEntry(name: String): ZipEntryInfo? {
        val dir = directoryLock.withLock { cachedDirectory ?: directory().also { cachedDirectory = it } }
        val cd = dir.contents
        var pos = 0
        while (pos < cd.limit()) {
            zipCheck(cd.limit() - pos >= 46 && cd.getInt(pos) == 0x02014b50, "Invalid central directory entry")
            val flags = cd.u16(pos + 8)
            val method = cd.u16(pos + 10)
            val nameLen = cd.u16(pos + 28)
            val extraLen = cd.u16(pos + 30)
            val commentLen = cd.u16(pos + 32)
            val nameOffset = pos + 46
            val extraOffset = nameOffset + nameLen
            val next = extraOffset + extraLen + commentLen
            zipCheck(next <= cd.limit(), "Truncated central directory entry")
            val matches = cd.array().decodeToString(nameOffset, extraOffset) == name
            if (matches) {
                zipCheck(flags and 1 == 0, "Encrypted ZIP entry")
                var compressed = cd.u32(pos + 20)
                var uncompressed = cd.u32(pos + 24)
                var localOffset = cd.u32(pos + 42)
                var disk = cd.u16(pos + 34).toLong()
                if (compressed == UINT_MAX || uncompressed == UINT_MAX || localOffset == UINT_MAX || disk == 0xffffL) {
                    var extra = extraOffset
                    val limit = extraOffset + extraLen
                    var found = false
                    while (extra + 4 <= limit) {
                        val id = cd.u16(extra)
                        val length = cd.u16(extra + 2)
                        var field = extra + 4
                        val fieldEnd = field + length
                        zipCheck(fieldEnd <= limit, "Truncated ZIP extra field")
                        if (id == 1) {
                            fun nextLong(): Long {
                                zipCheck(field + 8 <= fieldEnd, "Missing ZIP64 entry value")
                                return cd.u64(field).also { field += 8 }
                            }
                            if (uncompressed == UINT_MAX) uncompressed = nextLong()
                            if (compressed == UINT_MAX) compressed = nextLong()
                            if (localOffset == UINT_MAX) localOffset = nextLong()
                            if (disk == 0xffffL) {
                                zipCheck(field + 4 <= fieldEnd, "Missing ZIP64 disk value")
                                disk = cd.u32(field)
                            }
                            found = true
                            break
                        }
                        extra = fieldEnd
                    }
                    zipCheck(found, "Missing ZIP64 entry extra field")
                }
                zipCheck(disk == 0L && localOffset <= dir.offset - 30, "Invalid local header offset or disk")
                val local = ranges.readRange(localOffset, 30).littleEndian()
                zipCheck(local.getInt(0) == 0x04034b50 && local.u16(8) == method && local.u16(6) and 1 == 0,
                    "Invalid local header")
                val extraSize = local.u16(28)
                val headerSize = 30 + local.u16(26) + extraSize
                zipCheck(headerSize.toLong() <= dir.offset - localOffset, "Invalid local header length")
                val dataOffset = localOffset + headerSize
                zipCheck(compressed <= dir.offset - dataOffset, "ZIP entry extends past its data area")
                return ZipEntryInfo(name, localOffset, dataOffset, compressed, uncompressed, method)
            }
            pos = next
        }
        return null
    }

    private suspend fun directory(): Directory {
        val size = ranges.length()
        var eocdOffset = -1L
        var eocd: ByteBuffer? = null
        for (window in listOf(4096L, 22L + 65535L).map { minOf(size, it) }.distinct()) {
            val tail = ranges.readRange(size - window, window.toInt()).littleEndian()
            for (i in tail.limit() - 22 downTo 0) {
                if (tail.getInt(i) == 0x06054b50 && i + 22 + tail.u16(i + 20) == tail.limit()) {
                    eocdOffset = size - window + i
                    eocd = ByteBuffer.wrap(tail.array(), i, 22).slice().order(ByteOrder.LITTLE_ENDIAN)
                    break
                }
            }
            if (eocd != null) break
        }
        val end = eocd ?: throw IOException("ZIP end of central directory not found")
        var offset = end.u32(16)
        var length = end.u32(12)
        var limit = eocdOffset
        if (offset == UINT_MAX || length == UINT_MAX || (4..10 step 2).any { end.u16(it) == 0xffff }) {
            zipCheck(eocdOffset >= 20, "Missing ZIP64 locator")
            val locator = ranges.readRange(eocdOffset - 20, 20).littleEndian()
            zipCheck(locator.getInt(0) == 0x07064b50 && locator.u32(4) == 0L && locator.u32(16) == 1L,
                "Invalid ZIP64 locator or split archive")
            val recordOffset = locator.u64(8)
            zipCheck(recordOffset <= eocdOffset - 20 - 56, "Invalid ZIP64 record offset")
            val record = ranges.readRange(recordOffset, 56).littleEndian()
            zipCheck(record.getInt(0) == 0x06064b50 && record.u64(4) in 44..(eocdOffset - 20 - recordOffset - 12) &&
                record.u32(16) == 0L && record.u32(20) == 0L && record.u64(24) == record.u64(32),
                "Invalid ZIP64 record or split archive")
            length = record.u64(40)
            offset = record.u64(48)
            limit = recordOffset
        } else {
            zipCheck(end.u16(4) == 0 && end.u16(6) == 0 && end.u16(8) == end.u16(10), "Split ZIP is unsupported")
        }
        zipCheck(offset <= limit && length <= limit - offset && length <= MAX_DIRECTORY_SIZE, "Invalid ZIP directory span")
        return Directory(offset, ranges.readRange(offset, length.toInt()).littleEndian())
    }

    private companion object {
        const val UINT_MAX = 0xffffffffL
        const val MAX_DIRECTORY_SIZE = 32L * 1024 * 1024
    }
}

private fun zipCheck(value: Boolean, message: String) {
    if (!value) throw IOException(message)
}

private fun ByteArray.littleEndian(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xffff
private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xffffffffL
private fun ByteBuffer.u64(at: Int) = getLong(at).also { zipCheck(it >= 0, "ZIP64 value exceeds supported size") }

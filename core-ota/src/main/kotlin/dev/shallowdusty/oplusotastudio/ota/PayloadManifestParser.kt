package dev.shallowdusty.oplusotastudio.ota

import java.io.IOException
import java.nio.ByteBuffer

data class PayloadManifest(
    val blockSize: Long,
    val minorVersion: Long,
    val maxTimestamp: Long?,
    val securityPatchLevel: String?,
    val partitions: List<PayloadPartition>,
    val dataOffset: Long,
    val dataSize: Long,
)

data class PayloadPartition(val name: String, val size: Long?, val sha256: String?, val operations: List<InstallOperation>)
data class InstallOperation(
    val type: Long,
    val dataOffset: Long,
    val dataLength: Long,
    val extents: List<PayloadExtent>,
    val dataSha256: String?,
)
data class PayloadExtent(val startBlock: Long, val numBlocks: Long)

class PayloadManifestParser(private val zip: RemoteZipReader) {
    suspend fun read(): PayloadManifest {
        val entry = zip.findEntry("payload.bin") ?: throw IOException("ZIP has no payload.bin")
        payloadCheck(entry.compressionMethod == 0 && entry.compressedSize == entry.uncompressedSize,
            "payload.bin must be stored for Range extraction")
        payloadCheck(entry.uncompressedSize >= 24, "Truncated payload header")
        val header = ByteBuffer.wrap(zip.ranges.readRange(entry.dataOffset, 24))
        payloadCheck(header.getInt(0) == 0x43724155 && header.getLong(4) == 2L, "Expected CrAU payload format v2")
        val manifestSize = header.getLong(12)
        val signatureSize = header.getInt(20).toLong() and 0xffffffffL
        payloadCheck(manifestSize in 1..MAX_MANIFEST_SIZE && manifestSize + signatureSize <= entry.uncompressedSize - 24,
            "Invalid payload manifest or signature size")
        val headerSize = 24 + manifestSize + signatureSize
        val bytes = zip.ranges.readRange(entry.dataOffset + 24, manifestSize.toInt())
        var blockSize = 4096L
        var minor = 0L
        var timestamp: Long? = null
        var securityPatch: String? = null
        val partitions = mutableListOf<PayloadPartition>()
        Wire(bytes).fields { field, wire ->
            when (field) {
                3 -> blockSize = number(wire)
                12 -> minor = number(wire)
                13 -> partitions += partition(message(wire))
                14 -> timestamp = number(wire)
                18 -> securityPatch = string(wire)
                else -> skip(wire)
            }
        }
        payloadCheck(blockSize in 1..Int.MAX_VALUE.toLong(), "Invalid payload block size")
        return PayloadManifest(blockSize, minor, timestamp, securityPatch, partitions.toList(),
            entry.dataOffset + headerSize, entry.uncompressedSize - headerSize)
    }

    private fun partition(input: Wire): PayloadPartition {
        var name = ""
        var size: Long? = null
        var hash: String? = null
        val operations = mutableListOf<InstallOperation>()
        input.fields { field, wire ->
            when (field) {
                1 -> name = string(wire)
                7 -> message(wire).fields { infoField, infoWire ->
                    when (infoField) {
                        1 -> size = number(infoWire)
                        2 -> hash = hash(infoWire)
                        else -> skip(infoWire)
                    }
                }
                8 -> operations += operation(message(wire))
                else -> skip(wire)
            }
        }
        payloadCheck(name.isNotBlank(), "Missing partition name")
        return PayloadPartition(name, size, hash, operations.toList())
    }

    private fun operation(input: Wire): InstallOperation {
        var type: Long? = null
        var offset = 0L
        var length = 0L
        var hash: String? = null
        val extents = mutableListOf<PayloadExtent>()
        input.fields { field, wire ->
            when (field) {
                1 -> type = number(wire)
                2 -> offset = number(wire)
                3 -> length = number(wire)
                6 -> {
                    var start: Long? = null
                    var count: Long? = null
                    message(wire).fields { extentField, extentWire ->
                        when (extentField) {
                            1 -> start = number(extentWire)
                            2 -> count = number(extentWire)
                            else -> skip(extentWire)
                        }
                    }
                    extents += PayloadExtent(start ?: throw IOException("Missing extent start"),
                        count ?: throw IOException("Missing extent block count"))
                }
                8 -> hash = hash(wire)
                else -> skip(wire)
            }
        }
        return InstallOperation(type ?: throw IOException("Missing operation type"), offset, length, extents.toList(), hash)
    }

    private class Wire(private val bytes: ByteArray, private var pos: Int = 0, private val end: Int = bytes.size) {
        private fun varint(): Long {
            var result = 0L
            for (shift in 0..63 step 7) {
                payloadCheck(pos < end, "Truncated protobuf varint")
                val byte = bytes[pos++].toInt() and 255
                payloadCheck(shift != 63 || byte <= 1, "Protobuf varint overflow")
                result = result or ((byte and 127).toLong() shl shift)
                if (byte and 128 == 0) return result
            }
            throw IOException("Invalid protobuf varint")
        }

        fun fields(read: Wire.(field: Int, wire: Int) -> Unit) {
            while (pos < end) {
                val tag = varint()
                payloadCheck(tag in 8..0xffffffffL, "Invalid protobuf field number")
                read((tag ushr 3).toInt(), (tag and 7).toInt())
            }
        }

        fun number(wire: Int): Long {
            payloadCheck(wire == 0, "Expected protobuf varint")
            return varint().also { payloadCheck(it >= 0, "Payload numeric field is too large") }
        }

        fun message(wire: Int): Wire {
            val count = numberOfBytes(wire)
            return Wire(bytes, pos, pos + count).also { pos += count }
        }

        fun string(wire: Int): String {
            val count = numberOfBytes(wire)
            return bytes.decodeToString(pos, pos + count, throwOnInvalidSequence = true).also { pos += count }
        }

        fun hash(wire: Int): String {
            val count = numberOfBytes(wire)
            payloadCheck(count == 32, "Invalid payload SHA-256 length")
            return bytes.toHexString(pos, pos + count).also { pos += count }
        }

        private fun numberOfBytes(wire: Int): Int {
            payloadCheck(wire == 2, "Expected length-delimited protobuf field")
            val count = varint()
            payloadCheck(count in 0..(end - pos).toLong(), "Invalid protobuf field length")
            return count.toInt()
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> { varint() }
                1 -> advance(8)
                2 -> advance(numberOfBytes(wire))
                5 -> advance(4)
                else -> throw IOException("Unsupported protobuf wire type $wire")
            }
        }

        private fun advance(count: Int) {
            payloadCheck(count <= end - pos, "Truncated protobuf field")
            pos += count
        }
    }

    private companion object {
        const val MAX_MANIFEST_SIZE = 32L * 1024 * 1024
    }
}

internal fun payloadCheck(condition: Boolean, message: String) {
    if (!condition) throw IOException(message)
}

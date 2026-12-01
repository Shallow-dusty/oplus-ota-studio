package dev.shallowdusty.oplusotastudio.ota

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.time.Instant
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

data class OtaMetadata(val entries: Map<String, String>) {
    val buildTime: Instant? get() = entries["post-timestamp"]?.toLongOrNull()
        ?.takeIf { it in 1..253402300799L }?.let(Instant::ofEpochSecond)
    val securityPatch: String? get() = entries["post-security-patch-level"]
    val preDevice: String? get() = entries["pre-device"]
    val otaType: String? get() = entries["ota-type"]
}

class OtaMetadataReader(private val zip: RemoteZipReader) {
    suspend fun read(): OtaMetadata? {
        val entry = zip.findEntry("META-INF/com/android/metadata") ?: return null
        if (entry.compressedSize > MAX_SIZE || entry.uncompressedSize > MAX_SIZE) {
            throw IOException("OTA metadata is too large")
        }
        val compressed = zip.ranges.readRange(entry.dataOffset, entry.compressedSize.toInt())
        val bytes = when (entry.compressionMethod) {
            0 -> compressed
            8 -> {
                val inflater = Inflater(true)
                try {
                    InflaterInputStream(ByteArrayInputStream(compressed), inflater).use { input ->
                        ByteArray(entry.uncompressedSize.toInt()).also {
                            DataInputStream(input).readFully(it)
                            if (input.read() != -1 || !inflater.finished()) throw IOException("Metadata size mismatch")
                        }
                    }
                } finally {
                    inflater.end()
                }
            }
            else -> throw IOException("Unsupported ZIP metadata compression: ${entry.compressionMethod}")
        }
        if (bytes.size.toLong() != entry.uncompressedSize) throw IOException("Metadata size mismatch")
        return OtaMetadata(bytes.decodeToString().lineSequence().mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator > 0) line.substring(0, separator).trim() to line.substring(separator + 1).trim()
            else null
        }.toMap())
    }

    private companion object {
        const val MAX_SIZE = 1024L * 1024L
    }
}

package dev.shallowdusty.oplusotastudio.ota

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream

class PartitionExtractionException(val reason: Reason, message: String) : IOException(message) {
    enum class Reason { DeltaOperation, UnsupportedOperation, MissingIntegrity, ChecksumMismatch }
}

class PartitionExtractor(private val ranges: HttpRangeReader, private val manifest: PayloadManifest) {
    /** [file] must be new or empty. Failures (including cancellation) remove the incomplete image. */
    suspend fun extractTo(
        partition: PayloadPartition,
        file: File,
        progress: (doneOps: Int, totalOps: Int) -> Unit = { _, _ -> },
    ): String {
        var ownsFile = false
        try {
            return withContext(Dispatchers.IO) {
                payloadCheck(!file.exists() || (file.isFile && file.length() == 0L), "Output file is not empty")
                ownsFile = true
                val size = partition.size
                val expected = partition.sha256
                if (size == null || size <= 0 || expected == null) {
                    throw PartitionExtractionException(PartitionExtractionException.Reason.MissingIntegrity,
                        "Partition has no image size or SHA-256")
                }
                payloadCheck(manifest.blockSize > 0 && partition.operations.isNotEmpty(), "Partition has no usable operations")
                partition.operations.forEach { operation -> checkOperation(operation, size) }
                val context = currentCoroutineContext()
                RandomAccessFile(file, "rw").use { output ->
                    output.setLength(size)
                    val buffer = ByteArray(64 * 1024)
                    progress(0, partition.operations.size)
                    partition.operations.forEachIndexed { i, operation ->
                        context.ensureActive()
                        fun writeExtents(input: InputStream?) {
                            operation.extents.forEach { extent ->
                                output.seek(extent.startBlock * manifest.blockSize)
                                var remaining = extent.numBlocks * manifest.blockSize
                                if (input == null) buffer.fill(0)
                                while (remaining > 0) {
                                    context.ensureActive()
                                    val count = minOf(remaining, buffer.size.toLong()).toInt()
                                    val n = input?.read(buffer, 0, count) ?: count
                                    payloadCheck(n > 0, "Truncated payload operation")
                                    output.write(buffer, 0, n)
                                    remaining -= n
                                }
                            }
                            if (input != null) payloadCheck(input.read() == -1, "Payload operation exceeds its extents")
                        }

                        when (operation.type) {
                            6L, 7L -> writeExtents(null)
                            else -> ranges.useRange(manifest.dataOffset + operation.dataOffset, operation.dataLength) { raw ->
                                val digest = MessageDigest.getInstance("SHA-256")
                                val source = DigestInputStream(raw, digest)
                                // The Range reader owns the transport, while decompressors own only their decoder state.
                                val stream = object : FilterInputStream(source) { override fun close() = Unit }
                                val decoder = when (operation.type) {
                                    1L -> BZip2CompressorInputStream(stream)
                                    8L -> XZInputStream(stream, 64 * 1024)
                                    else -> stream
                                }
                                decoder.use { writeExtents(it) }
                                operation.dataSha256?.let {
                                    checkChecksum(it, digest.digest().toHexString(), "Operation data")
                                }
                            }
                        }
                        progress(i + 1, partition.operations.size)
                    }
                    // Extents can arrive out of order. Hash the final image in file order.
                    output.seek(0)
                    val digest = MessageDigest.getInstance("SHA-256")
                    while (true) {
                        context.ensureActive()
                        val count = output.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                    digest.digest().toHexString().also { checkChecksum(expected, it, "Partition") }
                }
            }
        } catch (failure: Exception) {
            if (ownsFile) withContext(Dispatchers.IO + NonCancellable) { file.delete() }
            throw failure
        }
    }

    /** Emits bytes only after the entire image is verified. The caller owns [sink]. */
    suspend fun extractTo(
        partition: PayloadPartition,
        sink: OutputStream,
        progress: (doneOps: Int, totalOps: Int) -> Unit = { _, _ -> },
    ): String = withContext(Dispatchers.IO) {
        val file = File.createTempFile("ota-partition-", ".img")
        try {
            val sha = extractTo(partition, file, progress)
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    sink.write(buffer, 0, count)
                }
            }
            sha
        } finally {
            file.delete()
        }
    }

    private fun checkOperation(operation: InstallOperation, size: Long) {
        when (operation.type) {
            0L, 1L, 6L, 7L, 8L -> Unit
            2L, 3L, 4L, 5L, 9L, 10L, 11L, 12L, 13L -> throw PartitionExtractionException(
                PartitionExtractionException.Reason.DeltaOperation,
                "Delta operation ${operation.type}; single-partition extraction requires a full OTA",
            )
            else -> throw PartitionExtractionException(PartitionExtractionException.Reason.UnsupportedOperation,
                "Unsupported install operation ${operation.type}")
        }
        payloadCheck(operation.extents.isNotEmpty(), "Missing destination extents")
        val blocks = size / manifest.blockSize
        operation.extents.forEach {
            payloadCheck(it.startBlock in 0..blocks && it.numBlocks in 1..(blocks - it.startBlock),
                "Destination extent is outside the partition")
        }
        if (operation.type == 6L || operation.type == 7L) {
            payloadCheck(operation.dataLength == 0L, "ZERO/DISCARD contains unexpected data")
        } else {
            payloadCheck(operation.dataOffset in 0..manifest.dataSize &&
                operation.dataLength in 1..(manifest.dataSize - operation.dataOffset), "Operation data is outside payload.bin")
        }
    }

    private fun checkChecksum(expected: String, actual: String, label: String) {
        if (!expected.equals(actual, ignoreCase = true)) {
            throw PartitionExtractionException(PartitionExtractionException.Reason.ChecksumMismatch, "$label SHA-256 mismatch")
        }
    }
}

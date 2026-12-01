package dev.shallowdusty.oplusotastudio.data

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import dev.shallowdusty.oplusotastudio.ota.PartitionExtractor
import dev.shallowdusty.oplusotastudio.ota.PayloadPartition
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class SavedPartition(val path: String, val sha256: String)

class PartitionSaver(private val context: Context) {
    suspend fun save(
        extractor: PartitionExtractor,
        partition: PayloadPartition,
        otaVersion: String,
        progress: (Int, Int) -> Unit,
    ): SavedPartition = withContext(Dispatchers.IO) {
        val image = File.createTempFile("ota-partition-", ".img", context.cacheDir)
        try {
            val sha = extractor.extractTo(partition, image, progress)
            val folder = "OPlusOTAStudio/${safeName(otaVersion)}"
            val name = "${safeName(partition.name)}.img"
            val path = if (Build.VERSION.SDK_INT >= 29) publishToDownloads(image, folder, name)
                else publishToAppDownloads(image, folder, name)
            SavedPartition(path, sha)
        } finally {
            image.delete()
        }
    }

    @RequiresApi(29)
    private suspend fun publishToDownloads(image: File, folder: String, name: String): String {
        val resolver = context.contentResolver
        val relative = "${Environment.DIRECTORY_DOWNLOADS}/$folder/"
        val displayName = MediaStore.Downloads.DISPLAY_NAME
        val values = ContentValues().apply {
            put(displayName, name)
            put(MediaStore.Downloads.RELATIVE_PATH, relative)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Cannot create an item in Downloads")
        var published = false
        try {
            val sink = resolver.openOutputStream(uri) ?: throw IOException("Cannot open Downloads output")
            sink.use { copyVerified(image, it) }
            val actualName = resolver.query(uri, arrayOf(displayName), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
            currentCoroutineContext().ensureActive()
            val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, ready, null, null) != 1) throw IOException("Cannot publish Downloads item")
            published = true
            return "Downloads/$folder/$actualName"
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    private suspend fun publishToAppDownloads(image: File, folder: String, name: String): String {
        val downloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: throw IOException("App Downloads directory is unavailable")
        val target = File(downloads, folder)
        if (!target.mkdirs() && !target.isDirectory) throw IOException("Cannot create app Downloads directory")
        val pending = File.createTempFile("partition-", ".tmp", target)
        try {
            pending.outputStream().use { copyVerified(image, it) }
            val base = name.removeSuffix(".img")
            var file = File(target, name)
            var i = 1
            while (file.exists()) file = File(target, "$base-${i++}.img")
            currentCoroutineContext().ensureActive()
            Files.move(pending.toPath(), file.toPath())
            return file.absolutePath
        } finally {
            pending.delete()
        }
    }

    private suspend fun copyVerified(image: File, output: OutputStream) {
        val job = currentCoroutineContext()
        image.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                job.ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                output.write(buffer, 0, count)
            }
        }
    }

    fun enqueueDownload(raw: String, version: String, componentIndex: Int): Long {
        val url = raw.toHttpUrlOrNull() ?: throw IOException("Invalid download URL")
        val safeVersion = safeName(version)
        val name = if (componentIndex == 0) "$safeVersion.zip" else "$safeVersion-${componentIndex + 1}.zip"
        val request = DownloadManager.Request(url.toString().toUri()).apply {
            setTitle(name)
            setMimeType("application/zip")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            val destination = "OPlusOTAStudio/$name"
            if (Build.VERSION.SDK_INT >= 29) {
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, destination)
            } else {
                setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, destination)
            }
        }
        return context.getSystemService(DownloadManager::class.java).enqueue(request)
    }

    private fun safeName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(96).trim('.').ifBlank { "ota" }
}

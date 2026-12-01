package dev.shallowdusty.oplusotastudio

import android.content.Context
import androidx.core.text.HtmlCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.shallowdusty.oplusotastudio.data.PartitionSaver
import dev.shallowdusty.oplusotastudio.data.QueryHistoryStore
import dev.shallowdusty.oplusotastudio.data.otaHistoryDataStore
import dev.shallowdusty.oplusotastudio.device.DeviceProperties
import dev.shallowdusty.oplusotastudio.ota.DownloadUrlResolver
import dev.shallowdusty.oplusotastudio.ota.HttpRangeReader
import dev.shallowdusty.oplusotastudio.ota.OplusOtaClient
import dev.shallowdusty.oplusotastudio.ui.HomeViewModel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class OtaAppContainer(context: Context) {
    private val application = context.applicationContext
    private val http = OkHttpClient()
    private val ota = OplusOtaClient(http)
    private val resolver = DownloadUrlResolver(http)
    private val history = QueryHistoryStore(application.otaHistoryDataStore)
    val saver = PartitionSaver(application)

    val homeFactory = viewModelFactory {
        initializer {
            HomeViewModel(
                history, DeviceProperties::queryDefaults, ota::query, resolver::resolve,
                { url -> HttpRangeReader(http, url) }, saver::save, ::readLog,
            )
        }
    }

    /** Fetch and render text only: HTML never executes or loads subresources. */
    private suspend fun readLog(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Update log HTTP ${response.code}")
            val source = response.body.source()
            if (source.request(512 * 1024 + 1L)) throw IOException("Update log is too large")
            val body = source.readString(response.body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
            val isHtml = response.body.contentType()?.subtype.equals("html", true) ||
                body.trimStart().startsWith('<')
            if (isHtml) HtmlCompat.fromHtml(body, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
            else body.trim()
        }
    }
}

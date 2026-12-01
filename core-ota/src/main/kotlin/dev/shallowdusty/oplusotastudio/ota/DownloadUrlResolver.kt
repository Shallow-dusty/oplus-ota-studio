package dev.shallowdusty.oplusotastudio.ota

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

class DownloadUrlResolver(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().followRedirects(false).build()

    suspend fun resolve(packet: OtaComponentPacket): ResolvedDownloadUrl =
        resolve(packet.downloadUrl ?: throw IOException("Component has no download URL"))

    suspend fun resolve(raw: String): ResolvedDownloadUrl {
        val url = raw.toHttpUrlOrNull() ?: throw IOException("Invalid download URL")
        val redirect = url.pathSegments.any { it.equals("downloadCheck", ignoreCase = true) }
        val direct = if (!redirect) url else http.newCall(
            Request.Builder().url(url).header("userid", "oplus-ota|").build(),
        ).consume { response ->
            if (response.code != 301 && response.code != 302) {
                throw IOException("Download check returned HTTP ${response.code}")
            }
            response.header("Location")?.let(url::resolve)
                ?: throw IOException("Download check did not return a usable Location")
        }
        val expiry = (0 until direct.querySize).firstNotNullOfOrNull { index ->
            val name = direct.queryParameterName(index)
            if (name.equals("expires", true) || name.equals("x-oss-expires", true)) {
                direct.queryParameterValue(index)?.toLongOrNull()?.takeIf { it > 0 }
            } else null
        }
        return ResolvedDownloadUrl(if (redirect) direct.toString() else raw, expiry?.let(::epochInstant))
    }
}

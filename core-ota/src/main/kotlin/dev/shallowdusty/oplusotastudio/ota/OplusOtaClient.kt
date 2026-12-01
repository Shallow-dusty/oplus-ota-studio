package dev.shallowdusty.oplusotastudio.ota

import dev.shallowdusty.oplusotastudio.ota.OtaLookupOutcome.Error
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class OplusOtaClient internal constructor(
    client: OkHttpClient,
    private val baseUrlOverride: HttpUrl?,
    private val newKey: () -> ByteArray,
) {
    constructor(client: OkHttpClient = OkHttpClient(), baseUrlOverride: HttpUrl? = null) :
        this(client, baseUrlOverride, { OplusCrypto.randomBytes(32) })

    private val http = client.newBuilder().followRedirects(false).build()

    suspend fun query(input: OtaQueryRequest): OtaLookupOutcome {
        val key = newKey()
        val request = try {
            buildRequest(input.normalized(), key)
        } catch (_: IllegalArgumentException) {
            return Error(Error.Kind.InvalidRequest)
        } catch (_: GeneralSecurityException) {
            return Error(Error.Kind.Protocol)
        }

        return try {
            http.newCall(request).consume { response ->
                when {
                    response.code == 304 -> OtaLookupOutcome.NoUpdate
                    !response.isSuccessful -> Error(Error.Kind.Server, response.code)
                    else -> decodeResponse(response.body.string(), key)
                }
            }
        } catch (_: CharacterCodingException) {
            Error(Error.Kind.Protocol)
        } catch (_: IOException) {
            Error(Error.Kind.Network)
        } catch (_: IllegalArgumentException) {
            Error(Error.Kind.Protocol)
        } catch (_: GeneralSecurityException) {
            Error(Error.Kind.Protocol)
        }
    }

    private fun buildRequest(input: OtaQueryRequest, key: ByteArray): Request {
        val now = System.currentTimeMillis()
        val deviceId = OplusCrypto.deviceId(input.imei)
        val plain = buildJsonObject {
            put("mode", "0")
            put("time", now)
            put("isRooted", "0")
            put("isLocked", true)
            put("type", "0")
            put("deviceId", deviceId)
            put("opex", buildJsonObject { put("check", true) })
        }
        val iv = OplusCrypto.randomBytes(16)
        val params = buildJsonObject {
            put("cipher", OplusCrypto.encode(OplusCrypto.encrypt(plain.toString().encodeToByteArray(), key, iv)))
            put("iv", OplusCrypto.encode(iv))
        }
        val body = buildJsonObject { put("params", params.toString()) }
        val url = baseUrlOverride?.resolve("/update/v6")?.toString()
            ?: "https://${input.region.host}/update/v6"
        return Request.Builder().url(url)
            .header("language", input.region.defaultLanguage)
            .header("androidVersion", "unknown")
            .header("colorOSVersion", "unknown")
            .header("otaVersion", input.otaVersion)
            .header("model", input.model)
            .header("mode", input.mode.wireValue)
            .header("nvCarrier", input.nvCarrier)
            .header("version", "2")
            .header("deviceId", deviceId)
            .header("protectedKey", OplusCrypto.protectedKey(key, input.region, now))
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    private fun decodeResponse(raw: String, key: ByteArray): OtaLookupOutcome {
        val envelope = Json.parseToJsonElement(raw).jsonObject
        return when (val code = envelope.text("responseCode")?.toIntOrNull()) {
            304, 2004 -> OtaLookupOutcome.NoUpdate
            200 -> {
                val body = Json.parseToJsonElement(requireNotNull(envelope.text("body"))).jsonObject
                val plain = OplusCrypto.decrypt(
                    OplusCrypto.decode(requireNotNull(body.text("cipher"))),
                    key,
                    OplusCrypto.decode(requireNotNull(body.text("iv"))),
                )
                val update = parseUpdate(Json.parseToJsonElement(plain.decodeToString(throwOnInvalidSequence = true)).jsonObject)
                if (update.components.isEmpty()) OtaLookupOutcome.NoUpdate else OtaLookupOutcome.Found(update)
            }
            null -> Error(Error.Kind.Protocol)
            else -> Error(Error.Kind.Server, code, envelope.text("errMsg"))
        }
    }

    private fun parseUpdate(update: JsonObject): OtaUpdateResponse = with(update) {
        val description = get("description") as? JsonObject
        val packets = (get("components") as? JsonArray).orEmpty().flatMap { component ->
            when (val value = component.jsonObject["componentPackets"]) {
                is JsonObject -> listOf(value)
                is JsonArray -> value.map { it.jsonObject }
                else -> emptyList()
            }.map {
                OtaComponentPacket(
                    manualUrl = it.text("manualUrl"), url = it.text("url"),
                    size = it.text("size")?.toLongOrNull(), md5 = it.text("md5"),
                    id = it.text("id"), type = it.text("type"),
                    vabInfo = it["vabInfo"]?.takeUnless { v -> v == JsonNull }?.toString(),
                )
            }
        }
        OtaUpdateResponse(
            versionName = text("realVersionName", "versionName"),
            otaVersion = text("realOtaVersion", "otaVersion"),
            osVersion = text("realOsVersion", "osVersion", "colorOSVersion"),
            androidVersion = text("realAndroidVersion", "androidVersion"),
            securityPatch = text("securityPatch", "securityPatchVendor"),
            publishedTime = text("publishedTime")?.toLongOrNull()?.takeIf { it > 0 }?.let(::epochInstant),
            panelUrl = description?.text("panelUrl"),
            descriptionText = description?.text("text", "content") ?: text("description"),
            components = packets,
        )
    }
}

private fun JsonObject.text(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { (get(it) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }

/** Cancel the socket promptly, but keep the response and caller-owned sinks scoped to the IO task. */
internal suspend fun <T> Call.consume(read: (Response) -> T): T = withContext(Dispatchers.IO) {
    coroutineScope {
        val watcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                cancel()
            }
        }
        try {
            execute().use(read)
        } finally {
            watcher.cancel()
        }
    }
}

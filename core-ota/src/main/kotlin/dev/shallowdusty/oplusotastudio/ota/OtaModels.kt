package dev.shallowdusty.oplusotastudio.ota

import java.time.Instant

enum class UpdateMode(val wireValue: String) { Stable("manual"), Taste("taste") }

data class OtaQueryRequest(
    val otaVersion: String,
    val model: String = "",
    val region: OtaRegion = OtaRegion.CN,
    val nvCarrier: String = "",
    val mode: UpdateMode = UpdateMode.Stable,
    val imei: String = "",
) {
    fun normalized(): OtaQueryRequest {
        val version = otaVersion.trim()
        require(version.isNotEmpty()) { "OTA version is required" }
        val suffix = when (region) {
            OtaRegion.EU -> "EEA"
            OtaRegion.IN -> "IN"
            else -> ""
        }
        val inferred = version.substringBefore('_')
        return copy(
            otaVersion = if (version.count { it == '_' || it == '.' } < 3) {
                version + ".01_0001_197001010000"
            } else version,
            model = model.trim().ifEmpty {
                if (inferred.endsWith(suffix, ignoreCase = true)) inferred else inferred + suffix
            },
            nvCarrier = nvCarrier.trim().ifEmpty { region.defaultCarrierId },
            imei = imei.trim(),
        )
    }
}

sealed interface OtaLookupOutcome {
    data class Found(val update: OtaUpdateResponse) : OtaLookupOutcome
    data object NoUpdate : OtaLookupOutcome
    data class Error(val kind: Kind, val code: Int? = null, val message: String? = null) : OtaLookupOutcome {
        enum class Kind { InvalidRequest, Network, Server, Protocol }
    }
}

data class OtaUpdateResponse(
    val versionName: String? = null,
    val otaVersion: String? = null,
    val osVersion: String? = null,
    val androidVersion: String? = null,
    val securityPatch: String? = null,
    val publishedTime: Instant? = null,
    val panelUrl: String? = null,
    val descriptionText: String? = null,
    val components: List<OtaComponentPacket>,
)

data class OtaComponentPacket(
    val manualUrl: String? = null,
    val url: String? = null,
    val size: Long? = null,
    val md5: String? = null,
    val id: String? = null,
    val type: String? = null,
    val vabInfo: String? = null,
) {
    val downloadUrl: String? get() = manualUrl?.takeIf(String::isNotBlank) ?: url?.takeIf(String::isNotBlank)
}

data class ResolvedDownloadUrl(val url: String, val expiresAt: Instant? = null)

internal fun epochInstant(value: Long): Instant =
    if (value >= 100_000_000_000L) Instant.ofEpochMilli(value) else Instant.ofEpochSecond(value)

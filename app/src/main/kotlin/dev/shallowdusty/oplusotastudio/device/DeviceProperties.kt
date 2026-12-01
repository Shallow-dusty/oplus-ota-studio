package dev.shallowdusty.oplusotastudio.device

import android.os.Build
import dev.shallowdusty.oplusotastudio.ota.OtaQueryRequest

object DeviceProperties {
    private val getter by lazy {
        runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java) }.getOrNull()
    }

    private fun read(name: String): String =
        runCatching { (getter?.invoke(null, name) as? String).orEmpty().trim() }.getOrDefault("")

    fun queryDefaults(): OtaQueryRequest {
        val ota = read("ro.build.version.ota")
        val model = read("ro.product.model").ifBlank { Build.MODEL.orEmpty() }
            .ifBlank { read("ro.product.device") }.takeUnless { it.equals("unknown", true) }.orEmpty()
        return OtaQueryRequest(ota, model = model.takeIf { ota.isNotBlank() }.orEmpty())
    }
}

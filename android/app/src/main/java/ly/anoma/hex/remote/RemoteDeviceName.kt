package ly.anoma.hex.remote

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal object RemoteDeviceName {
    fun current(context: Context): String {
        val configured = runCatching {
            Settings.Global.getString(context.contentResolver, "device_name")
        }.getOrNull()
        val emulated = Build.FINGERPRINT.startsWith("generic") ||
            Build.MODEL.contains("sdk", ignoreCase = true) ||
            Build.MODEL.contains("emulator", ignoreCase = true) ||
            Build.HARDWARE in setOf("goldfish", "ranchu")
        return choose(configured, Build.MANUFACTURER, Build.MODEL, emulated, Instant.now())
    }

    fun choose(configured: String?, manufacturer: String, model: String, emulated: Boolean, now: Instant): String {
        if (emulated) return "Android-emulated-" +
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(now)
        val fallback = if (model.startsWith(manufacturer, ignoreCase = true)) model
            else listOf(manufacturer, model).filter { it.isNotBlank() && it != "unknown" }.joinToString(" ")
        return clean(configured.orEmpty()).ifBlank { clean(fallback) }.ifBlank { "Android device" }
    }

    private fun clean(value: String): String = value.filterNot { it.isISOControl() }.trim().take(64)
}

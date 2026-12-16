package org.anibeaver.anibeaver

import androidx.compose.ui.unit.Density
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

private const val JAVA_SCALE = "sun.java2d.uiScale"
private const val JAVA_SCALE_ENABLED = "sun.java2d.uiScale.enabled"

internal fun configureDesktopUiScale(): Float? {
    val os = System.getProperty("os.name")
    if (os != "Linux") return null

    val javaScale = System.getProperty(JAVA_SCALE)
    val javaScaleEnabled = System.getProperty(JAVA_SCALE_ENABLED)
    val environment = System.getenv()
    val fractionalScale = fractionalContentScale(os, javaScale, javaScaleEnabled, environment)
    val scale = if (fractionalScale != null) "1" else desktopUiScale(os, javaScale, javaScaleEnabled, environment, ::queryHyprland)
    if (scale != null || javaScale != null || (javaScaleEnabled != null && javaScaleEnabled != "true")) {
        // Skiko's Linux DPI setup can overwrite both Java properties.
        System.setProperty("skiko.linux.autodpi", "false")
    }
    if (scale != null) System.setProperty(JAVA_SCALE, scale)
    return fractionalScale
}

internal fun desktopUiScale(
    osName: String,
    javaScale: String?,
    javaScaleEnabled: String?,
    env: Map<String, String>,
    hyprctl: (List<String>) -> String?,
): String? {
    if (osName != "Linux" || javaScale != null || (javaScaleEnabled != null && javaScaleEnabled != "true")) return null
    scaleForAwt(env["ANIBEAVER_UI_SCALE"]?.trim()?.toDoubleOrNull())?.let { return it }

    // Only compensate when Hyprland explicitly leaves XWayland clients unscaled.
    if (listOf("DISPLAY", "WAYLAND_DISPLAY", "HYPRLAND_INSTANCE_SIGNATURE").any { env[it].isNullOrBlank() }) return null
    val option = parseJson(hyprctl(listOf("getoption", "xwayland:force_zero_scaling"))) as? JsonObject ?: return null
    val unscaled = (option["bool"] as? JsonPrimitive)?.booleanOrNull
        ?: ((option["int"] as? JsonPrimitive)?.intOrNull == 1)
    if (!unscaled) return null

    val monitors = parseJson(hyprctl(listOf("monitors"))) as? JsonArray ?: return null
    val focused = monitors.filterIsInstance<JsonObject>().singleOrNull {
        (it["focused"] as? JsonPrimitive)?.booleanOrNull == true
    } ?: return null
    return scaleForAwt((focused["scale"] as? JsonPrimitive)?.doubleOrNull)?.takeUnless { it == "1" }
}

// Linux/X11 AWT truncates fractional scales. Round to the nearest supported step instead.
private fun scaleForAwt(scale: Double?): String? = scale
    ?.takeIf { it in 1.0..4.0 }
    ?.roundToInt()?.toString()

internal fun fractionalContentScale(os: String, javaScale: String?, javaScaleEnabled: String?, env: Map<String, String>): Float? {
    if (os != "Linux" || javaScale != null || (javaScaleEnabled != null && javaScaleEnabled != "true")) return null
    // Keep the native surface at 1× for fractional overrides, including compact content.
    return env["ANIBEAVER_UI_SCALE"]?.trim()?.toFloatOrNull()?.takeIf { it in 0.5f..4f && it % 1f != 0f }
}

internal fun desktopContentDensity(density: Density, scale: Float?): Density =
    if (scale == null) density else Density(scale, density.fontScale)

private fun parseJson(output: String?) = try {
    output?.let(Json::parseToJsonElement)
} catch (_: SerializationException) {
    null
}

private fun queryHyprland(args: List<String>): String? {
    val process = try {
        ProcessBuilder(listOf("hyprctl", "-j") + args)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    } catch (_: IOException) {
        return null
    }
    return try {
        // If IPC stalls (or the pipe fills), keep startup bounded and fall back to Java's default.
        if (process.waitFor(300, TimeUnit.MILLISECONDS) && process.exitValue() == 0) {
            process.inputStream.bufferedReader().use { it.readText() }
        } else null
    } catch (_: IOException) {
        null
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    } finally {
        if (process.isAlive) process.destroyForcibly()
        process.inputStream.close()
        process.outputStream.close()
    }
}

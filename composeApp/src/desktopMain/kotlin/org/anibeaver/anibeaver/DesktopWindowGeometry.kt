package org.anibeaver.anibeaver

import com.sun.jna.platform.linux.LibC
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val AWT_WM_OVERRIDE = "_JAVA_AWT_WM_NONREPARENTING"

internal fun configureDesktopWindowGeometry(
    osName: String = System.getProperty("os.name"),
    env: Map<String, String> = System.getenv(),
    xprop: (List<String>) -> String? = ::queryWindowProperty,
) {
    if (AWT_WM_OVERRIDE in env || !isHyprlandXWayland(osName, env, xprop)) return
    try {
        // X11 AWT caches this classification using native getenv, not a JVM property.
        // Do not overwrite even an empty operator-supplied value.
        LibC.INSTANCE.setenv(AWT_WM_OVERRIDE, "1", 0)
    } catch (_: LinkageError) {
        // Optional workaround: keep AWT defaults if JNA or libc is unavailable.
    } catch (_: RuntimeException) {
        // Some JNA loading failures are runtime exceptions rather than linkage errors.
    }
}

private fun queryWindowProperty(args: List<String>): String? = try {
    val process = ProcessBuilder(listOf("xprop", "-len", "128") + args)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .apply {
            environment()["LC_ALL"] = "C"
            environment().remove("XPROPFORMATS")
        }
        .start()
    try {
        if (!process.waitFor(300, TimeUnit.MILLISECONDS) || process.exitValue() != 0) null
        else process.inputStream.let { output ->
            // Read only buffered bytes after exit; don't wait for EOF or trust arbitrary property sizes.
            val size = output.available()
            if (size in 1..1024) output.readNBytes(size).decodeToString() else null
        }
    } finally {
        if (process.isAlive) process.destroyForcibly()
        process.inputStream.close()
        process.outputStream.close()
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
} catch (_: InterruptedException) {
    Thread.currentThread().interrupt()
    null
}

private const val WM_CHECK = "_NET_SUPPORTING_WM_CHECK"
private const val WM_NAME = "_NET_WM_NAME"
private val wmCheck = Regex("$WM_CHECK\\(WINDOW\\): window id # (0x[1-9a-fA-F][0-9a-fA-F]{0,7})")

internal fun isHyprlandXWayland(osName: String, env: Map<String, String>, xprop: (List<String>) -> String?): Boolean {
    if (osName != "Linux" || listOf("DISPLAY", "WAYLAND_DISPLAY", "HYPRLAND_INSTANCE_SIGNATURE").any { env[it].isNullOrBlank() }) {
        return false
    }
    // The inherited Hyprland variables alone don't identify a nested X server's window manager.
    val check = xprop(listOf("-root", WM_CHECK))?.trim() ?: return false
    val id = wmCheck.matchEntire(check)?.groupValues?.get(1) ?: return false
    val wm = xprop(listOf("-id", id, WM_CHECK, WM_NAME))?.trim()?.lines() ?: return false
    return wm == listOf(check, "$WM_NAME(UTF8_STRING) = \"Hyprland :D\"")
}

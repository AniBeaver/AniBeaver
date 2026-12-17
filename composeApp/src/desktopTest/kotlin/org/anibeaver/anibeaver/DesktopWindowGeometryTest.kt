package org.anibeaver.anibeaver

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import com.sun.jna.platform.linux.LibC
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopWindowGeometryTest {
    private val env = mapOf("DISPLAY" to ":42", "WAYLAND_DISPLAY" to "wayland-1", "HYPRLAND_INSTANCE_SIGNATURE" to "hyprland")

    @Test
    fun recognizesHyprlandOnTheXDisplayTheAppWillUse() {
        assertTrue(isHyprlandXWayland("Linux", env, ::hyprlandXprop))
    }

    @Test
    fun doesNotQueryWithoutLinuxAndAnXWaylandSession() {
        val unexpected: (List<String>) -> String? = { error("Unexpected xprop invocation: $it") }
        assertFalse(isHyprlandXWayland("Mac OS X", env, unexpected))
        assertFalse(isHyprlandXWayland("Windows 11", env, unexpected))
        for (key in env.keys) {
            assertFalse(isHyprlandXWayland("Linux", env - key, unexpected), key)
            assertFalse(isHyprlandXWayland("Linux", env + (key to " "), unexpected), key)
        }
    }

    @Test
    fun ignoresOtherWindowManagersInAnInheritedHyprlandSession() {
        for (name in listOf("Openbox", "Hyprland", "Hyprland :D nested")) {
            assertFalse(isHyprlandXWayland("Linux", env) { hyprlandXprop(it).replace("Hyprland :D", name) }, name)
        }
    }

    @Test
    fun requiresBothTheRootAndTheSupportingWindowToIdentifyTheSameWindow() {
        assertFalse(isHyprlandXWayland("Linux", env) { null })
        assertFalse(isHyprlandXWayland("Linux", env) { "_NET_SUPPORTING_WM_CHECK: not found." })
        assertFalse(isHyprlandXWayland("Linux", env) { "_NET_SUPPORTING_WM_CHECK(WINDOW): window id # 0x0" })
        assertFalse(isHyprlandXWayland("Linux", env) { if (it[0] == "-root") hyprlandXprop(it) else null })
        assertFalse(isHyprlandXWayland("Linux", env) {
            if (it[0] == "-root") hyprlandXprop(it) else hyprlandXprop(it).replace("0x1234", "0x4321")
        })
    }

    @Test
    fun writesTheNativeEnvironmentWithoutReplacingAnOperatorValue() {
        if (System.getProperty("os.name") != "Linux") return
        val directory = Files.createTempDirectory("ani-awt-geometry-").toFile()
        try {
            for (mode in listOf("hyprland", "nested", "operator")) {
                val output = File(directory, "$mode.log")
                val child = ProcessBuilder(
                    "${System.getProperty("java.home")}/bin/java", "-Djava.awt.headless=true",
                    "-cp", System.getProperty("java.class.path"), GeometryProbe::class.java.name, mode,
                ).apply {
                    environment().keys.removeAll(setOf(AWT_WM_OVERRIDE, "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"))
                    if (mode == "operator") environment()[AWT_WM_OVERRIDE] = ""
                    redirectErrorStream(true)
                    redirectOutput(output)
                }.start()
                try {
                    assertTrue(child.waitFor(15, TimeUnit.SECONDS), "$mode: ${output.readText()}")
                    assertEquals(0, child.exitValue(), "$mode: ${output.readText()}")
                } finally {
                    if (child.isAlive) child.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
                }
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    object GeometryProbe {
        @JvmStatic
        fun main(args: Array<String>) {
            val mode = args.single()
            val test = DesktopWindowGeometryTest()
            val javaValue = System.getenv(AWT_WM_OVERRIDE) // Initialize Java's environment snapshot before setenv.
            val setUp = LibC.INSTANCE.getenv(AWT_WM_OVERRIDE)
            check(setUp == if (mode == "operator") "" else null) { "Unexpected starting native environment" }
            configureDesktopWindowGeometry("Linux", System.getenv() + test.env) {
                when (mode) {
                    "operator" -> error("An operator override must skip the probe")
                    "nested" -> test.hyprlandXprop(it).replace("Hyprland :D", "Openbox")
                    else -> test.hyprlandXprop(it)
                }
            }
            val expected = when (mode) {
                "hyprland" -> "1"
                "operator" -> ""
                else -> null
            }
            val actual = LibC.INSTANCE.getenv(AWT_WM_OVERRIDE)
            check(actual == expected) { "Expected native $expected, got $actual" }
            check(System.getenv(AWT_WM_OVERRIDE) == javaValue) { "Native setenv must not edit the JVM snapshot" }
        }
    }

    private fun hyprlandXprop(args: List<String>): String = when (args) {
        listOf("-root", "_NET_SUPPORTING_WM_CHECK") -> "_NET_SUPPORTING_WM_CHECK(WINDOW): window id # 0x1234\n"
        listOf("-id", "0x1234", "_NET_SUPPORTING_WM_CHECK", "_NET_WM_NAME") ->
            "_NET_SUPPORTING_WM_CHECK(WINDOW): window id # 0x1234\n_NET_WM_NAME(UTF8_STRING) = \"Hyprland :D\"\n"
        else -> error("Unexpected xprop args: $args")
    }
}

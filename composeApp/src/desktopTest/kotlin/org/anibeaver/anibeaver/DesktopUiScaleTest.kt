package org.anibeaver.anibeaver

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import androidx.compose.ui.unit.Density

class DesktopUiScaleTest {
    @Test
    fun fractionalOverrideUsesExactContentDensityWithoutChangingFontPreference() {
        val density = desktopContentDensity(Density(2f, 1.2f), 1.5f)
        assertEquals(1.5f, density.density)
        assertEquals(1.2f, density.fontScale)
        assertEquals(Density(2f, 1.2f), desktopContentDensity(Density(2f, 1.2f), null))
    }

    @Test
    fun explicitCompactScaleShrinksComposeContentWithoutShrinkingTheAwtWindow() {
        for (scale in listOf(0.5f, 0.75f)) {
            val env = linuxSession + ("ANIBEAVER_UI_SCALE" to scale.toString())
            val override = fractionalContentScale("Linux", null, null, env)
            assertEquals(scale, override)
            val content = desktopContentDensity(Density(1f, 1.2f), override)
            assertEquals(scale, content.density)
            assertEquals(1.2f, content.fontScale)
        }
        assertNull(fractionalContentScale("Linux", null, null, mapOf("ANIBEAVER_UI_SCALE" to "0.49")))
        assertNull(fractionalContentScale("Linux", "1", null, mapOf("ANIBEAVER_UI_SCALE" to "0.75")))
    }

    @Test
    fun explicitScaleWinsOverHyprland() {
        assertEquals(
            "1",
            desktopUiScale(
                osName = "Linux",
                javaScale = null,
                javaScaleEnabled = null,
                env = mapOf("ANIBEAVER_UI_SCALE" to "1"),
                hyprctl = { error("Explicit scale should not query Hyprland") },
            ),
        )
    }

    @Test
    fun usesFocusedHyprlandScaleWhenXWaylandScalingIsDisabled() {
        assertEquals("2", resolve())
    }

    @Test
    fun ignoresInvalidOverridesAndUsesTheFallback() {
        for (invalid in listOf("", "NaN", "Infinity", "0", "-2", "50", "not-a-scale")) {
            assertEquals("2", resolve(override = invalid), "Override: $invalid")
        }
    }

    @Test
    fun roundsFractionalOverridesForLinuxAwt() {
        assertEquals("2", resolve(override = " 1.85 "))
        assertEquals("3", resolve(override = "2.5"))
    }

    @Test
    fun leavesExplicitJavaScaleUntouched() {
        assertNull(desktopUiScale("Linux", "175%", null, linuxSession + ("ANIBEAVER_UI_SCALE" to "2")) {
            error("Java scale should not query Hyprland")
        })
    }

    @Test
    fun respectsJavaScalingBeingDisabled() {
        assertNull(desktopUiScale("Linux", null, "false", linuxSession + ("ANIBEAVER_UI_SCALE" to "2")) {
            error("Disabled scaling should not query Hyprland")
        })
    }

    @Test
    fun leavesOtherPlatformsUntouched() {
        assertNull(desktopUiScale("Mac OS X", null, null, linuxSession + ("ANIBEAVER_UI_SCALE" to "2")) {
            error("Non-Linux startup should not query Hyprland")
        })
    }

    @Test
    fun doesNotUseQtScaleOutsideHyprland() {
        assertNull(desktopUiScale("Linux", null, null, mapOf("DISPLAY" to ":0", "QT_SCALE_FACTOR" to "1.85")) {
            error("Non-Hyprland startup should not query Hyprland")
        })
    }

    @Test
    fun leavesCompositorScalingAlone() {
        assertNull(resolve(option = """{"bool":false}""", monitors = null))
    }

    @Test
    fun leavesDefaultAloneIfHyprlandCannotBeQueried() {
        assertNull(resolve(option = null))
        assertNull(resolve(monitors = null))
    }

    @Test
    fun leavesDefaultAloneForMalformedHyprlandReplies() {
        assertNull(resolve(option = "not json"))
        assertNull(resolve(monitors = "{}"))
        assertNull(resolve(monitors = """[{"focused":true,"scale":99}]"""))
    }

    @Test
    fun leavesDefaultAloneWhenMonitorScaleIsOne() {
        assertNull(resolve(monitors = """[{"focused":true,"scale":1}]"""))
    }

    private val linuxSession = mapOf(
        "DISPLAY" to ":0",
        "WAYLAND_DISPLAY" to "wayland-1",
        "HYPRLAND_INSTANCE_SIGNATURE" to "test",
        "QT_SCALE_FACTOR" to "1.85",
    )

    private fun resolve(
        override: String? = null,
        option: String? = """{"bool":true}""",
        monitors: String? = """[{"focused":false,"scale":1},{"focused":true,"scale":2}]""",
    ) = desktopUiScale(
        osName = "Linux",
        javaScale = null,
        javaScaleEnabled = null,
        env = if (override == null) linuxSession else linuxSession + ("ANIBEAVER_UI_SCALE" to override),
        hyprctl = {
            when (it) {
                listOf("getoption", "xwayland:force_zero_scaling") -> option
                listOf("monitors") -> monitors
                else -> error("Unexpected Hyprland query: $it")
            }
        },
    )
}

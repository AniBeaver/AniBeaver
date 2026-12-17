@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import org.anibeaver.anibeaver.core.LinkedCatalogMedia
import org.anibeaver.anibeaver.core.ParsedAutofillData
import org.anibeaver.anibeaver.core.datastructures.AutofillResultSelection
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.emptyParsedAutofillData
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.components.DialogState
import org.anibeaver.anibeaver.ui.modals.AutofillPopup
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import kotlin.test.*

class AutofillPopupLayoutTest {
    @Test
    fun previewShowsOnlyKnownScoreAndRuntime() = withPopup(linked = true, deferLookup = true) {
        finishLookup(0, emptyParsedAutofillData.copy(name_en = "Incomplete"))
        assertFalse(hasCatalogNote(), "Neither score nor runtime is known")
        scrollTo("Refresh AniList")
        activate("Refresh AniList")
        finishLookup(1, emptyParsedAutofillData.copy(name_en = "Score only", avg_score = 92f))
        scrollTo("Note: Community score across linked titles: 92.0%.")
        scrollTo("Refresh AniList", direction = -1f)
        activate("Refresh AniList")
        finishLookup(2, emptyParsedAutofillData.copy(name_en = "Runtime only", runtime = 90))
        scrollTo("Note: Total linked runtime: about 1h 30m.")
    }

    @Test
    fun shortDialogKeepsMetadataPreviewAndApplyReachable() {
        for (fontScale in listOf(1f, 1.3f)) withPopup(fontScale = fontScale, linked = true) {
            assertEquals(1, pulls)
            assertFalse(hasText("Look up metadata"), "Opening the preview is the lookup action")
            assertFalse(hasText("Watched"), "The metadata preview must not edit seasons")
            assertFalse(hasText("Add manual season"), "The metadata preview must not add seasons")
            scrollTo("Use title:")
            activate("Apply selected fields")
            activate("Yes")
            assertEquals("Example season", applied?.name)
            assertEquals(12, applied?.episodes)
        }
    }

    @Test
    fun dismissedRequestsCannotPublishIntoAReopenedPreview() = withPopup(linked = true, deferLookup = true) {
        activate("Back to entry")
        reopen()
        assertEquals(2, pulls)
        finishLookup(0, "Stale result")
        assertTrue(hasText("Loading AniList metadata…"))
        assertFalse(hasText("Stale result"))
        finishLookup(1, "Current result")
        scrollTo("Current result")
        activate("Apply selected fields")
        activate("Yes")
        assertEquals("Current result", applied?.name)
    }

    @Test
    fun refreshKeepsTheChosenTitleWhenOptionsMoveAndLeavesOtherFieldsUnchecked() = withPopup(
        linked = true, deferLookup = true,
    ) {
        finishLookup(0, emptyParsedAutofillData.copy(name_en = "English", name_rm = "Romanized", eps_total = 12, startYear = 2020))
        scrollTo("Romanized")
        activateTitleOption(1)
        scrollTo("Linked episodes: 12")
        activate("Linked episodes: 12")
        scrollTo("Refresh AniList", direction = -1f)
        activate("Refresh AniList")
        assertEquals(2, pulls)
        finishLookup(1, emptyParsedAutofillData.copy(
            name_en = "English", name_rm = "New title", name_jp = "Romanized", eps_total = 13, startYear = 2021,
        ))
        activate("Apply selected fields")
        activate("Yes")
        assertEquals("Romanized", assertNotNull(applied).name)
        assertEquals(2021, applied?.year)
        assertNull(applied?.episodes)
    }

    @Test
    fun failedRefreshBlocksApplyAndRetryKeepsTheSelection() = withPopup(linked = true, deferLookup = true) {
        finishLookup(0, "Original")
        scrollTo("Linked episodes: 12")
        activate("Linked episodes: 12")
        scrollTo("Refresh AniList", direction = -1f)
        activate("Refresh AniList")
        failLookup(1)
        assertTrue(isDisabled("Apply selected fields"))
        scrollTo("Retry AniList")
        activate("Retry AniList")
        finishLookup(2, emptyParsedAutofillData.copy(name_en = "Original", eps_total = 13, startYear = 2022))
        activate("Apply selected fields")
        activate("Yes")
        assertEquals("Original", assertNotNull(applied).name)
        assertNull(applied?.episodes)
    }

    @Test
    fun cancellingAnInFlightRefreshRequiresAFreshLookupBeforeApply() = withPopup(linked = true, deferLookup = true) {
        finishLookup(0, "Original")
        scrollTo("Refresh AniList")
        activate("Refresh AniList")
        assertEquals(2, pulls, "The refresh must be in flight before dismissal")
        assertTrue(isDisabled("Apply selected fields"))
        activate("Back to entry")
        assertNull(applied)
        reopen()
        assertEquals(3, pulls, "A canceled refresh must not restore the previous data as current")
        assertTrue(hasText("Loading AniList metadata…"))
        assertFalse(isEnabled("Apply selected fields"), "Apply cannot use the previous preview while the new lookup runs")
        finishLookup(1, "Late canceled response")
        assertTrue(hasText("Loading AniList metadata…"))
        assertFalse(hasText("Late canceled response"))
        assertFalse(isEnabled("Apply selected fields"))
        finishLookup(2, emptyParsedAutofillData.copy(name_en = "Current response", eps_total = 24))
        activate("Apply selected fields")
        activate("Yes")
        assertEquals(24, assertNotNull(applied).episodes)
        assertNull(applied?.name, "The old title is no longer available and must be opted in again")
        assertEquals(3, pulls)
    }

    @Test
    fun refreshingAChangedCountRequiresOptingInAgain() = withPopup(linked = true, deferLookup = true) {
        fun data(total: Int) = emptyParsedAutofillData.copy(
            name_en = "Example season", eps_total = total,
            linkedMedia = mapOf(123 to LinkedCatalogMedia(null, null, total, null, null, null)),
        )
        finishLookup(0, data(12))
        val first = "Season 1: 12 episodes"
        scrollTo(first)
        activate(first)
        scrollTo("Refresh AniList", direction = -1f)
        activate("Refresh AniList")
        assertTrue(isDisabled("Apply selected fields"))
        finishLookup(1, data(13))
        activate("Apply selected fields")
        activate("Yes")
        assertEquals(emptySet(), assertNotNull(applied).partTotals)
        assertEquals(13, applied?.episodes, "The legacy entry total is independent of the row choice")
    }

    @Test
    fun replacingThePartWithTheSameMediaIdInvalidatesAnOpenConfirmation() = withPopup(linked = true, deferLookup = true) {
        finishLookup(0, "Original")
        activate("Apply selected fields")
        replaceReference(Reference(note = "Replacement part", alId = "123"))
        activate("Yes")
        assertNull(applied)
        assertEquals(2, pulls, "A new part is a new review source even if the catalog ID is the same")
    }

    // Compose publishes global snapshot changes on the EDT. Render and send input there
    // too, so the test cannot reopen before the dismiss invalidation is delivered.
    private fun withPopup(
        fontScale: Float = 1f, linked: Boolean = false, deferLookup: Boolean = false, test: Popup.() -> Unit,
    ) = runBlocking(Dispatchers.Swing) {
        try {
            Popup(fontScale, linked, deferLookup).use(test)
        } finally {
            DialogState.dismiss()
        }
    }

    private class Popup(private val fontScale: Float, linked: Boolean, deferLookup: Boolean) : AutoCloseable {
        var isOpen by mutableStateOf(true)
            private set
        var references by mutableStateOf(if (linked) listOf(Reference(note = "Season", alId = "123", name = "Example season")) else emptyList())
            private set
        var pulls = 0
            private set
        var applied: AutofillResultSelection? = null
            private set
        private val pendingLookups = mutableListOf<(ParsedAutofillData) -> Unit>()
        private val pendingFailures = mutableListOf<() -> Unit>()
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(300, 180), density = Density(1f, fontScale), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            }
        )
        private val surface = Surface.makeRasterN32Premul(300, 180)
        private var time = 0L

        init {
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    AutofillPopup(
                        show = isOpen,
                        references = references,
                        onDismiss = { isOpen = false },
                        onConfirm = { applied = it },
                        onPullFromAniList = { _, _, success, failure ->
                            pulls++
                            if (deferLookup) {
                                pendingLookups += success
                                pendingFailures += { failure("Fixture refresh failed") }
                            }
                            else success(emptyParsedAutofillData.copy(name_en = "Example season", eps_total = 12))
                        },
                        forManga = false,
                        preselectFields = true,
                    )
                    DialogPopupHost()
                }
            }
            render()
        }

        fun replaceReference(reference: Reference) {
            references = listOf(reference)
            render()
        }

        fun reopen() {
            assertFalse(isOpen, "Dismiss must reach the host before reopening")
            assertFalse(hasText("Back to entry"), "The closed popup must leave composition before reopening")
            isOpen = true
            render()
        }

        fun finishLookup(index: Int, title: String) =
            finishLookup(index, emptyParsedAutofillData.copy(name_en = title, eps_total = 12))

        fun finishLookup(index: Int, data: ParsedAutofillData) {
            pendingLookups[index](data)
            render()
        }

        private fun render() = repeat(5) {
            time += 16_000_000L
            scene.render(surface.canvas.asComposeCanvas(), time)
        }

        private fun nodes(merged: Boolean = false) = owners.last().getAllSemanticsNodes(mergingEnabled = merged)
        private fun SemanticsNode.hasText(label: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        private fun SemanticsNode.isVisible() = boundsInRoot.width > 0 && boundsInRoot.height > 0

        fun hasText(label: String) = nodes().any { it.hasText(label) }

        fun hasCatalogNote() = nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith("Note:") }
        }

        fun failLookup(index: Int) {
            pendingFailures[index]()
            render()
        }

        fun isDisabled(label: String) = nodes(merged = true).any {
            it.hasText(label) && it.config.contains(SemanticsProperties.Disabled)
        }

        fun isEnabled(label: String) = nodes(merged = true).any {
            it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
        }

        fun hasVisibleText(label: String) = nodes().any { node ->
            if (!node.hasText(label) || !node.isVisible()) return@any false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            node.boundsInRoot.height >= (layouts.singleOrNull()?.size?.height ?: 1)
        }

        fun scrollTo(label: String, direction: Float = 1f) {
            val scroller = nodes().first { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
            val range = scroller.config[SemanticsProperties.VerticalScrollAxisRange]
            val scroll = scroller.config[SemanticsActions.ScrollBy].action!!
            // ScrollBy launches a Compose animation. The first group of frames need not
            // move the rounded scroll offset on every host; let each scroll settle.
            var attempts = 0
            while (!hasVisibleText(label) && attempts++ < 200) {
                val before = range.value()
                assertTrue(scroll(0f, direction * 12f))
                repeat(6) { render() }
                if (range.value() == before) break
            }
            assertTrue(hasVisibleText(label), "Scrolling did not reveal $label at 300×180 dp (font scale $fontScale): viewport=${scroller.boundsInRoot}")
        }

        fun activate(label: String) {
            assertTrue(hasVisibleText(label), "$label is not visible at 300×180 dp (font scale $fontScale)")
            val button = nodes(merged = true).first { it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && it.isVisible() }
            activate(button)
        }

        fun activateTitleOption(index: Int) {
            fun option() = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }[index]
            activate(option())
            assertEquals(true, option().config.getOrNull(SemanticsProperties.Selected))
        }

        private fun activate(button: SemanticsNode) {
            assertTrue(button.isVisible())
            assertTrue(button.config[SemanticsActions.RequestFocus].action!!.invoke())
            render()
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            render()
        }

        override fun close() {
            scene.close()
            surface.close()
        }
    }
}
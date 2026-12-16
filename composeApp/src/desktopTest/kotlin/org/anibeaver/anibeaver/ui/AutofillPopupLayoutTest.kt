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
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.DesktopApiAuthorizationHandler
import org.anibeaver.anibeaver.core.datastructures.AutofillResultSelection
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.emptyParsedAutofillData
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.components.DialogState
import org.anibeaver.anibeaver.ui.modals.AutofillPopup
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.*

class AutofillPopupLayoutTest {
    @Test
    fun shortDialogKeepsManualSeasonAndLinkActionsReachable() {
        for (fontScale in listOf(1f, 1.3f)) withPopup(fontScale = fontScale) {
            scrollTo("Add manual season")
            activate("Add manual season")
            assertEquals("", references.single().alId)
            scrollTo("Link AniList season")
            activate("Link AniList season")
            assertTrue(hasVisibleText("Search AniList for anime"))
            activate("Cancel")
            scrollTo("Watched")
            activate("Back to entry")
            assertFalse(isOpen)
        }
    }

    @Test
    fun shortDialogKeepsMetadataPreviewAndApplyReachable() {
        for (fontScale in listOf(1f, 1.3f)) withPopup(fontScale = fontScale, linked = true) {
            scrollTo("Look up metadata")
            activate("Look up metadata")
            assertEquals(2, pulls) // opening with a linked title also starts one lookup
            scrollTo("Use title:")
            activate("Apply selected fields")
            activate("Yes")
            assertEquals("Example season", applied?.name)
            assertEquals(12, applied?.episodes)
        }
    }

    private fun withPopup(fontScale: Float = 1f, linked: Boolean = false, test: Popup.() -> Unit) {
        startKoin { modules(module { single { ApiHandler(DesktopApiAuthorizationHandler()) } }) }
        try {
            Popup(fontScale, linked).use(test)
        } finally {
            DialogState.dismiss()
            stopKoin()
        }
    }

    private class Popup(private val fontScale: Float, linked: Boolean) : AutoCloseable {
        var isOpen by mutableStateOf(true)
            private set
        var references by mutableStateOf(if (linked) listOf(Reference(note = "Season", alId = "123", name = "Example season")) else emptyList())
            private set
        var pulls = 0
            private set
        var applied: AutofillResultSelection? = null
            private set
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
                        onAddReference = { references = references + it },
                        onDeleteReference = {},
                        onUpdateReference = { _, _ -> },
                        onResolveTitle = { _, _ -> },
                        onDismiss = { isOpen = false },
                        onConfirm = { applied = it },
                        onConfirmReorder = { references = it },
                        onPullFromAniList = { _, success, _ ->
                            pulls++
                            success(emptyParsedAutofillData.copy(name_en = "Example season", eps_total = 12))
                        },
                        forManga = false,
                    )
                    DialogPopupHost()
                }
            }
            render()
        }

        private fun render() = repeat(5) {
            time += 16_000_000L
            scene.render(surface.canvas.asComposeCanvas(), time)
        }

        private fun nodes(merged: Boolean = false) = owners.last().getAllSemanticsNodes(mergingEnabled = merged)
        private fun SemanticsNode.hasText(label: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        private fun SemanticsNode.isVisible() = boundsInRoot.width > 0 && boundsInRoot.height > 0

        fun hasVisibleText(label: String) = nodes().any { node ->
            if (!node.hasText(label) || !node.isVisible()) return@any false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            node.boundsInRoot.height >= (layouts.singleOrNull()?.size?.height ?: 1)
        }

        fun scrollTo(label: String) {
            val scroller = nodes().first { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
            val range = scroller.config[SemanticsProperties.VerticalScrollAxisRange]
            val scroll = scroller.config[SemanticsActions.ScrollBy].action!!
            // ScrollBy launches a Compose animation. The first group of frames need not
            // move the rounded scroll offset on every host; let each scroll settle.
            var attempts = 0
            while (!hasVisibleText(label) && range.value() < range.maxValue() && attempts++ < 200) {
                val before = range.value()
                assertTrue(scroll(0f, 12f))
                repeat(6) { render() }
                if (range.value() <= before && range.value() < range.maxValue()) {
                    error("Scroll stalled at $before/${range.maxValue()} while looking for $label at font scale $fontScale")
                }
            }
            assertTrue(hasVisibleText(label), "Scrolling did not reveal $label at 300×180 dp (font scale $fontScale): viewport=${scroller.boundsInRoot}")
        }

        fun activate(label: String) {
            assertTrue(hasVisibleText(label), "$label is not visible at 300×180 dp (font scale $fontScale)")
            val button = nodes(merged = true).first { it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && it.isVisible() }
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

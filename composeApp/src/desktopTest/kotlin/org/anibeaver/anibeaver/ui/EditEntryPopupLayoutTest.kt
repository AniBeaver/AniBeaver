@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.DesktopApiAuthorizationHandler
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Art
import org.anibeaver.anibeaver.ui.modals.EditEntryPopup
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.*

class EditEntryPopupLayoutTest {
    @Test
    fun saveWaitsForSelectedArtworkAndDoesNotAutoSubmit() {
        val selection = CompletableDeferred<Art?>()
        val artwork = Art("custom", "fixture.png")
        withEditor(600, 600, chooseArtwork = { selection.await() }) {
            chooseCover()
            trySaveWhileArtworkPending()
            assertNull(saved, "Save must not submit an older artwork value while the picker is pending")
            selection.complete(artwork)
            render()
            assertNull(saved, "Finishing the artwork operation must not submit the entry")
            activate("Save changes")
            assertEquals(artwork, saved?.coverArt)
        }
    }

    @Test
    fun cancellingTheArtworkSelectionLetsTheUserSaveAgain() {
        val selection = CompletableDeferred<Art?>()
        withEditor(600, 600, chooseArtwork = { selection.await() }) {
            chooseCover()
            trySaveWhileArtworkPending()
            assertNull(saved)
            selection.complete(null)
            render()
            activate("Save changes")
            assertEquals("", assertNotNull(saved).coverArt.localPath)
        }
    }

    @Test
    fun closingTheEditorDiscardsAnUnfinishedArtworkSelection() {
        val selection = CompletableDeferred<Art?>()
        withEditor(600, 600, chooseArtwork = { selection.await() }) {
            chooseCover()
            activate("Cancel")
            assertFalse(isOpen)
            selection.complete(Art("custom", "fixture.png"))
            render()
            assertNull(saved)
        }
    }

    @Test
    fun shortEditorCanReachDescriptionWithoutScrollingAwayActions() = withEditor(480, 180) {
        assertLabelFits("Seasons & AniList")
        scrollTo("Description")
        setText("Description", "Edited in a short window")
        assertLabelFits("Cancel")
        activate("Save changes")
        assertEquals("Edited in a short window", saved?.description)
    }

    @Test
    fun narrowEditorKeepsMangaInputsUsable() = withEditor(280, 500, forManga = true) {
        for (label in listOf("Manga name", "Ch. Progress", "Chs. Total", "Rereads", "Status", "Releasing every", "Year")) {
            scrollTo(label)
            assertLabelFits(label)
        }
        scrollTo("Ch. Progress", direction = -1f)
        setText("Ch. Progress", "4")
        activate("Save changes")
        assertEquals(4, saved?.episodesProgress)
        assertEquals(EntryType.Manga, saved?.type)
    }

    @Test
    fun shortNarrowEditorCanAddAndSaveAManualSeason() = withEditor(300, 220) {
        activate("Seasons & AniList")
        scrollTo("Add manual season")
        activate("Add manual season")
        scrollTo("Watched")
        setText("Watched", "3")
        scrollTo("Total")
        setText("Total", "12")
        activate("Back to entry")
        activate("Save changes")
        val season = assertNotNull(saved).references.single()
        assertEquals("", season.alId)
        assertEquals(3, season.progress)
        assertEquals(12, season.total)
        assertEquals(1, saved?.episodesProgress)
    }

    @Test
    fun cancelClosesShortNarrowEditorWithoutSaving() = withEditor(280, 180) {
        activate("Cancel")
        assertFalse(isOpen)
        assertNull(saved)
    }

    @Test
    fun normalAndWideEditorsKeepProgressPickersInOneRow() {
        for (width in listOf(600, 900)) {
            withEditor(width, 600) {
                val positions = listOf("Ep. Progress", "Eps Total", "Rewatches").map { label ->
                    assertLabelFits(label)
                }
                assertEquals(1, positions.map { it.top }.distinct().size)
                assertTrue(positions.zipWithNext().all { (left, right) -> left.right < right.left })
            }
        }
    }

    private fun withEditor(
        width: Int, height: Int, forManga: Boolean = false,
        chooseArtwork: suspend () -> Art? = { error("Unexpected artwork picker") },
        test: Editor.() -> Unit,
    ) {
        FileKit.init(appId = "AniBeaver-EditEntryPopupLayoutTest")
        startKoin { modules(module { single { ApiHandler(DesktopApiAuthorizationHandler()) } }) }
        try {
            Editor(width, height, forManga, chooseArtwork).use(test)
        } finally {
            stopKoin()
        }
    }

    private class Editor(val width: Int, val height: Int, forManga: Boolean, chooseArtwork: suspend () -> Art?) : AutoCloseable {
        var saved: EntryData? = null
            private set
        private var show by mutableStateOf(true)
        val isOpen get() = show
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(width, height), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            }
        )
        private val surface = Surface.makeRasterN32Premul(width, height)
        private var time = 0L

        init {
            val fixture = EntryData(title = "Example", episodesProgress = 1, episodesTotal = 12,
                type = if (forManga) EntryType.Manga else EntryType.Anime)
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    EditEntryPopup(show, { show = false }, { saved = it; show = false }, false, "", fixture, forManga, chooseArtwork = chooseArtwork)
                }
            }
            render()
        }

        fun render() = repeat(5) {
            time += 16_000_000L
            scene.render(surface.canvas.asComposeCanvas(), time)
        }

        private fun nodes(merged: Boolean = false) = owners.last().getAllSemanticsNodes(mergingEnabled = merged)
        private fun SemanticsNode.hasText(label: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        private fun SemanticsNode.visible() = boundsInRoot.width > 0 && boundsInRoot.height > 0

        fun assertLabelFits(label: String): androidx.compose.ui.geometry.Rect {
            val node = assertNotNull(nodes().firstOrNull { it.hasText(label) && it.visible() }, "$label is not visible at ${width}×$height dp")
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            val layout = layouts.single()
            assertEquals(1, layout.lineCount, "$label wraps at ${width}×$height dp")
            return node.boundsInRoot
        }

        fun scrollTo(label: String, direction: Float = 1f) {
            repeat(100) {
                if (nodes().any { it.hasText(label) && it.boundsInRoot.height >= 12f && it.visible() }) return
                val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }
                assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, direction * 28f))
                render()
            }
            val bounds = nodes().filter { it.hasText(label) }.map { it.boundsInRoot }
            val offsets = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }
                .map { "${it.value()}/${it.maxValue()}" }
            fail("Scrolling did not reveal $label at ${width}×$height dp: bounds=$bounds, scroll=$offsets")
        }

        fun activate(label: String) {
            assertLabelFits(label)
            val button = nodes(merged = true).first { it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && it.visible() }
            assertTrue(button.config[SemanticsActions.RequestFocus].action!!.invoke())
            render()
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            render()
        }

        fun chooseCover() {
            val button = nodes(merged = true).first {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("Choose cover artwork") && it.visible()
            }
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }

        fun trySaveWhileArtworkPending() {
            val button = nodes(merged = true).first { it.hasText("Save changes") && it.visible() }
            button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
            render()
        }

        fun setText(label: String, value: String) {
            val field = nodes(merged = true).first { it.hasText(label) && it.config.contains(SemanticsActions.SetText) && it.visible() }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
            render()
        }

        override fun close() {
            scene.close()
            surface.close()
        }
    }
}
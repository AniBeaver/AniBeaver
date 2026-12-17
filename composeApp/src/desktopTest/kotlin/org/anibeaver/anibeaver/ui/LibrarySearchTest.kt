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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.ui.modals.defaultFilterData
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.Canvas
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibrarySearchTest {
    @Test
    fun titleSearchNarrowsFilteredAnimeAndClearingOnlyClearsSearch() = withLibrary(
        EntryData(title = "Skyward Journey"),
        EntryData(title = "Field Notes"),
        EntryData(title = "Skyward Ending", status = Status.Completed),
        EntryData(title = "Skyward Manga", type = EntryType.Manga),
        width = 400
    ) {
        model.updateAnimeFilterData(defaultFilterData.copy(selectedStatus = listOf(Status.Watching)))
        render()
        assertSingleLine("Search titles")
        assertVisible("Field Notes")
        type("  YwArDx")
        assertVisible("No entries match your search or filters.")
        press(Key.MoveEnd)
        press(Key.Backspace)
        assertSingleLine("Clear search")
        assertVisible("Skyward Journey")
        assertHidden("Field Notes", "Skyward Ending", "Skyward Manga")

        click("Clear search")
        assertVisible("Skyward Journey", "Field Notes")
        assertHidden("Skyward Ending", "Skyward Manga", "Clear search")
        assertEquals(listOf(Status.Watching), model.animeFilterData.value?.selectedStatus)
    }

    @Test
    fun searchShowsMatchesInCollapsedGroupsWithoutChangingTheirSavedState() = withLibrary(
        EntryData(title = "Skyward Journey"),
        EntryData(title = "Forest Tales", status = Status.Completed)
    ) {
        click("Collapse All")
        assertHidden("Skyward Journey", "Forest Tales")
        type("skyward")
        assertVisible("Skyward Journey")
        assertHidden("Forest Tales")
        click("Clear search")
        assertHidden("Skyward Journey", "Forest Tales")
    }

    @Test
    fun clearingFiltersKeepsTheSearchQuery() = withLibrary(
        EntryData(title = "Forest Tales", status = Status.Completed),
        EntryData(title = "City Tales")
    ) {
        model.updateAnimeFilterData(defaultFilterData.copy(selectedStatus = listOf(Status.Watching)))
        render()
        type(" forest ")
        assertVisible("No entries match your search or filters.")

        click("Clear filters")
        assertVisible("Forest Tales", "Clear search")
        assertHidden("City Tales", "No entries match your search or filters.")
    }

    @Test
    fun emptyMangaLibraryIsDistinctFromNoMatches() = withLibrary(EntryData(title = "Night Sky")) {
        forManga = true
        render()
        assertVisible("No manga in your library yet.")
        assertHidden("Night Sky", "No entries match your search or filters.")

        EntriesController.addEntry(entryData = EntryData(title = "Night Sky Manga", type = EntryType.Manga))
        render()
        assertVisible("Night Sky Manga")
        type("missing")
        assertVisible("No entries match your search or filters.", "Clear search")
        assertHidden("Night Sky Manga", "No manga in your library yet.")

        click("Clear search")
        assertVisible("Night Sky Manga")
    }
}

internal fun withLibrary(vararg entries: EntryData, width: Int = 720, test: LibraryScene.() -> Unit) =
    withLibrary(*entries, width = width, density = Density(1f), test = test)

internal fun withLibrary(vararg entries: EntryData, width: Int, density: Density, height: Int = 1450, test: LibraryScene.() -> Unit) {
    FileKit.init(appId = "AniBeaver-LibraryBrowsingTest")
    startKoin { modules(module { single<RoomDatabase.Builder<AppDatabase>> { Room.inMemoryDatabaseBuilder<AppDatabase>() } }) }
    try {
        EntriesController.clearAllEntries()
        entries.forEach { EntriesController.addEntry(entryData = it) }
        LibraryScene(width, density, height).use(test)
    } finally {
        EntriesController.clearAllEntries()
        stopKoin()
    }
}

internal class LibraryScene(
    width: Int, density: Density, height: Int = 1450, val model: AnimeViewModel = AnimeViewModel(),
) : AutoCloseable {
    var forManga by mutableStateOf(false)
    private val owners = mutableListOf<SemanticsOwner>()
    private val scene = CanvasLayersComposeScene(
        size = IntSize(width, height), density = density, coroutineContext = Dispatchers.Unconfined,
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
        scene.setContent {
            AniBeaverTheme(darkTheme = true) {
                EntriesScreen(forManga = forManga, viewModel = model, onAddManual = {}, onAddFromAniList = {})
            }
        }
        render()
    }

    var frameStepNanos = 16_000_000L

    fun render(frames: Int = 5) = repeat(frames) { time += frameStepNanos; scene.render(surface.canvas.asComposeCanvas(), time) }

    fun resize(width: Int, height: Int) {
        scene.size = IntSize(width, height)
        render()
    }

    fun nodes(merged: Boolean = false) = owners.flatMap { it.getAllSemanticsNodes(mergingEnabled = merged) }

    fun dialogNodes(merged: Boolean = false) = if (owners.size > 1) {
        owners.last().getAllSemanticsNodes(mergingEnabled = merged)
    } else emptyList()

    private fun SemanticsNode.hasText(label: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    fun textNode(label: String) = nodes().firstOrNull { it.hasText(label) } ?: error("Text not found: $label")

    fun assertVisible(vararg labels: String) = labels.forEach { label ->
        val bounds = textNode(label).boundsInRoot
        assertTrue(bounds.width > 0 && bounds.height > 0, "$label is clipped")
    }

    fun assertHidden(vararg labels: String) = labels.forEach { label ->
        assertFalse(nodes().any { it.hasText(label) }, "Unexpected text: $label")
    }

    fun assertSingleLine(label: String) {
        assertVisible(label)
        val layouts = mutableListOf<TextLayoutResult>()
        textNode(label).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        assertEquals(1, layouts.single().lineCount, label)
    }

    fun type(text: String) {
        val field = nodes(merged = true).firstOrNull {
            it.hasText("Search titles") && it.config.contains(SemanticsActions.SetText)
        } ?: error("Title search field not found")
        assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
        assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
        render()
    }

    fun press(key: Key, frames: Int = 5) {
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        render(frames)
    }

    fun typeIntoFocusedField(text: String) {
        val keyboardSource = Canvas()
        for (char in text) {
            val event = AwtKeyEvent(keyboardSource, AwtKeyEvent.KEY_TYPED, time, 0, AwtKeyEvent.VK_UNDEFINED, char)
            scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, char.code, nativeEvent = event))
            render()
        }
    }

    fun click(label: String) {
        val node = nodes(merged = true).firstOrNull {
            it.hasText(label) && it.config.contains(SemanticsActions.OnClick)
        } ?: error("Button not found: $label")
        click(node)
    }

    fun click(node: SemanticsNode) {
        assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
        render()
    }

    override fun close() { scene.close(); surface.close() }
}

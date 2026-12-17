@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.mutableStateOf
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
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.useWriterConnection
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.LibraryRestorePreview
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import org.anibeaver.anibeaver.db.applyLibraryRestore
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.readLibrarySnapshot
import org.anibeaver.anibeaver.ui.modals.ManageTagsModal
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.Canvas
import java.awt.Toolkit
import java.awt.event.KeyEvent as AwtKeyEvent
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private inline fun <T> AppDatabase.useDatabase(block: (AppDatabase) -> T): T =
    try { block(this) } finally { close() }

class ManageTagsPopupTest {
    @Test
    fun searchStartsFocusedAndFindsTagsAcrossCategoriesWithoutSubmitting() = withManager {
        assertFocused("Search tags")
        type("  rIVer")
        assertVisible("River Works", "Studio · 2 entries")
        assertHidden("Adventure", "Akira", "Unassigned")
        type("x")
        assertVisible("No tags match your search or filters.")
        click("Clear search")
        assertVisible("Adventure", "Akira", "River Works", "Unassigned")
    }

    @Test
    fun compactManagerBrowsesCategoriesAndKeepsNewTagReachableByKeyboard() = withManager(width = 340, height = 480, fontScale = 1.3f) {
        listOf("Search tags", "All", "Genre", "Studio", "Author", "Sort: Name", "Unused only", "Create new tag", "Close").forEach(::assertSingleLine)
        activate("Studio")
        assertVisible("River Works", "Studio · 2 entries")
        assertHidden("Adventure")
        activate("Create new tag")
        assertEquals(listOf(TagType.STUDIO), createTypes)
        activate("All")
        activate("Create new tag")
        assertEquals(listOf(TagType.STUDIO, TagType.GENRE), createTypes)
        press(Key.Escape)
        assertHidden("Manage Tags")
    }

    @Test
    fun newTagIsVisibleFromActiveCategoryEvenIfSearchWouldHideIt() = withManager(realCreateDialog = true) {
        activate("Studio")
        setText("Search tags", "river")
        activate("Create new tag")
        assertVisible("New Tag")
        setText("Tag Name", "Ocean Works")
        activate("Confirm/Create/Apply")
        awaitVisible("Ocean Works")
        assertEquals(TagType.STUDIO, readTag(5)?.type)
        assertEquals("Ocean Works", readTag(5)?.name)
        assertVisible("River Works", "Studio · Unused")
    }

    @Test
    fun cancellingCreateKeepsTheManagerQueryCategoryAndScroll() = withManager(realCreateDialog = true, extraStudios = 30) {
        activate("Studio")
        setText("Search tags", "Works")
        scrollList(700f)
        val top = listPosition()
        assertTrue(top > 0f, "Fixture must scroll away from the top")
        activate("Create new tag")
        setText("Tag Name", "Abandoned")
        activate("Dismiss/Close")
        assertFieldValue("Search tags", "Works")
        assertSelected("Studio")
        assertEquals(top, listPosition())
        assertEquals(null, readTag(35))
    }

    @Test
    fun failedCreateKeepsTheDraftAndManagerPositionUntilTheUserCancels() = withManager(realCreateDialog = true, extraStudios = 30) {
        activate("Studio")
        setText("Search tags", "Works")
        scrollList(700f)
        val top = listPosition()
        assertTrue(top > 0f, "Fixture must scroll away from the top")
        sql("""CREATE TRIGGER reject_tag_creation BEFORE INSERT ON TagEntity
            BEGIN SELECT RAISE(ABORT, 'Fixture refused insert'); END""")
        activate("Create new tag")
        setText("Tag Name", "Failed draft")
        activate("Confirm/Create/Apply")
        drainLibraryWrites()
        assertVisible("The tag wasn’t saved. Your changes are still here; try again.")
        assertFieldValue("Tag Name", "Failed draft")
        activate("Dismiss/Close")
        assertFieldValue("Search tags", "Works")
        assertSelected("Studio")
        assertEquals(top, listPosition())
        assertEquals(null, readTag(35))
    }

    @Test
    fun createRevealsTheSavedTagInTheChosenCategory() = withManager(realCreateDialog = true, extraStudios = 30) {
        activate("Studio")
        setText("Search tags", "Works")
        scrollList(700f)
        activate("Create new tag")
        setText("Tag Name", "")
        type("Zebra genre")
        click("Tag Type")
        // The existing exposed popup is unmeasured with PlatformContext.Empty. Its real
        // menu action selects the category; text entry and submit go through scene keys.
        selectPopupOption("GENRE")
        activate("Confirm/Create/Apply")
        drainLibraryWrites()
        assertEquals(TagEntity(35, "Zebra genre", "#ffffff", TagType.GENRE), readTag(35))
        awaitVisible("Zebra genre")
        assertSelected("Genre")
        afterWriterCloses { assertEquals(TagEntity(35, "Zebra genre", "#ffffff", TagType.GENRE), readTag(35)) }
    }

    @Test
    fun createScrollsToTheSavedRowEvenWhenItsSortedPositionIsOffscreen() = withManager(realCreateDialog = true, extraStudios = 30) {
        activate("Studio")
        setText("Search tags", "river")
        activate("Create new tag")
        setText("Tag Name", "Zebra studio")
        activate("Confirm/Create/Apply")
        awaitVisible("Zebra studio")
        assertTrue(listPosition() > 0f)
    }

    @Test
    fun usageSortAndUnusedViewCountEachEntryOnceAcrossTheLibrary() = withManager {
        assertBefore("Adventure", "River Works")
        assertVisible("Genre · 1 entry", "Studio · 2 entries", "Genre · Unused")
        activate("Sort: Name")
        click("Most used")
        awaitVisible("Sort: Usage")
        assertBefore("River Works", "Adventure")
        activate("Unused only")
        assertVisible("Unassigned")
        assertHidden("Adventure", "River Works", "Akira")
        activate("Author")
        assertVisible("No tags match your search or filters.")
        activate("Unused only")
        assertVisible("Akira", "Author · 1 entry")
    }

    @Test
    fun renameDraftStaysLocalUntilSaveThenKeepsItsIdAfterLeavingSearchResults() = withManager {
        setText("Search tags", "river")
        activate("Edit River Works")
        assertFocused("Tag name")
        setText("Tag name", "Ocean Works")
        assertEquals("River Works", readTag(3)?.name)
        activate("Cancel")
        assertVisible("River Works", "Studio · 2 entries")
        activate("Edit River Works")
        assertFieldValue("Tag name", "River Works")
        setText("Tag name", "Ocean Works")
        setText("Hex color", "#116688")
        activate("Author")
        assertVisible("Changing the category keeps this tag on 2 entries.")
        // Hold the real writer: a second edit, cancel, or Escape must not race this save.
        assertTrue(libraryWriteLock.tryLock())
        try {
            activate("Save changes")
            assertVisible("Saving…")
            assertDisabled("Cancel")
            press(Key.Escape)
            assertVisible("Saving…")
            assertEquals("River Works", readTag(3)?.name)
        } finally {
            libraryWriteLock.unlock()
        }
        awaitVisible("No tags match your search or filters.")
        click("Clear search")
        assertVisible("Ocean Works", "Author · 2 entries")
        assertEquals(TagEntity(3, "Ocean Works", "#116688", TagType.AUTHOR), readTag(3))
        assertEquals(listOf(setOf(1, 3), setOf(2, 3)), readMemberships())
        afterWriterCloses {
            assertEquals(TagEntity(3, "Ocean Works", "#116688", TagType.AUTHOR), readTag(3))
            assertEquals(listOf(setOf(1, 3), setOf(2, 3)), readMemberships())
        }
    }

    @Test
    fun deletingAUsedTagRequiresConfirmationAndOnlyRemovesItsOwnLinks() = withManager {
        activate("Delete River Works")
        assertVisible("This will remove “River Works” from 2 entries. The entries themselves won’t be deleted.")
        press(Key.Escape)
        assertVisible("River Works", "Studio · 2 entries")
        assertEquals(listOf(setOf(1, 3), setOf(2, 3)), readMemberships())
        activate("Delete River Works")
        activate("Delete tag")
        awaitVisible("3 of 3 tags")
        assertHidden("River Works")
        assertEquals(null, readTag(3))
        assertEquals(listOf(setOf(1), setOf(2)), readMemberships())
    }

    @Test
    fun aQueuedRenameDoesNotOverwriteANewerName() = withManager {
        activate("Edit River Works")
        setText("Tag name", "My rename")
        assertTrue(libraryWriteLock.tryLock())
        try {
            queueLibraryChange {
                val updated = TagEntity(3, "Newer name", "#AABBCC", TagType.STUDIO)
                writeTag(updated)
                TagsController.updateTag(updated.id, updated.name, updated.color, updated.type)
            }
            activate("Save changes")
            assertVisible("Saving…")
        } finally {
            libraryWriteLock.unlock()
        }
        drainLibraryWrites()
        assertEquals("Newer name", readTag(3)?.name)
        assertVisible("This tag changed. Cancel and open it again before saving.")
        assertFieldValue("Tag name", "My rename")
    }

    @Test
    fun replacingAnEqualTagInvalidatesTheOldDraftButAllowsANewOne() = withManager {
        activate("Edit River Works")
        setText("Tag name", "Old draft")
        TagsController.removeTagById(3)
        TagsController.addTag("River Works", "#AABBCC", TagType.STUDIO, 3)
        render()
        assertVisible("This tag changed. Cancel and open it again before saving.")
        activate("Cancel")
        activate("Edit River Works")
        setText("Tag name", "New draft")
        activate("Save changes")
        awaitVisible("New draft")
        assertEquals("New draft", readTag(3)?.name)
    }

    @Test
    fun cancelledRestoreStillInvalidatesAQueuedRenameOfAnIdenticalReplacementTag() = withManager {
        activate("Edit River Works")
        setText("Tag name", "Stale rename")
        cancelRestoreBeforePublication { activate("Save changes") }
        drainLibraryWrites()
        assertRestoredTagAndLinks()
        assertVisible("This tag changed. Cancel and open it again before saving.")
        afterWriterCloses { assertRestoredTagAndLinks() }
    }

    @Test
    fun cancelledRestoreStillInvalidatesAQueuedDeleteWithTheSameTagAndMembershipIds() = withManager {
        activate("Delete River Works")
        cancelRestoreBeforePublication { activate("Delete tag") }
        drainLibraryWrites()
        assertRestoredTagAndLinks()
        assertVisible("This tag changed. Close this prompt and review it again.")
        afterWriterCloses { assertRestoredTagAndLinks() }
    }

    @Test
    fun writerRejectsAnIdenticalReplacementEvenIfTheOriginalTagIsStillCached() = withManager {
        activate("Delete River Works")
        replaceWithoutPublishing()
        activate("Delete tag")
        drainLibraryWrites()
        assertEquals(TagEntity(3, "River Works", "#AABBCC", TagType.STUDIO), readTag(3))
        assertEquals(listOf(setOf(1, 3), setOf(2, 3)), readMemberships())
        assertVisible("This tag changed. Close this prompt and review it again.")
    }

    @Test
    fun aMissingPersistedTagIsNotRecreatedFromAnOldDraft() = withManager {
        activate("Edit Unassigned")
        setText("Tag name", "Do not resurrect me")
        sql("DELETE FROM TagEntity WHERE id = 4")
        activate("Save changes")
        drainLibraryWrites()
        assertEquals(null, readTag(4))
        assertVisible("This tag changed. Cancel and open it again before saving.")
    }

    @Test
    fun anEditorCreatedCacheOnlyTagCanBeSavedFromTheManager() = withManager {
        val id = TagsController.addTag("Draft tag", "#AABBCC", TagType.GENRE)
        render()
        activate("Edit Draft tag")
        setText("Tag name", "Saved draft tag")
        activate("Save changes")
        awaitVisible("Saved draft tag")
        assertEquals(TagEntity(id, "Saved draft tag", "#AABBCC", TagType.GENRE), readTag(id))
    }

    @Test
    fun deleteConfirmationIsInvalidatedWhenAnotherEntryGainsTheTagBeforeTheWrite() = withManager {
        activate("Delete River Works")
        assertTrue(libraryWriteLock.tryLock())
        try {
            queueLibraryChange {
                getRoomDatabase(Room.databaseBuilder<AppDatabase>(path)).useDatabase { db ->
                    db.getDao().upsert(AnimeEntryEntity(id = 3, animeName = "New entry"))
                    db.tagDao().upsertEntryTags(listOf(EntryTagEntity(3, 3)))
                }
                EntriesController.addEntry(3, EntryData(title = "New entry", studioIds = listOf(3)))
            }
            activate("Delete tag")
        } finally {
            libraryWriteLock.unlock()
        }
        drainLibraryWrites()
        assertEquals("River Works", readTag(3)?.name)
        assertEquals(listOf(setOf(1, 3), setOf(2, 3), setOf(3)), readMemberships())
        assertVisible("Tag usage changed. Close this prompt and review it again before deleting.")
        assertDisabled("Delete tag")
    }

    @Test
    fun equalCountWithDifferentMembershipRequiresOpeningANewConfirmation() = withManager {
        activate("Delete River Works")
        assertVisible("This will remove “River Works” from 2 entries. The entries themselves won’t be deleted.")
        queueLibraryChange {
            getRoomDatabase(Room.databaseBuilder<AppDatabase>(path)).useDatabase { db ->
                db.getDao().upsert(AnimeEntryEntity(id = 3, animeName = "Replacement entry"))
                db.tagDao().clearEntryTags(2)
                db.tagDao().upsertEntryTags(listOf(EntryTagEntity(2, 2), EntryTagEntity(3, 3)))
            }
            EntriesController.updateEntry(2, EntryData(title = "Manga", type = EntryType.Manga, authorIds = listOf(2)))
            EntriesController.addEntry(3, EntryData(title = "Replacement entry", studioIds = listOf(3)))
        }
        drainLibraryWrites()
        // The count never changed. This is still only one approval for the original IDs.
        assertVisible("Tag usage changed. Close this prompt and review it again before deleting.")
        assertDisabled("Delete tag")
        assertEquals(listOf(setOf(1, 3), setOf(2), setOf(3)), readMemberships())
        activate("Cancel")
        activate("Delete River Works")
        activate("Delete tag")
        awaitVisible("3 of 3 tags")
        assertEquals(listOf(setOf(1), setOf(2), emptySet()), readMemberships())
        afterWriterCloses {
            assertEquals(null, readTag(3))
            assertEquals(listOf(setOf(1), setOf(2), emptySet()), readMemberships())
        }
    }

    @Test
    fun aConfirmationThatReportedChangedUsageStaysInvalidWhenTheLinksReturn() = withManager {
        activate("Delete River Works")
        setRiverWorksSecondLink(3)
        drainLibraryWrites()
        assertDisabled("Delete tag")
        setRiverWorksSecondLink(2)
        drainLibraryWrites()
        assertEquals(listOf(setOf(1, 3), setOf(2, 3), emptySet()), readMemberships())
        assertDisabled("Delete tag")
    }

    @Test
    fun failedSaveKeepsDraftAndAllowsRetry() = withManager {
        activate("Edit River Works")
        setText("Tag name", "Ocean Works")
        sql("""CREATE TRIGGER reject_tag_update BEFORE UPDATE ON TagEntity
            BEGIN SELECT RAISE(ABORT, 'Fixture refused update'); END""")
        activate("Save changes")
        awaitVisible("The tag wasn’t saved. Your changes are still here; try again.")
        assertEquals("River Works", readTag(3)?.name)
        assertFieldValue("Tag name", "Ocean Works")
        sql("DROP TRIGGER reject_tag_update")
        activate("Save changes")
        awaitVisible("Ocean Works")
        assertEquals("Ocean Works", readTag(3)?.name)
    }

    private fun withManager(
        width: Int = 840, height: Int = 660, fontScale: Float = 1f, realCreateDialog: Boolean = false,
        extraStudios: Int = 0,
        test: ManagerScene.() -> Unit,
    ) {
        val directory = Files.createTempDirectory("anibeaver-manage-tags-").toFile()
        val path = directory.resolve("library.db").absolutePath
        val previousId = runCatching { FileKit.appId }.getOrNull()
        FileKit.init("AniBeaver-ManageTagsTest", directory, directory)
        startKoin { modules(module {
            single<RoomDatabase.Builder<AppDatabase>> { Room.databaseBuilder<AppDatabase>(path) }
        }) }
        try {
            val tags = listOf(
                TagEntity(1, "Adventure", "#AABBCC", TagType.GENRE),
                TagEntity(2, "Akira", "#AABBCC", TagType.AUTHOR),
                TagEntity(3, "River Works", "#AABBCC", TagType.STUDIO),
                TagEntity(4, "Unassigned", "#AABBCC", TagType.GENRE),
            ) + List(extraStudios) { i -> TagEntity(5 + i, "Studio ${i.toString().padStart(2, '0')} Works", "#AABBCC", TagType.STUDIO) }
            runBlocking {
                getRoomDatabase(Room.databaseBuilder<AppDatabase>(path)).useDatabase { db ->
                    db.tagDao().upsertTags(tags)
                    db.getDao().upsert(AnimeEntryEntity(id = 1, animeName = "Anime"))
                    db.getDao().upsert(AnimeEntryEntity(id = 2, animeName = "Manga", type = EntryType.Manga.id))
                    db.tagDao().upsertEntryTags(listOf(EntryTagEntity(1, 1), EntryTagEntity(1, 3), EntryTagEntity(2, 2), EntryTagEntity(2, 3)))
                }
            }
            val model = AnimeViewModel()
            // The view model owns the write connection and does not expose a close API.
            val modelDatabase = AnimeViewModel::class.java.getDeclaredField("database").run {
                isAccessible = true
                get(model) as AppDatabase
            }
            var durableCheck: (() -> Unit)? = null
            modelDatabase.useDatabase {
                SwingUtilities.invokeAndWait {
                    TagsController.clear()
                    EntriesController.clearAllEntries()
                    tags.forEach { tag -> TagsController.addTag(tag.name, tag.color, tag.type, tag.id) }
                    EntriesController.addEntry(1, EntryData(title = "Anime", studioIds = listOf(3), genreIds = listOf(1), tagIds = listOf(1)))
                    EntriesController.addEntry(2, EntryData(title = "Manga", type = EntryType.Manga, studioIds = listOf(3), authorIds = listOf(2)))
                    try {
                        ManagerScene(model, path, width, height, fontScale, realCreateDialog).use { manager ->
                            manager.test()
                            durableCheck = manager.durableCheck
                        }
                    } finally {
                        model.viewModelScope.cancel()
                    }
                }
            }
            durableCheck?.invoke()
        } finally {
            SwingUtilities.invokeAndWait {
                EntriesController.clearAllEntries()
                TagsController.clear()
            }
            stopKoin()
            FileKit.init(previousId ?: "AniBeaver-DesktopTest")
            directory.deleteRecursively()
        }
    }

    private class ManagerScene(
        private val model: AnimeViewModel, val path: String, width: Int, height: Int, fontScale: Float, realCreateDialog: Boolean,
    ) : AutoCloseable {
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(width, height), density = Density(1f, fontScale), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            },
        )
        private val surface = Surface.makeRasterN32Premul(width, height)
        private val showing = mutableStateOf(true)
        private val keyboardSource = Canvas()
        private var time = 0L
        val createTypes = mutableListOf<TagType>()
        var durableCheck: (() -> Unit)? = null
            private set

        fun afterWriterCloses(check: () -> Unit) { durableCheck = check }

        init {
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    if (realCreateDialog) {
                        EntriesScreen(forManga = false, viewModel = model, onAddManual = {}, onAddFromAniList = {})
                    } else {
                        ManageTagsModal(showing.value, { showing.value = false }, { showing.value = false }, {
                            createTypes += it
                        }, model)
                    }
                }
            }
            render()
            if (realCreateDialog) activate("Manage tags")
        }

        fun render() = repeat(6) { time += 16_000_000; scene.render(surface.canvas.asComposeCanvas(), time) }

        private fun nodes(merged: Boolean = false) = owners.last().getAllSemanticsNodes(mergingEnabled = merged)

        private fun SemanticsNode.hasLabel(label: String) =
            config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } ||
                label in config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        private fun visibleText(label: String) = nodes().firstOrNull { it.hasLabel(label) && !it.boundsInRoot.isEmpty }
            ?: throw AssertionError("Missing visible text: $label")
        fun assertVisible(vararg labels: String) = labels.forEach { visibleText(it) }
        fun assertHidden(vararg labels: String) = labels.forEach { label ->
            assertFalse(nodes().any { it.hasLabel(label) && !it.boundsInRoot.isEmpty }, "Unexpected visible text: $label")
        }
        fun assertFocused(label: String) {
            val field = field(label)
            assertTrue(field.config.getOrNull(SemanticsProperties.Focused) == true, "$label is not focused")
        }
        private fun field(label: String) = nodes(merged = true).firstOrNull {
            it.hasLabel(label) && it.config.contains(SemanticsActions.SetText) && !it.boundsInRoot.isEmpty
        } ?: throw AssertionError("Missing visible field: $label")
        fun setText(label: String, value: String) {
            val field = field(label)
            assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
            render()
        }
        fun type(value: String) = value.forEach { char ->
            val awt = AwtKeyEvent(keyboardSource, AwtKeyEvent.KEY_TYPED, time, 0, AwtKeyEvent.VK_UNDEFINED, char)
            scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, char.code, nativeEvent = awt))
            render()
        }
        fun press(key: Key) {
            for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
                scene.sendKeyEvent(KeyEvent(key, type))
                render()
            }
        }
        fun assertSingleLine(label: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            visibleText(label).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            assertEquals(1, layouts.single().lineCount, label)
        }
        fun assertBefore(first: String, second: String) = assertTrue(visibleText(first).boundsInRoot.top < visibleText(second).boundsInRoot.top)
        private fun list() = nodes().single { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
        fun listPosition() = list().config[SemanticsProperties.VerticalScrollAxisRange].value()
        fun scrollList(dy: Float) {
            assertTrue(list().config[SemanticsActions.ScrollBy].action!!.invoke(0f, dy))
            repeat(6) { render() }
        }
        fun assertSelected(label: String) = assertTrue(action(label).config.getOrNull(SemanticsProperties.Selected) == true, label)
        fun selectPopupOption(label: String) {
            val option = nodes(merged = true).single { it.hasLabel(label) && it.config.contains(SemanticsActions.OnClick) }
            assertTrue(option.config[SemanticsActions.OnClick].action!!.invoke())
            repeat(4) { render() }
        }
        private fun action(label: String) = nodes(merged = true).firstOrNull {
            it.hasLabel(label) && it.config.contains(SemanticsActions.OnClick) && !it.boundsInRoot.isEmpty
        } ?: throw AssertionError("Missing visible action: $label")
        fun click(label: String) {
            val node = action(label)
            assertFalse(node.config.contains(SemanticsProperties.Disabled), label)
            assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }
        fun activate(label: String) {
            assertTrue(action(label).config[SemanticsActions.RequestFocus].action!!.invoke())
            render()
            press(Key.Enter)
        }
        fun readTag(id: Int) = readDatabase { it.tagDao().getTagById(id) }
        private fun replacementPreview(): LibraryRestorePreview {
            val snapshot = readDatabase { it.readLibrarySnapshot() }
            val backup = ExportController.convertToExportData(
                snapshot.entries.map { if (it.id == 1) it.copy(animeName = "Restored anime") else it },
                snapshot.references, snapshot.tags,
            )
            return LibraryRestorePreview.inspect(ExportController.exportToJson(backup), true)
        }
        fun replaceWithoutPublishing() {
            val preview = replacementPreview()
            readDatabase { it.applyLibraryRestore(preview) }
        }
        fun cancelRestoreBeforePublication(queueTagAction: () -> Unit) {
            val preview = replacementPreview()
            // Own the restore caller's dispatch queue. Park exactly the continuation whose Room
            // work is visible through a freshly opened connection; then cancel its caller.
            val callbacks = LinkedBlockingQueue<Runnable>()
            val dispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) { callbacks.add(block) }
            }
            val oldTag = TagsController.tags.single { it.id == 3 }
            val restore = model.viewModelScope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
                model.applyLibraryRestore(preview, createRecoveryBackup = false).getOrThrow()
            }
            try {
                assertTrue(libraryWriteLock.isLocked)
                queueTagAction()
                while (true) {
                    val callback = checkNotNull(callbacks.poll(5, TimeUnit.SECONDS)) { "Restore did not resume" }
                    if (readDatabase { it.getDao().getAll().any { entry -> entry.animeName == "Restored anime" } }) {
                        assertTrue(TagsController.tags.single { it.id == 3 } === oldTag)
                        restore.cancel()
                        callback.run()
                        break
                    }
                    callback.run()
                }
                while (!restore.isCompleted) {
                    checkNotNull(callbacks.poll(5, TimeUnit.SECONDS)) { "Cancelled restore did not finish" }.run()
                }
                assertTrue(restore.isCancelled)
            } finally {
                restore.cancel()
            }
        }
        fun assertRestoredTagAndLinks() {
            assertEquals(TagEntity(3, "River Works", "#AABBCC", TagType.STUDIO), readTag(3))
            assertEquals(listOf(setOf(1, 3), setOf(2, 3)), readMemberships())
            assertEquals("Restored anime", EntriesController.getEntryDataById(1)?.title)
        }
        fun sql(statement: String) = readDatabase { db ->
            db.useWriterConnection { writer -> writer.usePrepared(statement) { it.step() } }
        }
        suspend fun writeTag(tag: TagEntity) =
            getRoomDatabase(Room.databaseBuilder<AppDatabase>(path)).useDatabase { it.tagDao().upsertTag(tag) }
        fun queueLibraryChange(block: suspend () -> Unit) {
            model.viewModelScope.launch { model.withLibraryWrite(block) }
        }
        fun setRiverWorksSecondLink(entryId: Int) = queueLibraryChange {
            getRoomDatabase(Room.databaseBuilder<AppDatabase>(path)).useDatabase { db ->
                db.getDao().upsert(AnimeEntryEntity(id = 3, animeName = "Third entry"))
                db.tagDao().clearEntryTags(2)
                db.tagDao().clearEntryTags(3)
                db.tagDao().upsertEntryTags(listOf(EntryTagEntity(2, 2), EntryTagEntity(entryId, 3)))
            }
            EntriesController.updateEntry(2, EntryData(title = "Manga", type = EntryType.Manga, authorIds = listOf(2),
                studioIds = if (entryId == 2) listOf(3) else emptyList()))
            EntriesController.updateEntry(3, EntryData(title = "Third entry", studioIds = if (entryId == 3) listOf(3) else emptyList()))
        }
        fun drainLibraryWrites() {
            var drained = false
            queueLibraryChange { drained = true }
            await { drained }
            assertTrue(drained, "Library writes did not drain")
        }
        fun readMemberships() = readDatabase { db ->
            db.tagDao().getEntriesWithTags().sortedBy { it.entry.id }.map { row -> row.tags.map { it.id }.toSet() }
        }
        private fun <T> readDatabase(read: suspend (AppDatabase) -> T): T = runBlocking {
            getRoomDatabase(Room.databaseBuilder<AppDatabase>(path)).useDatabase { read(it) }
        }
        fun awaitVisible(label: String) {
            await { nodes().any { it.hasLabel(label) && !it.boundsInRoot.isEmpty } }
            assertVisible(label)
        }
        private fun await(done: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            val loop = Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
            val timer = Timer(16) {
                render()
                if (done() || System.nanoTime() >= deadline) loop.exit()
            }
            timer.start()
            try { loop.enter() } finally { timer.stop() }
        }
        fun assertFieldValue(label: String, value: String) =
            assertEquals(value, field(label).config[SemanticsProperties.EditableText].text)
        fun assertDisabled(label: String) = assertTrue(action(label).config.contains(SemanticsProperties.Disabled), label)
        override fun close() { scene.close(); surface.close() }
    }
}

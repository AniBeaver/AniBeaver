@file:OptIn(
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    androidx.compose.ui.InternalComposeUiApi::class,
    androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi::class,
)

package org.anibeaver.anibeaver.ui

import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.execSQL
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import io.github.vinceglb.filekit.FileKit
import java.awt.Canvas
import java.awt.Toolkit
import java.nio.file.Files
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.withLookup
import org.anibeaver.anibeaver.App
import org.anibeaver.anibeaver.Screens
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.saveEditorEntry
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.event.KeyEvent as AwtKeyEvent

class EditorSaveSessionTest {
    @Test
    fun rejectedCreatePreservesMetadataSelectionDuringSave() = withLookup(
        """{"data":{"Page":{"media":[{"id":42,"title":{"english":"Fixture Season","native":null},"episodes":12}]}}}""",
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Provider title"},"episodes":12}}}""",
    ) { api, requests ->
        var afterRejectedSave: androidx.compose.ui.state.ToggleableState? = null
        withLibrary(api = api, prepare = { database ->
            database.useWriterConnection { connection ->
                connection.execSQL("""
                    CREATE TRIGGER reject_fixture_create BEFORE INSERT ON AnimeEntryEntity
                    WHEN NEW.animeName = 'Fixture Season' BEGIN SELECT RAISE(ABORT, 'test write failure'); END
                """.trimIndent())
            }
        }) { view, model, writer ->
            val nav = view.startApp()
            view.await { nav.currentBackStackEntry?.destination?.route == Screens.Anime.name && !libraryWriteLock.isLocked }
            view.click("Add from AniList")
            view.setField("Title", "Fixture Season")
            view.await { view.hasText("Fixture Season") }
            view.click("Fixture Season")
            view.await { view.hasText("Choose fields to apply") }
            view.scrollToControl("Use title:")
            assertEquals(androidx.compose.ui.state.ToggleableState.On, view.toggleState("Use title:"))
            view.click("Back to entry")
            view.await { view.hasText("Create entry") }
            val oldCreate = view.captureClick("Create entry")
            view.scrollToControl("AniList metadata")
            view.click("AniList metadata")
            view.scrollToControl("Use title:")
            assertEquals(androidx.compose.ui.state.ToggleableState.On, view.toggleState("Use title:"))
            val oldTitleToggle = view.captureClick("Use title:")
            holdWriter(view, model, writer) {
                assertTrue(oldCreate())
                view.await { libraryWriteLock.isLocked && view.hasText("Saving…") }
                oldTitleToggle()
            }
            view.await { view.hasText("Choose fields to apply") }
            view.scrollToControl("Use title:")
            afterRejectedSave = view.toggleState("Use title:")
            view.click("Back to entry")
            view.assertText("Could not save the entry. Your draft is still open.")
            mapOf("First" to "First", "Second" to "Second")
        }
        assertEquals(2, requests.size)
        assertEquals(androidx.compose.ui.state.ToggleableState.On, afterRejectedSave, "Old metadata checkbox changed while Room was blocked")
    }

    @Test
    fun dirtyLibraryEditorIgnoresEscapeBeforeTheSavingFrame() = saveThenEscape(dirty = true)

    @Test
    fun cleanLibraryEditorIgnoresEscapeBeforeTheSavingFrame() = saveThenEscape(dirty = false)

    @Test
    fun libraryCancelClosesAnUnchangedEditorWithoutSaving() = withLibrary { view, model, _ ->
        view.content { EntriesScreen(false, model, {}, {}) }
        view.click("Edit")
        view.click("Cancel")
        view.assertNoText("Edit anime entry")
        view.assertNoText("Discard changes?")
        mapOf("First" to "First", "Second" to "Second")
    }

    @Test
    fun earlierCardSaveLeavesThePaletteDraftOpenAfterNavigation() = withLibrary { view, model, writer ->
        val nav = view.startApp()
        view.click("Edit")
        view.assertField("Anime Name", "First")
        view.setField("Anime Name", "First saved")
        val oldSave = view.captureClick("Save changes")
        holdWriter(view, model, writer) {
            view.pointerClick("Save changes")
            view.await { libraryWriteLock.isLocked }
            nav.navigate(Screens.Manga.name)
            view.render()
            view.assertNoText("Edit anime entry")
            view.press(Key.K, ctrl = true)
            view.render()
            view.setField("Search commands and titles", "Second")
            view.press(Key.Enter)
            view.render()
            view.assertField("Anime Name", "Second")
            view.setField("Anime Name", "Second unsaved draft")
            oldSave()
        }
        view.assertField("Anime Name", "Second unsaved draft")
        view.assertText("Save changes")
        mapOf("First" to "First saved", "Second" to "Second")
    }

    @Test
    fun paletteCreateIgnoresSameFrameEscapeAndDuplicateSave() = withLibrary { view, model, writer ->
        view.startApp()
        view.press(Key.K, ctrl = true)
        view.render()
        view.setField("Search commands and titles", "Add anime")
        view.press(Key.Enter)
        view.render()
        view.setField("Anime Name", "Created")
        holdWriter(view, model, writer) {
            view.pointerClick("Create entry")
            view.press(Key.Escape)
            view.pointerClick("Create entry")
            view.render()
            view.assertNoText("Discard changes?")
            view.assertText("Saving…")
            view.await { libraryWriteLock.isLocked }
        }
        view.assertNoText("Add anime manually")
        mapOf("First" to "First", "Second" to "Second", "Created" to "Created")
    }

    @Test
    fun cardSaveRejectsTypingWhileSavingIsVisible() = titleStaysSubmitted(palette = false)

    @Test
    fun paletteCreateRejectsTypingWhileSavingIsVisible() = titleStaysSubmitted(palette = true)

    @Test
    fun cardSaveRejectsTypingBeforeTheFirstSavingFrame() = titleStaysSubmitted(palette = false, sameFrame = true)

    private fun titleStaysSubmitted(palette: Boolean, sameFrame: Boolean = false) {
        var whileSaving: String? = null
        withLibrary { view, model, writer ->
            val nav = view.startApp()
            view.await { nav.currentBackStackEntry?.destination?.route == Screens.Anime.name && !libraryWriteLock.isLocked }
            if (palette) openPaletteCreate(view) else view.click("Edit")
            val save = if (palette) "Create entry" else "Save changes"
            val dialog = if (palette) "Add anime manually" else "Edit anime entry"
            view.setField("Anime Name", "Submitte")
            view.focusField("Anime Name")
            view.assertFocused("Anime Name")
            view.typeAtEnd('d')
            view.render()
            view.assertField("Anime Name", "Submitted")
            holdWriter(view, model, writer) {
                if (sameFrame) {
                    // Activate the rendered button without moving focus from the title field.
                    assertTrue(view.captureClick(save)())
                    view.assertFocused("Anime Name")
                } else {
                    view.pointerClick(save)
                    view.await { libraryWriteLock.isLocked && view.hasText("Saving…") }
                    view.focusField("Anime Name") // A locked field may refuse focus; still send the key.
                }
                view.typeAtEnd('X')
                view.await { libraryWriteLock.isLocked && view.hasText("Saving…") }
                whileSaving = view.fieldText("Anime Name")
            }
            view.assertNoText(dialog)
            if (palette) mapOf("First" to "First", "Second" to "Second", "Submitted" to "Submitted")
            else mapOf("First" to "Submitted", "Second" to "Second")
        }
        assertEquals("Submitted", whileSaving, "Title changed while the submitted value was being saved")
    }

    @Test
    fun cardSaveRejectsPointerAndStaleCountChanges() = withLibrary(verifyReopened = { db ->
        assertEquals(3, db.getDao().getAll().single { it.animeName == "First" }.episodesProgress)
    }) { view, model, writer ->
        view.content { EntriesScreen(false, model, {}, {}) }
        view.click("Edit")
        view.scrollToField("Ep. Progress")
        view.setField("Ep. Progress", "3")
        val editProgress = view.captureSetText("Ep. Progress")
        holdWriter(view, model, writer) {
            view.pointerClick("Save changes")
            view.await { libraryWriteLock.isLocked && view.hasText("Saving…") }
            val progress = view.fieldBounds("Ep. Progress")
            view.pointerClick("+") { it.top in progress.top..progress.center.y && it.left >= progress.right }
            view.render()
            assertEquals("3", view.fieldText("Ep. Progress"), "Pointer increment changed the submitted count")
            editProgress(AnnotatedString("9"))
            view.render()
            assertEquals("3", view.fieldText("Ep. Progress"), "Stale text action changed the submitted count")
        }
        view.assertNoText("Edit anime entry")
        mapOf("First" to "First", "Second" to "Second")
    }

    @Test
    fun cardSaveRejectsStaleTagConfirmationBeforeItChangesTheCatalog() = withLibrary { view, model, writer ->
        view.content { EntriesScreen(false, model, {}, {}) }
        view.click("Edit")
        view.setField("Personal tags", "Unsubmitted tag")
        val submitEntry = view.captureClick("Save changes")
        view.click("Create tag")
        val confirmTag = view.captureClick("Confirm/Create/Apply")
        holdWriter(view, model, writer) {
            // Dispatch Save from the older layer, then deliver the already-captured tag callback without rendering.
            assertTrue(submitEntry())
            confirmTag()
            view.await { libraryWriteLock.isLocked && view.hasText("Saving…") }
            assertFalse(TagsController.tags.any { it.name == "Unsubmitted tag" }, "A stale confirm created a global tag")
        }
        view.assertNoText("Edit anime entry")
        mapOf("First" to "First", "Second" to "Second")
    }

    @Test
    fun failedCreateRestoresEditingAndRetrySavesTheNewTitle() = withLibrary { view, model, writer ->
        val trigger = model.viewModelScope.launch {
            writer.useWriterConnection { connection ->
                connection.execSQL("""
                    CREATE TRIGGER reject_editor_create BEFORE INSERT ON AnimeEntryEntity
                    WHEN NEW.animeName = 'Rejected' BEGIN SELECT RAISE(ABORT, 'test write failure'); END
                """.trimIndent())
            }
        }
        val nav = view.startApp()
        view.await { trigger.isCompleted && nav.currentBackStackEntry?.destination?.route == Screens.Anime.name && !libraryWriteLock.isLocked }
        openPaletteCreate(view)
        view.setField("Anime Name", "Rejected")
        holdWriter(view, model, writer) {
            view.pointerClick("Create entry")
            view.await { libraryWriteLock.isLocked && view.hasText("Saving…") }
            view.focusField("Anime Name")
            view.typeAtEnd('X')
        }
        view.assertText("Could not save the entry. Your draft is still open.")
        view.assertField("Anime Name", "Rejected")
        view.focusField("Anime Name")
        view.assertFocused("Anime Name")
        view.typeAtEnd('!')
        view.render()
        view.assertField("Anime Name", "Rejected!")
        view.pointerClick("Create entry")
        view.await { !view.hasText("Add anime manually") }
        mapOf("First" to "First", "Second" to "Second", "Rejected!" to "Rejected!")
    }

    private fun openPaletteCreate(view: EditorScene) {
        view.press(Key.K, ctrl = true)
        view.render()
        view.setField("Search commands and titles", "Add anime")
        view.press(Key.Enter)
        view.render()
    }

    private fun saveThenEscape(dirty: Boolean) = withLibrary { view, model, writer ->
        view.content { EntriesScreen(false, model, {}, {}) }
        view.click("Edit")
        view.assertField("Anime Name", "First")
        if (dirty) view.setField("Anime Name", "First saved")

        holdWriter(view, model, writer) {
            view.pointerClick("Save changes")
            view.pressEscape()
            view.render()
            view.assertNoText("Discard changes?")
            view.assertText("Edit anime entry")
            view.assertText("Saving…")
            view.await { libraryWriteLock.isLocked }
        }
        view.assertNoText("Edit anime entry")
        mapOf("First" to if (dirty) "First saved" else "First", "Second" to "Second")
    }

    private fun withLibrary(
        verifyReopened: suspend (AppDatabase) -> Unit = {},
        api: ApiHandler? = null,
        prepare: suspend (AppDatabase) -> Unit = {},
        test: (EditorScene, AnimeViewModel, AppDatabase) -> Map<String, String>,
    ) {
        val dir = Files.createTempDirectory("editor-save-session-").toFile()
        val path = dir.resolve("library.db").absolutePath
        try {
            val rows = runBlocking {
                readDatabase(path) { db ->
                    prepare(db)
                    listOf("First", "Second").associateWith { title ->
                        assertNotNull(db.saveEditorEntry(AnimeEntryEntity(animeName = title), emptyList(), emptyList(), null))
                    }
                }
            }
            FileKit.init(appId = "AniBeaver-EditorSaveSessionTest")
            startKoin { modules(module {
                // App's two view models add callbacks to their builders; don't share a mutable builder in this fixture.
                factory<RoomDatabase.Builder<AppDatabase>> { Room.databaseBuilder<AppDatabase>(path) }
                if (api != null) single<ApiHandler> { api }
            }) }
            try {
                var expected: Map<String, String>? = null
                SwingUtilities.invokeAndWait {
                    EntriesController.clearAllEntries()
                    rows.forEach { (title, saved) -> EntriesController.addEntry(saved.id, EntryData(title = title, trackingRevision = saved.revision)) }
                    val model = AnimeViewModel()
                    val writer = AnimeViewModel::class.java.getDeclaredField("database").run {
                        isAccessible = true
                        get(model) as AppDatabase
                    }
                    try {
                        EditorScene().use { view -> expected = test(view, model, writer) }
                    } finally {
                        model.viewModelScope.cancel()
                        writer.close()
                        EntriesController.clearAllEntries()
                        TagsController.clear()
                    }
                }
                val durable = runBlocking {
                    readDatabase(path) { db ->
                        verifyReopened(db)
                        db.getDao().getAll().associate { it.id to it.animeName }
                    }
                }
                val expectedTitles = assertNotNull(expected)
                rows.forEach { (title, row) -> assertEquals(expectedTitles.getValue(title), durable[row.id]) }
                assertEquals(expectedTitles.values.sorted(), durable.values.sorted())
            } finally {
                stopKoin()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun <T> readDatabase(path: String, block: suspend (AppDatabase) -> T): T {
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        return try { block(db) } finally { db.close() }
    }

    private fun holdWriter(view: EditorScene, model: AnimeViewModel, db: AppDatabase, input: () -> Unit) {
        val acquired = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val held = model.viewModelScope.launch {
            db.useWriterConnection { writer ->
                writer.immediateTransaction {
                    acquired.complete(Unit)
                    release.await()
                }
            }
        }
        try {
            view.await { acquired.isCompleted }
            input()
        } finally {
            release.complete(Unit)
            // A save queued ahead of this barrier has published its result by the time we draw.
            val drained = model.viewModelScope.launch { model.withLibraryWrite { } }
            view.await { held.isCompleted && drained.isCompleted }
        }
    }

    private class EditorScene : AutoCloseable {
        private val size = IntSize(600, 550)
        private val surface = Surface.makeRasterN32Premul(size.width, size.height)
        private val owners = mutableListOf<SemanticsOwner>()
        private var clock = 0L
        private val scene = CanvasLayersComposeScene(
            size = size, coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val windowInfo = object : WindowInfo by PlatformContext.Empty.windowInfo {
                    override val containerSize = size
                }
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            },
        )

        fun content(block: @Composable () -> Unit) {
            scene.setContent { AniBeaverTheme(darkTheme = true) { block(); DialogPopupHost() } }
            render()
        }

        fun startApp(): NavHostController {
            val lifecycle = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
            }
            val store = ViewModelStore()
            var controller: NavHostController? = null
            scene.setContent {
                val nav = rememberNavController()
                SideEffect { controller = nav }
                DisposableEffect(nav) {
                    nav.setViewModelStore(store)
                    onDispose { store.clear() }
                }
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                    App(nav, activityKiller = {}, windowSizeClass = WindowSizeClass.calculateFromSize(DpSize(size.width.dp, size.height.dp)))
                }
            }
            render()
            return assertNotNull(controller)
        }

        fun render(frames: Int = 8) = repeat(frames) { clock += 16_000_000; scene.render(surface.canvas.asComposeCanvas(), clock) }

        fun await(done: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000
            val loop = Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
            val timer = Timer(16) { render(); if (done() || System.nanoTime() >= deadline) loop.exit() }
            timer.start()
            try { loop.enter() } finally { timer.stop() }
            assertTrue(done(), "Timed out waiting for editor/write; visible labels: ${nodes().flatMap { it.labels() }}")
        }

        private fun nodes() = owners.last().getAllSemanticsNodes(mergingEnabled = true).filterNot { it.boundsInRoot.isEmpty }
        private fun SemanticsNode.labels() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        private fun action(label: String) = nodes().first { label in it.labels() && it.config.contains(SemanticsActions.OnClick) }
        private fun field(label: String) = nodes().first { label in it.labels() && it.config.contains(SemanticsProperties.EditableText) }

        fun hasText(label: String) = nodes().any { label in it.labels() }
        fun assertText(label: String) = assertTrue(hasText(label), "Missing $label")
        fun assertNoText(label: String) = assertFalse(hasText(label), "Unexpected $label")
        fun fieldText(label: String) = field(label).config[SemanticsProperties.EditableText].text
        fun assertField(label: String, expected: String) = assertEquals(expected, fieldText(label))
        fun fieldBounds(label: String) = field(label).boundsInWindow
        fun toggleState(label: String) = action(label).config[SemanticsProperties.ToggleableState]
        fun scrollToControl(label: String) {
            repeat(20) {
                if (nodes().any { label in it.labels() && it.config.contains(SemanticsActions.OnClick) && it.boundsInRoot.height >= 24 }) return
                val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }.config[SemanticsActions.ScrollBy].action!!
                assertTrue(scroll(0f, 56f))
                render(24)
            }
            error("Could not scroll to $label; ${nodes().flatMap { it.labels() }}")
        }
        fun scrollToField(label: String) {
            repeat(8) {
                if (nodes().any { label in it.labels() && it.config.contains(SemanticsProperties.EditableText) && it.boundsInRoot.height >= 48 }) return
                val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }.config[SemanticsActions.ScrollBy].action!!
                assertTrue(scroll(0f, 100f))
                render(24)
            }
            error("Could not scroll to $label")
        }
        fun focusField(label: String) {
            field(label).config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke()
            render()
        }
        fun assertFocused(label: String) = assertEquals(true, field(label).config.getOrNull(SemanticsProperties.Focused), label)
        fun typeAtEnd(char: Char) {
            press(Key.MoveEnd)
            val native = AwtKeyEvent(Canvas(), AwtKeyEvent.KEY_TYPED, 0L, 0, AwtKeyEvent.VK_UNDEFINED, char)
            scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, char.code, nativeEvent = native))
        }
        fun captureClick(label: String) = action(label).config[SemanticsActions.OnClick].action!!
        fun click(label: String) {
            assertTrue(captureClick(label)())
            render()
        }
        fun captureSetText(label: String) = field(label).config[SemanticsActions.SetText].action!!
        fun setField(label: String, value: String) {
            assertTrue(captureSetText(label)(AnnotatedString(value)))
            render()
        }
        fun pressEscape() = press(Key.Escape)
        fun press(key: Key, ctrl: Boolean = false) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
        }

        // The desktop test compile/runtime graphs can select different Compose UI versions.
        // The single-pointer overload's arguments agree in both; its return type does not.
        private val sendPointer = ComposeScene::class.java.methods.single {
            it.name.startsWith("sendPointerEvent-") && it.parameterTypes.getOrNull(1) == Long::class.javaPrimitiveType
        }
        private val pointerEventType = PointerEventType::class.java.getMethod("unbox-impl")
        private val mouse = PointerType::class.java.getMethod("unbox-impl").invoke(PointerType.Mouse)

        fun pointerClick(label: String, matches: (Rect) -> Boolean = { true }) {
            val point = nodes().first { label in it.labels() && it.config.contains(SemanticsActions.OnClick) && matches(it.boundsInWindow) }
                .boundsInWindow.center
            fun send(type: PointerEventType, button: PointerButton? = null) {
                sendPointer.invoke(scene, pointerEventType.invoke(type), point.packedValue, 0L, clock / 1_000_000,
                    mouse, null, null, null, button)
            }
            send(PointerEventType.Move)
            send(PointerEventType.Press, PointerButton.Primary)
            send(PointerEventType.Release, PointerButton.Primary)
        }

        override fun close() { scene.close(); surface.close() }
    }
}

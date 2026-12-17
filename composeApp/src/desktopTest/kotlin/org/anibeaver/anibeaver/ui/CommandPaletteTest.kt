@file:OptIn(
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    androidx.compose.ui.InternalComposeUiApi::class,
    androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi::class,
)

package org.anibeaver.anibeaver.ui

import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.room.RoomDatabase
import com.sun.net.httpserver.HttpServer
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.App
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.DesktopApiAuthorizationHandler
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.awt.Canvas
import java.awt.Toolkit
import java.awt.event.KeyEvent as AwtKeyEvent
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandPaletteTest {
    @Test
    fun ctrlKOpensPaletteWithFocusedInputAtStartup() = withApp {
        press(Key.K, ctrl = true)
        assertText("Command palette")
        assertFocusedField("Search commands and titles")
    }

    @Test
    fun metaKFromLibrarySearchOpensPaletteAndEscapeRestoresSearchFocus() = withApp {
        focusField("Search titles")
        press(Key.K, meta = true)
        assertFocusedField("Search commands and titles")
        press(Key.Escape)
        assertNoText("Command palette")
        assertFocusedField("Search titles")
    }

    @Test
    fun arrowKeysChooseAmongLocalTitlesFromBothLibraries() = withApp {
        press(Key.K, ctrl = true)
        type("starry")
        assertText("Starry Evening")
        assertText("Starry Night")
        press(Key.DirectionDown)
        press(Key.DirectionUp)
        assertSelected("Starry Evening")
        press(Key.DirectionDown)
        assertSelected("Starry Night")
        press(Key.Enter)
        assertNoText("Command palette")
        assertText("Edit manga entry")
        assertFieldValue("Manga name", "Starry Night")
    }

    @Test
    fun navigationAndManualAddRunFromThePalette() = withApp {
        press(Key.K, ctrl = true)
        type("go to manga")
        press(Key.Enter)
        assertNoText("Command palette")
        finishNavigationTransition()
        assertText("Starry Night")
        press(Key.K, ctrl = true)
        type("new anime")
        press(Key.NumPadEnter)
        assertText("Add anime manually")
    }

    @Test
    fun editorKeepsFocusAndKeyboardInputWhenPaletteShortcutIsPressed() = withApp {
        clickDescription("Create new entry")
        focusField("Anime Name")
        press(Key.K, ctrl = true)
        press(Key.K, meta = true)
        assertNoText("Command palette")
        assertFocusedField("Anime Name")
        type("draft")
        assertFieldValue("Anime Name", "draft")
    }

    @Test
    fun quickAddKeepsThePickedTitleThroughMetadataReviewAndReopen() {
        val directory = Files.createTempDirectory("anibeaver-quick-add-").toFile()
        val path = directory.resolve("library.db").absolutePath
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val request = it.requestBody.bufferedReader().readText()
                requests.incrementAndGet()
                val body = if ("\"search\"" in request) {
                    """{"data":{"Page":{"media":[{"id":41,"title":{"english":"First match","native":null}},{"id":42,"title":{"english":"Chosen title","native":null}}]}}}"""
                } else {
                    """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"title":{"english":"Different metadata title"}}}}"""
                }
                val bytes = body.encodeToByteArray()
                it.responseHeaders.set("Content-Type", "application/json")
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        val api = ApiHandler(DesktopApiAuthorizationHandler(), "http://127.0.0.1:${server.address.port}/")
        server.start()
        try {
            withApp(database = { Room.databaseBuilder<AppDatabase>(path) }, api = api, seed = false) {
                focusDescription("Create new entry")
                press(Key.Tab, shift = true)
                press(Key.Enter)
                assertFocusedField("Title")
                type("Chosen")
                assertFieldValue("Title", "Chosen")
                awaitText("Chosen title")
                press(Key.DirectionDown)
                press(Key.Enter)
                awaitText("Apply selected fields")
                activate("Apply selected fields")
                activate("Yes")
                assertFieldValue("Anime Name", "Chosen title")
                activate("Create entry")
                awaitText("Chosen title")
            }
            val reopened = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
            try {
                runBlocking {
                    val row = reopened.getDao().getAll().single()
                    val link = reopened.referenceDao().getByEntryId(row.id).single()
                    assertEquals("Chosen title", row.animeName)
                    assertEquals(12, row.episodesTotal)
                    assertEquals("Chosen title", link.name)
                    assertEquals("42", link.anilistId)
                }
            } finally {
                reopened.close()
            }
            assertEquals(2, requests.get(), "One search and one metadata preview; no lookup to recover the picked title")
        } finally {
            api.client?.close()
            server.stop(0)
            directory.deleteRecursively()
        }
    }

    @Test
    fun libraryCardEditorKeepsTheShortcutInItsOwnFocusLayer() = withApp {
        clickDescription("Edit")
        focusField("Anime Name")
        assertFieldValue("Anime Name", "Starry Evening")
        // Control+K may delete text to the end of the line in a macOS editor.
        // The palette must not intercept it, but the editor owns its effect.
        press(Key.K, ctrl = true)
        assertNoText("Command palette")
        assertFocusedField("Anime Name")
        press(Key.K, meta = true)
        assertNoText("Command palette")
        assertFocusedField("Anime Name")
    }

    @Test
    fun enterDoesNothingOnEmptyResultsAndReopeningResetsTheQuery() = withApp {
        press(Key.K, ctrl = true)
        type("missing")
        press(Key.Enter)
        assertText("No matching commands or titles.")
        press(Key.Escape)
        press(Key.K, ctrl = true)
        assertFocusedField("Search commands and titles")
        assertFieldValue("Search commands and titles", "")
    }

    @Test
    fun selectingOffscreenResultScrollsItIntoViewInACompactWindow() = withApp(width = 400, height = 400) {
        repeat(12) { index ->
            EntriesController.addEntry(20 + index, EntryData(title = "Archive ${index.toString().padStart(2, '0')}"))
        }
        press(Key.K, ctrl = true)
        type("archive")
        repeat(11) { press(Key.DirectionDown) }
        assertText("Archive 11")
        assertSelected("Archive 11")
        assertFocusedField("Search commands and titles")
        press(Key.Enter)
        assertText("Edit anime entry")
    }
}

internal fun withApp(
    width: Int = 900,
    height: Int = 700,
    database: () -> RoomDatabase.Builder<AppDatabase> = { Room.inMemoryDatabaseBuilder<AppDatabase>() },
    api: ApiHandler? = null,
    seed: Boolean = true,
    test: PaletteScene.() -> Unit,
) {
    FileKit.init(appId = "AniBeaver-CommandPaletteTest")
    startKoin { modules(module {
        single<RoomDatabase.Builder<AppDatabase>> { database() }
        api?.let { handler -> single<ApiHandler> { handler } }
    }) }
    try {
        EntriesController.clearAllEntries()
        if (seed) {
            EntriesController.addEntry(1, EntryData(title = "Starry Evening"))
            EntriesController.addEntry(2, EntryData(title = "Starry Night", type = EntryType.Manga))
        }
        SwingUtilities.invokeAndWait { PaletteScene(width, height).use(test) }
    } finally {
        EntriesController.clearAllEntries()
        stopKoin()
    }
}

internal class PaletteScene(width: Int, height: Int) : AutoCloseable {
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
    }
    private val viewModelStore = ViewModelStore()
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
    private val keyboardSource = Canvas()
    private var time = 0L
    private val windowSize = mutableStateOf(DpSize(width.dp, height.dp))

    init {
        scene.setContent {
            val navController = rememberNavController()
            DisposableEffect(navController) {
                navController.setViewModelStore(viewModelStore)
                onDispose { viewModelStore.clear() }
            }
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                App(
                    navController = navController,
                    activityKiller = {},
                    windowSizeClass = WindowSizeClass.calculateFromSize(windowSize.value),
                )
            }
        }
        render()
    }

    fun finishNavigationTransition() = render(frames = 60)

    fun resize(width: Int, height: Int) {
        scene.size = IntSize(width, height)
        windowSize.value = DpSize(width.dp, height.dp)
        finishNavigationTransition()
    }

    private fun render(frames: Int = 5) = repeat(frames) {
        time += 16_000_000L
        scene.render(surface.canvas.asComposeCanvas(), time)
    }

    fun press(key: Key, ctrl: Boolean = false, meta: Boolean = false, shift: Boolean = false) {
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isMetaPressed = meta, isShiftPressed = shift))
        render()
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl, isMetaPressed = meta, isShiftPressed = shift))
        render()
    }

    fun type(text: String) = text.forEach { char ->
        val event = AwtKeyEvent(keyboardSource, AwtKeyEvent.KEY_TYPED, time, 0, AwtKeyEvent.VK_UNDEFINED, char)
        scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, char.code, nativeEvent = event))
        render()
    }

    private fun nodes() = owners.last().getAllSemanticsNodes(mergingEnabled = true)
    private fun SemanticsNode.hasText(label: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    fun assertText(label: String) {
        assertTrue(nodes().any { it.hasText(label) && it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }, "Missing $label")
    }

    fun assertTextAtEndOfScroll(label: String) {
        val text = owners.last().getAllSemanticsNodes(mergingEnabled = false)
            .singleOrNull { it.hasText(label) } ?: throw AssertionError("Missing $label")
        if (text.boundsInRoot.isEmpty) {
            val scroll = generateSequence(text.parent) { it.parent }.firstOrNull {
                it.config.contains(SemanticsActions.ScrollBy) &&
                    it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
            } ?: throw AssertionError("No vertical scroll ancestor for $label")
            val range = scroll.config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, range.maxValue() - range.value()))
            finishNavigationTransition()
        }
        assertText(label)
    }

    fun awaitText(label: String) {
        val deadline = System.nanoTime() + 5_000_000_000L
        val loop = Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
        val timer = Timer(16) {
            render()
            if (nodes().any { it.hasText(label) && it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 } ||
                System.nanoTime() >= deadline) loop.exit()
        }
        timer.start()
        try {
            loop.enter()
        } finally {
            timer.stop()
        }
        assertTrue(nodes().any { it.hasText(label) && it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 },
            "Missing $label; visible texts: " + nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() })
    }

    fun activate(label: String) {
        val node = assertVisibleAction(label)
        assertTrue(node.config[SemanticsActions.RequestFocus].action!!.invoke())
        render()
        press(Key.Enter)
    }

    private fun assertVisibleAction(label: String, nodeId: Int? = null): SemanticsNode =
        nodes().firstOrNull {
            (nodeId == null || it.id == nodeId) && it.hasText(label) &&
                it.config.contains(SemanticsActions.OnClick) && !it.boundsInRoot.isEmpty
        }
            ?: throw AssertionError("Missing visible action: $label")

    fun visibleActionId(label: String): Int = assertVisibleAction(label).id

    fun clickVisibleAction(label: String, nodeId: Int? = null) {
        val node = assertVisibleAction(label, nodeId)
        assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
        render()
    }

    fun navigateWithBottomBar(label: String, finishTransition: Boolean = true) {
        val destination = nodes().singleOrNull {
            it.hasText(label) && it.config.contains(SemanticsProperties.Selected) &&
                it.config.contains(SemanticsActions.OnClick) && !it.boundsInRoot.isEmpty
        } ?: throw AssertionError("Missing visible bottom bar destination: $label")
        assertTrue(destination.config[SemanticsActions.OnClick].action!!.invoke())
        if (finishTransition) finishNavigationTransition() else render()
    }

    private fun describedAction(label: String) = nodes().singleOrNull {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true &&
            it.config.contains(SemanticsActions.OnClick)
    }

    fun focusDescription(label: String) {
        val node = checkNotNull(describedAction(label)) { "Missing action: $label" }
        assertTrue(node.config[SemanticsActions.RequestFocus].action!!.invoke())
        render()
    }

    fun assertFullSidebarAction(label: String): Rect {
        val node = describedAction(label) ?: throw AssertionError("Missing sidebar action: $label")
        val bounds = node.boundsInRoot
        assertFalse(node.config.contains(SemanticsProperties.Disabled), "Disabled sidebar action: $label")
        assertTrue(bounds.width >= 48f && bounds.height >= 48f, "Clipped sidebar action $label: $bounds")
        return bounds
    }

    fun clickVisibleSidebarAction(label: String) {
        assertFullSidebarAction(label)
        clickDescription(label)
    }

    fun assertFocusedSidebarAction(label: String) {
        assertFullSidebarAction(label)
        assertEquals(true, describedAction(label)?.config?.getOrNull(SemanticsProperties.Focused), "Not focused: $label")
    }

    fun scrollSidebarTo(label: String, down: Boolean) {
        val bounds = describedAction(label)?.boundsInRoot
        if (bounds != null && bounds.height >= 48f) return
        // The rail is the only scroll surface to the left of the library content.
        val rail = nodes().singleOrNull {
            it.config.contains(SemanticsActions.ScrollBy) && it.boundsInRoot.right <= 80f
        } ?: throw AssertionError("Clipped sidebar action $label ($bounds), with no scrollable rail")
        val range = rail.config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
        assertTrue(rail.config[SemanticsActions.ScrollBy].action!!.invoke(0f, if (down) range else -range))
        finishNavigationTransition()
        assertFullSidebarAction(label)
    }

    fun assertSingleVisibleActionDescription(label: String) {
        assertEquals(1, nodes().count { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true &&
                node.config.contains(SemanticsActions.OnClick) &&
                !node.config.contains(SemanticsProperties.Disabled) && !node.boundsInRoot.isEmpty
        }, "Expected one visible and enabled action: $label")
    }

    fun assertNoText(label: String) {
        assertFalse(owners.any { owner -> owner.getAllSemanticsNodes(mergingEnabled = false).any { it.hasText(label) } }, "Unexpected $label")
    }

    private fun field(label: String) = nodes().first { it.hasText(label) && it.config.contains(SemanticsActions.SetText) }

    fun focusField(label: String) {
        assertTrue(field(label).config[SemanticsActions.RequestFocus].action!!.invoke())
        render()
    }

    fun assertFieldValue(label: String, value: String) = assertEquals(value, field(label).config[SemanticsProperties.EditableText].text)

    fun assertSelected(label: String) {
        assertTrue(nodes().any { it.hasText(label) && it.config.getOrNull(SemanticsProperties.Selected) == true }, "Not selected: $label")
    }

    fun clickDescription(label: String) {
        val node = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
        assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
        render()
    }

    fun assertFocusedField(label: String) {
        assertTrue(nodes().any { it.hasText(label) && it.config.contains(SemanticsActions.SetText) && it.config.getOrNull(SemanticsProperties.Focused) == true }, "Field not focused: $label")
    }

    override fun close() {
        scene.close()
        surface.close()
    }
}

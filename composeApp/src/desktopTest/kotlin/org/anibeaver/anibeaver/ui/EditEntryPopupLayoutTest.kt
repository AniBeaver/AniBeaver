@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.*
import androidx.room.Room
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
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
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.toReference
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.saveEditorEntry
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.components.DialogState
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
        scrollTo("Seasons")
        activateDescription("Add season")
        activate("Manual season")
        scrollTo("Watched")
        setText("Watched", "3")
        scrollTo("Total")
        setText("Total", "12")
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

    @Test
    fun offlineCreateAndReopenKeepsManualSeason() = withAniListFixture { provider ->
        val directory = Files.createTempDirectory("editor-offline-").toFile()
        val database = directory.resolve("library.db").absolutePath
        try {
            withEditor(600, 600, fixture = null, api = provider.api) {
                setText("Anime Name", "Offline entry")
                scrollTo("Seasons")
                activateDescription("Add season")
                activate("Manual season")
                scrollTo("Season name")
                setText("Season name", "Local season")
                scrollTo("Watched")
                setText("Watched", "3")
                activate("Create entry")
                val draft = assertNotNull(saved)
                runBlocking {
                    withDatabase(database) { db ->
                        assertNotNull(db.saveEditorEntry(
                            AnimeEntryEntity(animeName = draft.title.orEmpty()),
                            emptyList(),
                            draft.references.mapIndexed { index, ref -> ReferenceEntity(
                                entryId = 0, note = ref.note, anilistId = ref.alId, orderIndex = index, progress = ref.progress,
                            ) },
                            expectedRevision = null,
                        ))
                    }
                }
            }
            val reopened = runBlocking {
                withDatabase(database) { db ->
                    val row = db.getDao().getAll().single()
                    EntryData(title = row.animeName, references = db.referenceDao().getByEntryId(row.id).map { it.toReference() })
                }
            }
            withEditor(600, 600, fixture = reopened, api = provider.api) {
                assertEquals("Offline entry", fieldText("Anime Name"))
                scrollTo("Season name")
                assertEquals("Local season", fieldText("Season name"))
                scrollTo("Watched")
                assertEquals("3", fieldText("Watched"))
                activate("Cancel")
            }
            assertEquals(0, provider.requests.get(), "Local editing must make no AniList requests")
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun cancelLinkPickerThenAddLinkedSeasonAndReorderWithoutLosingManualTracking() = runBlocking {
        withAniListFixture { provider ->
            val original = Reference(note = "Manual", alId = "", progress = 3)
            withEditor(600, 600, fixture = EntryData(title = "My draft", references = listOf(original)), api = provider.api) {
                scrollTo("Seasons")
                activateDescription("Add season")
                click("From AniList…")
                awaitText("Search AniList for anime")
                activate("Cancel")
                assertEquals(0, provider.requests.get())
                scrollTo("Season name")
                assertEquals("Manual", fieldText("Season name"))
                scrollTo("Seasons", direction = -1f)
                activateDescription("Add season")
                click("From AniList…")
                awaitText("Search AniList for anime")
                setSearchText("Fixture")
                awaitText("Fixture Season")
                pressEnter()
                scrollTo("AniList: Fixture Season · default artwork source")
                activateDescription("Move Up")
                scrollTo("Seasons", direction = -1f)
                activateDescription("Add season")
                activate("Manual season")
                scrollTo("Remove Season", description = true)
                activateDescription("Remove Season")
                activate("Save changes")
                val references = assertNotNull(saved).references
                assertEquals(listOf("42", ""), references.map { it.alId })
                assertEquals(original, references.last())
                assertEquals(1, provider.requests.get(), "Linking should not fetch metadata until explicitly requested")
            }
        }
    }

    @Test
    fun firstLinkedSeasonCanBePinnedBeforeReordering() {
        val first = Reference(note = "First season", alId = "42", name = "Artwork season", progress = 3)
        val second = Reference(note = "Second season", alId = "43", name = "Other season", progress = 1)
        withEditor(600, 600, fixture = EntryData(title = "My draft", references = listOf(first, second))) {
            scrollTo("AniList: Artwork season · default artwork source")
            activateDescription("Manage AniList link", inRow = "First season")
            assertTrue(hasText("Prefer for artwork"), "The current fallback must still offer an explicit pin")
            click("Prefer for artwork")
            scrollTo("Move Down", direction = -1f, description = true)
            activateDescription("Move Down")
            scrollTo("AniList: Artwork season · preferred for artwork")
            activate("Save changes")
            assertEquals(listOf(second, first.copy(isPriority = true)), assertNotNull(saved).references)
        }
    }

    @Test
    fun failedLookupAndApplyingOnlyAnExplicitFieldPreserveTheDraft() = runBlocking {
        withAniListFixture { provider ->
            val linked = Reference(note = "Season", alId = "42", name = "Fixture Season", progress = 3)
            val entry = EntryData(title = "Original", episodesTotal = 20, releasingEvery = ReleaseSchedule.Thursday, references = listOf(linked))
            withEditor(600, 600, fixture = entry, api = provider.api) {
                setText("Anime Name", "My local draft")
                activate("Preview AniList metadata")
                awaitText("Retry AniList")
                assertFalse(hasText("Apply selected fields"))
                activate("Back to entry")
                assertEquals("My local draft", fieldText("Anime Name"))
                provider.failMetadata.set(false)
                activate("Preview AniList metadata")
                awaitText("Choose fields to apply")
                assertFalse(isActionEnabled("Apply selected fields"), "Existing drafts start with no replacement fields selected")
                scrollTo("Eps. Total: 12")
                activate("Eps. Total: 12")
                activate("Apply selected fields")
                activate("Yes")
                assertEquals("My local draft", fieldText("Anime Name"))
                activate("Save changes")
                val draft = assertNotNull(saved)
                assertEquals("My local draft", draft.title)
                assertEquals(12, draft.episodesTotal)
                assertEquals(ReleaseSchedule.Thursday, draft.releasingEvery)
                assertEquals(listOf(linked), draft.references)
                assertEquals(2, provider.requests.get())
            }
        }
    }


    private suspend fun <T> withDatabase(path: String, block: suspend (AppDatabase) -> T): T {
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        try {
            return block(db)
        } finally {
            db.close()
        }
    }

    private class AniListFixture : AutoCloseable {
        val failMetadata = AtomicBoolean(true)
        val requests = AtomicInteger()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val api = ApiHandler(DesktopApiAuthorizationHandler(), "http://127.0.0.1:${server.address.port}/")

        init {
            server.createContext("/") { exchange ->
                exchange.use {
                    val request = it.requestBody.bufferedReader().readText()
                    requests.incrementAndGet()
                    val body = when {
                        "\"search\"" in request -> """{"data":{"Page":{"media":[{"id":42,"title":{"english":"Fixture Season","native":null}}]}}}"""
                        failMetadata.get() -> """{"errors":[{"message":"fixture offline"}]}"""
                        else -> """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"title":{"english":"Provider title"}}}}"""
                    }.encodeToByteArray()
                    it.responseHeaders.set("Content-Type", "application/json")
                    it.sendResponseHeaders(200, body.size.toLong())
                    it.responseBody.write(body)
                }
            }
            server.start()
        }

        override fun close() {
            api.client?.close()
            server.stop(0)
        }
    }

    private inline fun withAniListFixture(test: (AniListFixture) -> Unit) = AniListFixture().use(test)

    private inline fun withEditor(
        width: Int, height: Int, forManga: Boolean = false,
        noinline chooseArtwork: suspend () -> Art? = { error("Unexpected artwork picker") },
        fixture: EntryData? = EntryData(title = "Example", episodesProgress = 1, episodesTotal = 12,
            type = if (forManga) EntryType.Manga else EntryType.Anime),
        api: ApiHandler? = null,
        test: Editor.() -> Unit,
    ) {
        FileKit.init(appId = "AniBeaver-EditEntryPopupLayoutTest")
        startKoin { modules(module { api?.let { handler -> single<ApiHandler> { handler } } }) }
        try {
            Editor(width, height, forManga, chooseArtwork, fixture).use(test)
        } finally {
            DialogState.dismiss()
            stopKoin()
        }
    }

    private class Editor(val width: Int, val height: Int, forManga: Boolean, chooseArtwork: suspend () -> Art?, fixture: EntryData?) : AutoCloseable {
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
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    EditEntryPopup(show, { show = false }, { saved = it; show = false }, false, "", fixture, forManga, chooseArtwork = chooseArtwork)
                    DialogPopupHost()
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

        fun scrollTo(label: String, direction: Float = 1f, description: Boolean = false) {
            repeat(100) {
                if (nodes().any { (if (description) label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    else it.hasText(label)) && it.boundsInRoot.height >= 12f && it.visible() }) return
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
            pressEnter()
        }

        fun click(label: String) {
            assertLabelFits(label)
            val node = nodes(merged = true).first { it.hasText(label) && it.visible() && it.config.contains(SemanticsActions.OnClick) }
            assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }

        fun pressEnter() {
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            render()
        }

        fun hasText(label: String) = nodes().any { it.hasText(label) }

        suspend fun awaitText(label: String) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!hasText(label) && System.nanoTime() < deadline) {
                kotlinx.coroutines.delay(10)
                render()
            }
            assertTrue(hasText(label), "Timed out waiting for $label; layers=" + owners.map { owner ->
                owner.getAllSemanticsNodes(mergingEnabled = false)
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map(AnnotatedString::text) }
            })
        }

        fun fieldText(label: String) = nodes(merged = true).first { it.hasText(label) && it.visible() }
            .config[SemanticsProperties.EditableText].text

        fun isActionEnabled(label: String) = nodes(merged = true).any {
            it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
        }

        fun activateDescription(label: String, inRow: String? = null) {
            val actions = nodes(merged = true).filter {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && it.visible() &&
                    it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
            }
            val rowTop = inRow?.let { note -> nodes(merged = true).first {
                it.config.getOrNull(SemanticsProperties.EditableText)?.text == note
            }.boundsInRoot.top }
            val button = if (rowTop == null) actions.firstOrNull() else actions.minByOrNull {
                kotlin.math.abs(it.boundsInRoot.top - rowTop)
            }
            assertNotNull(button, "$label is not a visible action")
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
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

        fun setSearchText(query: String) {
            val field = nodes(merged = true).single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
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
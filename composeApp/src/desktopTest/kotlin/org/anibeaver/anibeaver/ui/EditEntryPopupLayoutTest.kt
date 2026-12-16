@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.*
import androidx.room.Room
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.DesktopApiAuthorizationHandler
import org.anibeaver.anibeaver.api.withLookup
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Art
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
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
    fun compactEditorPlacesMetadataReviewWithSeasonActions() = withAniListFixture { provider ->
        val link = Reference(note = "Season", alId = "42", name = "Fixture Season")
        withEditor(300, 320, fixture = EntryData(title = "My draft", references = listOf(link)), api = provider.api) {
            assertFalse(hasVisibleText("Preview AniList metadata"), "Metadata review should not precede the title")
            assertLabelFits("Anime Name")
            scrollTo("Seasons")
            scrollTo("AniList metadata")
            assertLabelFits("AniList metadata")
            assertTrue(hasVisibleText("Seasons"), "Metadata review belongs in the season header")
            assertLabelFits("Save changes")
            assertEquals(0, provider.requests.get(), "Opening the editor should not fetch metadata")
        }
    }

    @Test
    fun forwardTabFromAiringScheduleReachesSeasonMetadataBeforeDescription() {
        val link = Reference(note = "Season", alId = "42", name = "Fixture Season")
        withEditor(300, 320, fixture = EntryData(title = "My draft", references = listOf(link))) {
            scrollTo("Airing every")
            focusField("Airing every")
            assertTrue(isFocused("Airing every"))

            repeat(8) {
                press(Key.Tab)
                if (isFocused("AniList metadata")) {
                    assertLabelFits("AniList metadata")
                    return@withEditor
                }
                assertFalse(isFocused("Description"), "Forward Tab reached Description before AniList metadata")
            }
            fail("Forward Tab did not reach AniList metadata from Airing every")
        }
    }

    @Test
    fun personalTagsAreReachableFromTheTitleAndAcceptAnExistingMatch() = withEditorTags {
        TagsController.addTag("Science fiction", "#ffffff", TagType.GENRE)
        val second = TagsController.addTag("Science fantasy", "#ffffff", TagType.GENRE)
        withEditor(300, 320) {
            assertLabelFits("Anime Name")
            assertLabelFits("Personal tags")
            focusField("Anime Name")
            press(Key.Tab)
            assertTrue(isFocused("Personal tags"))
            type("sci")
            press(Key.DirectionDown)
            press(Key.Tab)
            assertFalse(hasText("New Tag"))
            assertEquals("", fieldText("Personal tags"))
            assertTrue(hasText("Science fantasy"))
            activate("Save changes")
            assertEquals(listOf(second), assertNotNull(saved).genreIds)
        }
    }

    @Test
    fun cancellingTagCreationRetainsTheTypedNameForAnotherTry() = withEditorTags {
        withEditor(300, 380) {
            assertLabelFits("Create tag")
            focusField("Personal tags")
            type("Weekend queue")
            pressEnter()
            assertEquals("Weekend queue", fieldText("Tag Name"))
            click("Dismiss/Close")
            assertEquals("Weekend queue", fieldText("Personal tags"))
            assertTrue(TagsController.tags.isEmpty(), "Closing the create dialog must not create a tag")
            focusField("Personal tags")
            pressEnter()
            click("Confirm/Create/Apply")
            assertTrue(hasText("Weekend queue"))
            assertEquals("", fieldText("Personal tags"))
            val tag = TagsController.tags.single()
            assertEquals("Weekend queue", tag.name)
            activate("Save changes")
            assertEquals(listOf(tag.id), assertNotNull(saved).genreIds)
        }
    }

    @Test
    fun existingChipsDoNotPushPersonalTagEntryOffTheFirstPage() = withEditorTags {
        val tags = List(16) { TagsController.addTag("Long personal tag ${it + 1}", "#ffffff", TagType.GENRE) }
        withEditor(300, 320, fixture = EntryData(title = "My draft", genreIds = tags), fontScale = 1.3f) {
            assertLabelFits("Anime Name")
            assertLabelFits("Personal tags")
            scrollTo("Create tag")
            assertLabelFits("Create tag")
            assertLabelFits("Save changes")
        }
    }

    @Test
    fun compactMangaEditorKeepsMetadataBesideTheReferenceControlsAtLargerText() = withAniListFixture { provider ->
        val entry = EntryData(title = "Fixture manga", type = EntryType.Manga,
            references = listOf(Reference(note = "Reference", alId = "42")))
        withEditor(300, 380, forManga = true, fixture = entry, api = provider.api, fontScale = 1.5f) {
            assertLabelFits("Manga name")
            scrollTo("Personal tags")
            assertLabelFits("Personal tags")
            scrollTo("AniList references")
            assertLabelFits("AniList references")
            scrollTo("AniList metadata")
            assertLabelFits("AniList metadata")
            assertTrue(hasVisibleText("AniList references"))
            assertEquals(0, provider.requests.get())
        }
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
                assertFalse(hasText("AniList metadata"))
                assertTrue(hasText("Use + to add a season from AniList, or link an existing season, to choose metadata."))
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
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Retry AniList")
                assertFalse(hasText("Apply selected fields"))
                activate("Back to entry")
                scrollTo("Anime Name", direction = -1f)
                assertEquals("My local draft", fieldText("Anime Name"))
                provider.failMetadata.set(false)
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                assertFalse(isActionEnabled("Apply selected fields"), "Existing drafts start with no replacement fields selected")
                scrollTo("Eps. Total: 12")
                activate("Eps. Total: 12")
                activate("Apply selected fields")
                activate("Yes")
                scrollTo("Anime Name", direction = -1f)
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


    @Test
    fun checkingAllMetadataKeepsTheDraftWeekdayWhenAiringIsUnknown() {
        val upcoming = Instant.now().plusSeconds(86_400).epochSecond
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","episodes":12,
                "nextAiringEpisode":{"airingAt":$upcoming}}}}""",
        ) { api, requests ->
            val entry = EntryData(title = "My draft", episodesTotal = 20, releasingEvery = ReleaseSchedule.Thursday,
                references = listOf(Reference(note = "Season", alId = "42", name = "Fixture Season")))
            withEditor(600, 600, fixture = entry, api = api) {
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                scrollTo("Check all")
                activate("Check all")
                val airingIsUnavailable = hasText("Airing: Unknown") && !isActionEnabled("Airing: Unknown")
                activate("Apply selected fields")
                activate("Yes")
                activate("Save changes")

                val draft = assertNotNull(saved)
                assertEquals(12, draft.episodesTotal, "Check all must still apply the known episode total")
                assertEquals(ReleaseSchedule.Thursday, draft.releasingEvery)
                assertTrue(airingIsUnavailable, "An unknown weekday must not be offered as a replacement")
                assertEquals(1, requests.size)
            }
        }
    }

    @Test
    fun metadataReviewAddsOnlySelectedTagsAndRetainsDraftAndLegacyTagsAfterReopen() = runBlocking {
        withEditorTags {
            withAniListFixture { provider ->
                provider.failMetadata.set(false)
                val legacy = TagsController.addTag("Legacy personal", "#ffcc99", TagType.GENRE)
                val duplicateLegacy = TagsController.addTag("Already normalized", "#abcdef", TagType.GENRE)
                val unselected = TagsController.addTag("Shared community tag", "#99ff99", TagType.GENRE)
                val personal = TagsController.addTag("Watch together", "#ffffff", TagType.GENRE)
                val entry = EntryData(title = "My draft", genreIds = listOf(unselected, duplicateLegacy),
                    tagIds = listOf(legacy, duplicateLegacy),
                    references = listOf(Reference(note = "Season", alId = "42", name = "Fixture Season")))
                withEditor(420, 550, fixture = entry, api = provider.api) {
                    setText("Anime Name", "My edited title")
                    focusField("Personal tags")
                    type("Watch")
                    pressEnter()
                    focusField("Personal tags")
                    type("Custom queue")
                    click("Create tag")
                    click("Confirm/Create/Apply")
                    val custom = TagsController.tags.single { it.name == "Custom queue" }.id
                    val initialIds = setOf(legacy, duplicateLegacy, unselected, personal, custom)
                    focusField("Personal tags")
                    type("Not yet applied")

                    scrollTo("AniList metadata")
                    activate("AniList metadata")
                    awaitText("Choose fields to apply")
                    scrollTo("Unchecked suggestion")
                    activate("Unchecked suggestion")
                    activate("Back to entry")
                    assertNull(saved)
                    assertEquals(initialIds, TagsController.tags.map { it.id }.toSet(),
                        "Cancelling a selection must not create a tag")
                    scrollTo("Personal tags", direction = -1f)
                    assertEquals("Not yet applied", fieldText("Personal tags"))

                    scrollTo("AniList metadata")
                    activate("AniList metadata")
                    awaitText("Choose fields to apply")
                    scrollTo("Unchecked suggestion")
                    activate("Unchecked suggestion") // Clear the selection retained by the review dialog.
                    scrollTo("Imported genre", direction = -1f)
                    activate("Imported genre")
                    activate("Apply selected fields")
                    activate("Yes")
                    scrollTo("Personal tags", direction = -1f)
                    assertEquals("Not yet applied", fieldText("Personal tags"))
                    activate("Save changes")

                    val draft = assertNotNull(saved)
                    val imported = TagsController.tags.single { it.name == "Imported genre" }.id
                    val expectedIds = initialIds + imported
                    assertEquals("My edited title", draft.title)
                    assertEquals(expectedIds, draft.genreIds.toSet())
                    assertEquals(draft.genreIds.distinct(), draft.genreIds)
                    assertEquals(emptyList(), draft.tagIds, "Legacy tag IDs are normalized into genre membership")
                    assertFalse(TagsController.tags.any { it.name == "Unchecked suggestion" })
                    assertFalse(TagsController.tags.any { it.name == "Not yet applied" })
                    assertEquals(1, provider.requests.get(), "Reopening the same review uses the explicit cached preview")
                    assertDraftTagsAfterReopen(entry, draft, expectedIds)
                }
            }
        }
    }

    @Test
    fun quickAddStillOpensReviewWithTheSelectedSearchTitleAndInitialFields() = runBlocking {
        withAniListFixture { provider ->
            provider.failMetadata.set(false)
            withEditor(600, 600, fixture = null, api = provider.api, quickAddTitle = "Fixture Season") {
                awaitText("Choose fields to apply")
                assertTrue(hasText("Fixture Season"))
                assertTrue(isActionEnabled("Apply selected fields"), "Quick Add still starts with metadata selected")
                activate("Apply selected fields")
                activate("Yes")
                assertEquals("Fixture Season", fieldText("Anime Name"))
                activate("Create entry")
                val draft = assertNotNull(saved)
                assertEquals("Fixture Season", draft.title)
                assertEquals(12, draft.episodesTotal)
                assertEquals("42", draft.references.single().alId)
                assertEquals(1, provider.requests.get())
            }
        }
    }

    private suspend fun assertDraftTagsAfterReopen(original: EntryData, draft: EntryData, expected: Set<Int>) {
        val directory = Files.createTempDirectory("editor-tags-").toFile()
        val database = directory.resolve("library.db").absolutePath
        try {
            fun tagsFor(ids: List<Int>) = TagsController.tags.filter { it.id in ids }
                .map { TagEntity(id = it.id, name = it.name, color = it.color, type = it.type) }
            withDatabase(database) { db ->
                val initialIds = (original.genreIds + original.tagIds).distinct()
                val seeded = assertNotNull(db.saveEditorEntry(
                    AnimeEntryEntity(animeName = original.title.orEmpty(), genreTagIds = initialIds),
                    tagsFor(initialIds), emptyList(), expectedRevision = null,
                ))
                assertNotNull(db.saveEditorEntry(
                    AnimeEntryEntity(id = seeded.id, animeName = draft.title.orEmpty(), genreTagIds = draft.genreIds),
                    tagsFor(draft.genreIds), emptyList(), expectedRevision = seeded.revision,
                ))
            }
            withDatabase(database) { db ->
                val (entry, tags) = db.tagDao().getEntriesWithTags().single()
                assertEquals(draft.title, entry.animeName)
                assertEquals(expected, tags.map { it.id }.toSet())
                assertEquals("#ffcc99", tags.single { it.name == "Legacy personal" }.color)
                assertEquals("#99ff99", tags.single { it.name == "Shared community tag" }.color)
            }
        } finally {
            directory.deleteRecursively()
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
        private val unexpectedRequest = AtomicReference<String?>(null)
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val api = ApiHandler(DesktopApiAuthorizationHandler(), "http://127.0.0.1:${server.address.port}/")

        init {
            server.createContext("/") { exchange ->
                exchange.use {
                    val request = Json.parseToJsonElement(it.requestBody.bufferedReader().readText()).jsonObject
                    val query = request["query"]?.jsonPrimitive?.contentOrNull.orEmpty().trimStart()
                    val variables = request.getValue("variables").jsonObject
                    requests.incrementAndGet()
                    val authenticated = it.requestHeaders.getFirst("Authorization") != null
                    if (it.requestMethod != "POST" || authenticated || !query.startsWith("query ") ||
                        (!variables.containsKey("search") && !variables.containsKey("id"))) {
                        unexpectedRequest.set("${it.requestMethod} ${query.lineSequence().firstOrNull()} ${variables.keys}, authenticated=$authenticated")
                        it.sendResponseHeaders(400, -1)
                        return@createContext
                    }
                    val body = when {
                        variables.containsKey("search") -> """{"data":{"Page":{"media":[{"id":42,"title":{"english":"Fixture Season","native":null}}]}}}"""
                        failMetadata.get() -> """{"errors":[{"message":"fixture offline"}]}"""
                        else -> """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"title":{"english":"Provider title"},"genres":["Imported genre"],"tags":[{"name":"Shared community tag","rank":95},{"name":"Unchecked suggestion","rank":90}]}}}"""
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
            assertNull(unexpectedRequest.get(), "The editor may only send unauthenticated GraphQL queries")
        }
    }

    private inline fun withAniListFixture(test: (AniListFixture) -> Unit) = AniListFixture().use(test)

    private inline fun withEditorTags(test: () -> Unit) {
        TagsController.clear()
        try {
            test()
        } finally {
            TagsController.clear()
        }
    }

    private inline fun withEditor(
        width: Int, height: Int, forManga: Boolean = false,
        noinline chooseArtwork: suspend () -> Art? = { error("Unexpected artwork picker") },
        fixture: EntryData? = EntryData(title = "Example", episodesProgress = 1, episodesTotal = 12,
            type = if (forManga) EntryType.Manga else EntryType.Anime),
        api: ApiHandler? = null,
        quickAddTitle: String? = null,
        fontScale: Float = 1f,
        test: Editor.() -> Unit,
    ) {
        FileKit.init(appId = "AniBeaver-EditEntryPopupLayoutTest")
        startKoin { modules(module { api?.let { handler -> single<ApiHandler> { handler } } }) }
        try {
            Editor(width, height, forManga, chooseArtwork, fixture, quickAddTitle, fontScale).use(test)
        } finally {
            DialogState.dismiss()
            stopKoin()
        }
    }

    private class Editor(
        val width: Int, val height: Int, forManga: Boolean, chooseArtwork: suspend () -> Art?, fixture: EntryData?,
        quickAddTitle: String?, fontScale: Float,
    ) : AutoCloseable {
        var saved: EntryData? = null
            private set
        private var show by mutableStateOf(true)
        val isOpen get() = show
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
            }
        )
        private val surface = Surface.makeRasterN32Premul(width, height)
        private var time = 0L

        init {
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    EditEntryPopup(show, { show = false }, { saved = it; show = false }, quickAddTitle != null,
                        if (quickAddTitle != null) "42" else "", fixture, forManga, chooseArtwork = chooseArtwork,
                        aniListSearchTitle = quickAddTitle)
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

        fun pressEnter() = press(Key.Enter)

        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            render()
        }

        fun type(text: String) {
            text.forEach { char ->
                val event = java.awt.event.KeyEvent(
                    java.awt.Canvas(), java.awt.event.KeyEvent.KEY_TYPED,
                    0L, 0, java.awt.event.KeyEvent.VK_UNDEFINED, char,
                )
                scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, char.code, nativeEvent = event))
                render()
            }
        }

        fun hasText(label: String) = nodes().any { it.hasText(label) }
        fun hasVisibleText(label: String) = nodes().any { it.hasText(label) && it.visible() }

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

        fun focusField(label: String) {
            val field = nodes(merged = true).first {
                it.hasText(label) && it.config.contains(SemanticsActions.RequestFocus) && it.visible()
            }
            assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
            render()
        }

        fun isFocused(label: String) = nodes(merged = true).any {
            it.hasText(label) && it.config.getOrNull(SemanticsProperties.Focused) == true
        }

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
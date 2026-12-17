@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.room.Room
import androidx.room.RoomDatabase
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.sync.AniListWatchlistClient
import org.anibeaver.anibeaver.core.sync.AniListWatchlistHttp
import org.anibeaver.anibeaver.core.sync.AniListWatchlistHttpResponse
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.saveEntry
import org.anibeaver.anibeaver.ui.modals.AniListLibraryDialog
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.*

class AniListLibraryDialogTest {
    @Test
    fun defaultModeKeepsAccountControlsUnavailableEvenWithATransport() = withDialog(liveEnabled = false) { db, remote ->
        assertText("Live sync is off by default. Account access requires an authorized AniList client and a launch with ANIBEAVER_ENABLE_ANILIST_SYNC=1.")
        assertHidden("Use authorized account")
        click("Preview sample data")
        assertText("Linked season 1")
        assertHidden("AniList access token")
        click("Back")
        assertHidden("Load AniList preview")
        assertTrue(remote.operations.isEmpty())
        assertEquals(listOf(1), db.getDao().getAll().map { it.id })
    }

    @Test
    fun noTransportBeforeExplicitAccountLoad() = withDialog { _, remote ->
        assertHidden("AniList access token")
        assertTrue(remote.operations.isEmpty())
        click("Preview sample data")
        assertText("Linked season 1")
        assertHidden("AniList access token")
        assertTrue(remote.operations.isEmpty())
        click("Back")
        click("Use authorized account")
        assertTrue(node("Load AniList preview").config.contains(SemanticsProperties.Disabled))
        enterToken()
        assertTrue(remote.operations.isEmpty())
        click("Back")
        click("Use authorized account")
        assertTrue(node("Load AniList preview").config.contains(SemanticsProperties.Disabled))
        enterToken()
        click("Load AniList preview")
        awaitText("Linked season review")
        assertEquals(listOf("Viewer", "AnimeWatchlist"), remote.operations)
        assertTrue(remote.mutations.isEmpty())
    }

    @Test
    fun previewGroupsIncomingOutgoingAndConflictingFieldsWithoutWriting() = withDialog { db, remote ->
        loadPreview()
        assertText("1 incoming · 1 outgoing · 1 conflict")
        assertText("Grouped anime · Season A (AniList #101)")
        assertText("Grouped anime · Season B (AniList #102)")
        assertText("Progress incoming: Local unset · AniList 0")
        assertText("Status outgoing: Local In Progress · AniList unset")
        assertText("Progress conflict: Local 4 · AniList 8")
        assertText("Import new anime")
        assertText("3 list rows · 1 new local entries")
        assertEquals(ToggleableState.Off, node("Grouped anime · Season A — Progress incoming: Local unset · AniList 0").config[SemanticsProperties.ToggleableState])
        assertEquals(ToggleableState.Off, node("Grouped anime · Season B — Progress conflict: Local 4 · AniList 8").config[SemanticsProperties.ToggleableState])
        assertTrue(node("Apply selected locally").config.contains(SemanticsProperties.Disabled))
        assertNull(db.referenceDao().getByEntryId(1).first().progress)
        assertEquals(listOf(1), db.getDao().getAll().map { it.id })
        assertEquals(listOf("Viewer", "AnimeWatchlist"), remote.operations)
    }

    @Test
    fun conflictCancelAndLocalApplyDoNotMutateAniList() = withDialog { db, remote ->
        loadPreview()
        click("Grouped anime · Season B — Publish local progress")
        awaitText("Publish to reviewer?")
        assertText("Progress: 8 → 4")
        click("Cancel")
        click("Grouped anime · Season A — Progress incoming: Local unset · AniList 0")
        assertNull(db.referenceDao().getByEntryId(1).first().progress)
        click("Apply selected locally")
        awaitText("Updated 1 season fields locally. Nothing was sent to AniList.")
        val seasons = db.referenceDao().getByEntryId(1)
        assertEquals(listOf(0, 4), seasons.map { it.progress })
        assertEquals(listOf(Status.Watching.id, Status.Completed.id), seasons.map { it.status })
        assertEquals(listOf("Viewer", "AnimeWatchlist"), remote.operations)
    }

    @Test
    fun explicitImportAddsMissingAnimeLocallyWithoutSendingChanges() = withDialog { db, remote ->
        loadPreview()
        assertEquals(listOf("Grouped anime"), db.getDao().getAll().map { it.animeName })
        click("Import 1 new entries")
        awaitText("Added 1 entries. Existing entries were not changed.")
        assertEquals(setOf("Grouped anime", "Remote anime 103"), db.getDao().getAll().map { it.animeName }.toSet())
        assertEquals(listOf("Viewer", "AnimeWatchlist"), remote.operations)
    }

    @Test
    fun confirmedConflictPublishesOnlyThatFieldAndRetainsTheRemainingReview() = withDialog { db, remote ->
        loadPreview()
        click("Grouped anime · Season B — Publish local progress")
        awaitText("Publish to reviewer?")
        assertEquals(listOf("Viewer", "AnimeWatchlist"), remote.operations)
        click("Use local and publish")
        awaitText("Published and verified on AniList.")
        assertEquals(listOf("Viewer", "AnimeWatchlist", "AnimeWatchlistEntry", "PublishAnimeWatchlist", "AnimeWatchlistEntry"), remote.operations)
        assertEquals(buildJsonObject { put("id", 12); put("progress", 4) }, remote.mutations.single())
        assertText("1 incoming · 1 outgoing · 0 conflicts")
        assertEquals(listOf(null, 4), db.referenceDao().getByEntryId(1).map { it.progress })
    }

    @Test
    fun unconfirmedPublishInvalidatesInboxWithoutRetrying() = withDialog { db, remote ->
        remote.confirmWrite = false
        loadPreview()
        click("Grouped anime · Season B — Publish local progress")
        click("Use local and publish")
        awaitText("AniList may have received the change. Load a new preview before retrying.")
        assertHidden("Linked season review")
        assertEquals(1, remote.mutations.size)
        assertEquals(listOf(null, 4), db.referenceDao().getByEntryId(1).map { it.progress })
    }

    private fun withDialog(liveEnabled: Boolean = true, test: suspend DialogScene.(AppDatabase, WatchlistFixture) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("anibeaver-inbox-").toFile()
        val path = directory.resolve("library.db").absolutePath
        startKoin { modules(module { single<RoomDatabase.Builder<AppDatabase>> { Room.databaseBuilder<AppDatabase>(name = path) } }) }
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(name = path))
        try {
            db.saveEntry(AnimeEntryEntity(id = 1, animeName = "Grouped anime"), emptyList(), listOf(
                ReferenceEntity(entryId = 1, note = "", name = "Season A", anilistId = "101", orderIndex = 0, status = Status.Watching.id),
                ReferenceEntity(entryId = 1, note = "", name = "Season B", anilistId = "102", orderIndex = 1, progress = 4, status = Status.Completed.id),
            ))
            val remote = WatchlistFixture()
            DialogScene(AnimeViewModel(), AniListWatchlistClient(remote), liveEnabled).use { it.test(db, remote) }
        } finally {
            db.close()
            stopKoin()
            directory.deleteRecursively()
        }
    }

    private class DialogScene(model: AnimeViewModel, client: AniListWatchlistClient, liveEnabled: Boolean) : AutoCloseable {
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(size = IntSize(400, 520), density = Density(1f, 1.3f), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            })
        private val surface = Surface.makeRasterN32Premul(400, 520)
        private var time = 0L

        init {
            scene.setContent { AniBeaverTheme(darkTheme = true) { AniListLibraryDialog(model, liveEnabled = liveEnabled, client = client) {} } }
            render()
        }

        suspend fun loadPreview() {
            click("Use authorized account")
            enterToken()
            click("Load AniList preview")
            awaitText("Linked season review")
        }

        fun enterToken() {
            val field = nodes(merged = true).single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("mock")))
            render()
        }

        fun assertText(value: String) = assertTrue(nodes().any { it.hasLabel(value) }, "Text not found: $value")
        fun assertHidden(value: String) = assertFalse(nodes().any { it.hasLabel(value) }, "Unexpected text: $value")
        suspend fun awaitText(value: String) {
            withTimeout(5_000) {
                while (nodes().none { it.hasLabel(value) }) {
                    delay(5)
                    render()
                }
            }
        }

        fun node(label: String): SemanticsNode = nodes(merged = true).firstOrNull { it.hasLabel(label) } ?: error("Node not found: $label")
        fun click(label: String) {
            var node = node(label)
            if (node.boundsInRoot.height <= 0f) {
                val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }.config[SemanticsActions.ScrollBy].action!!
                val down = node.positionInRoot.y > 0
                repeat(10) {
                    if (node.boundsInRoot.height <= 0f) {
                        scroll.invoke(0f, if (down) 210f else -210f)
                        repeat(8) { render() }
                        node = node(label)
                    }
                }
            }
            assertTrue(node.boundsInRoot.height > 0f, "Not visible: $label")
            assertFalse(node.config.contains(SemanticsProperties.Disabled), label)
            assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }

        private fun SemanticsNode.hasLabel(value: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value } ||
            value in config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        private fun nodes(merged: Boolean = false) = owners.last().getAllSemanticsNodes(mergingEnabled = merged)
        private fun render() { repeat(5) { time += 16_000_000L; scene.render(surface.canvas.asComposeCanvas(), time) } }
        override fun close() { scene.close(); surface.close() }
    }

    private class WatchlistFixture : AniListWatchlistHttp {
        private var progress = 8
        var confirmWrite = true
        val operations = mutableListOf<String>()
        val mutations = mutableListOf<JsonObject>()
        override suspend fun post(url: String, bearer: String, body: String): AniListWatchlistHttpResponse {
            assertEquals("mock", bearer)
            val request = Json.parseToJsonElement(body).jsonObject
            val operation = request.getValue("operationName").jsonPrimitive.content
            operations += operation
            val viewer = "\"Viewer\":{\"id\":7,\"name\":\"reviewer\"}"
            val seasonB = row(12, 102, progress, "COMPLETED")
            val data = when (operation) {
                "Viewer" -> viewer
                "AnimeWatchlist" -> """"MediaListCollection":{"hasNextChunk":false,"lists":[{"entries":[${row(11, 101, 0, null)},$seasonB,${row(13, 103, 1, "CURRENT")}]}]}"""
                "AnimeWatchlistEntry" -> """$viewer,"Media":{"id":102,"mediaListEntry":$seasonB,${metadata(102)}}"""
                "PublishAnimeWatchlist" -> {
                    val variables = request.getValue("variables").jsonObject
                    mutations += variables
                    if (confirmWrite) progress = variables.getValue("progress").jsonPrimitive.int
                    """"SaveMediaListEntry":{"id":12,"mediaId":102,"userId":7}"""
                }
                else -> error("Unexpected mock operation: $operation")
            }
            return AniListWatchlistHttpResponse(200, """{"data":{$data}}""")
        }

        private fun row(id: Int, mediaId: Int, progress: Int, status: String?) = """{"id":$id,"mediaId":$mediaId,"userId":7,"progress":$progress,"status":${status?.let { "\"$it\"" }},"media":{${metadata(mediaId)}}}"""
        private fun metadata(mediaId: Int) = """"title":{"userPreferred":"Remote anime $mediaId"},"seasonYear":null,"episodes":12"""
    }
}

package org.anibeaver.anibeaver.ui

import androidx.compose.ui.input.key.Key
import androidx.room.Room
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.DesktopApiAuthorizationHandler
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.getRoomDatabase
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LibraryToolbarNavigationTest {
    @Test
    fun wideLibrariesUseSidebarWithoutDuplicateToolbarActions() = withAniList(forManga = false) { api, requests ->
        withApp(width = 850, height = 600, seed = false, api = api) {
            for (media in listOf("anime", "manga")) {
                if (media == "manga") {
                    clickDescription("Manga")
                    finishNavigationTransition()
                }
                assertText("No $media in your library yet.")
                assertNoText("Add $media")
                assertNoText("Add from AniList")
                assertSingleVisibleActionDescription("Create new entry")
                val aniList = assertFullSidebarAction("Add from AniList")
                val manual = assertFullSidebarAction("Create new entry")
                assertEquals(aniList.left, manual.left)
                assertEquals(10f, manual.top - aniList.bottom)
                assertTrue(manual.bottom < assertFullSidebarAction("Info").top)
                focusDescription("Create new entry")
                press(Key.Enter)
                assertText("Add $media manually")
                activate("Cancel")
                assertNoText("Add $media manually")
                assertSingleVisibleActionDescription("Add from AniList")
                focusDescription("Add from AniList")
                press(Key.Enter)
                assertText("Search AniList for $media")
                press(Key.Escape)
                assertNoText("Search AniList for $media")
            }
        }
        assertTrue(requests.isEmpty(), "Opening and dismissing either Add action must not contact AniList")
    }

    @Test
    fun shortWideRailKeepsBothAddActionsReachableInEachLibrary() = withAniList(forManga = false) { api, requests ->
        withApp(width = 850, height = 240, seed = false, api = api) {
            for (media in listOf("anime", "manga")) {
                if (media == "manga") {
                    scrollSidebarTo("Manga", down = false)
                    clickVisibleSidebarAction("Manga")
                    finishNavigationTransition()
                }
                // At 240 dp, font metrics can wrap the toolbar above the empty-state text.
                assertTextAtEndOfScroll("No $media in your library yet.")
                assertNoText("Add $media")
                assertNoText("Add from AniList")

                scrollSidebarTo("Add from AniList", down = true)
                clickVisibleSidebarAction("Add from AniList")
                assertText("Search AniList for $media")
                press(Key.Escape)
                assertNoText("Search AniList for $media")

                focusDescription("Add from AniList")
                press(Key.Enter)
                assertText("Search AniList for $media")
                press(Key.Escape)
                assertNoText("Search AniList for $media")

                focusDescription("Add from AniList")
                press(Key.Tab)
                assertFocusedSidebarAction("Create new entry")
                press(Key.Enter)
                assertText("Add $media manually")
                activate("Cancel")
                assertNoText("Add $media manually")
                clickVisibleSidebarAction("Create new entry")
                assertText("Add $media manually")
                activate("Cancel")
            }

            assertFullSidebarAction("Info")
            assertFullSidebarAction("Settings")
            clickVisibleSidebarAction("Info")
            finishNavigationTransition()
            assertText("Information")
            focusDescription("Info")
            press(Key.Tab)
            assertFocusedSidebarAction("Settings")
            press(Key.Enter)
            finishNavigationTransition()
            assertText("Settings")
            assertText("AniList sync")
        }
        assertTrue(requests.isEmpty(), "Opening and dismissing either Add action must not contact AniList")
    }

    @Test
    fun tabScrollsClippedRailItemsIntoViewInAShortWindow() = assertRailTabTraversal(height = 200)

    @Test
    fun tabScrollsClippedRailItemsIntoViewInAVeryShortWindow() = assertRailTabTraversal(height = 160)

    private fun assertRailTabTraversal(height: Int) = withApp(width = 850, height = height, seed = false) {
        focusDescription("Anime")
        for (action in listOf("Manga", "Add from AniList", "Create new entry", "Info", "Settings")) {
            press(Key.Tab)
            finishNavigationTransition()
            assertFocusedSidebarAction(action)
        }
        press(Key.Enter)
        finishNavigationTransition()
        assertText("Settings")
    }

    @Test
    fun resizingMangaMovesAddActionsWithoutLeavingTheLibrary() = withApp(width = 850, height = 600, seed = false) {
        clickDescription("Manga")
        finishNavigationTransition()
        assertNoText("Add manga")
        assertSingleVisibleActionDescription("Create new entry")

        resize(width = 400, height = 600)
        assertSelected("Manga")
        assertText("No manga in your library yet.")
        assertText("Add manga")
        assertText("Add from AniList")

        resize(width = 850, height = 600)
        assertText("No manga in your library yet.")
        assertNoText("Add manga")
        assertNoText("Add from AniList")
        assertSingleVisibleActionDescription("Create new entry")
    }

    @Test
    fun compactAnimeLibraryAddsAnEntryWithoutAniList() = assertOfflineManualAdd(forManga = false)

    @Test
    fun compactMangaLibraryAddsAnEntryWithoutAniList() = assertOfflineManualAdd(forManga = true)

    @Test
    fun compactAnimeLibraryLooksUpAnimeOnAniList() = assertLibraryLookup(forManga = false)

    @Test
    fun compactMangaLibraryLooksUpMangaOnAniList() = assertLibraryLookup(forManga = true)

    @Test
    fun outgoingAnimeManualAddDoesNotOpenOverManga() = withApp(width = 400, height = 600, seed = false) {
        navigateWithBottomBar("Manga", finishTransition = false)
        assertSelected("Manga")
        clickVisibleAction("Add anime")
        assertNoText("Add anime manually")

        finishNavigationTransition()
        assertText("No manga in your library yet.")
    }

    @Test
    fun outgoingMangaAniListAddDoesNotOpenOverAnime() = withAniList(forManga = true) { api, _ ->
        withApp(width = 400, height = 600, api = api, seed = false) {
            navigateWithBottomBar("Manga")
            val add = "Add from AniList"
            val outgoingAddId = visibleActionId(add)
            navigateWithBottomBar("Anime", finishTransition = false)
            assertSelected("Anime")
            clickVisibleAction(add, outgoingAddId)
            assertNoText("Search AniList for manga")

            finishNavigationTransition()
            assertText("No anime in your library yet.")
        }
    }

    @Test
    fun staleMangaAniListAddIsIgnoredEvenWhenMangaIsCurrentAgain() = withAniList(forManga = true) { api, _ ->
        withApp(width = 400, height = 600, api = api, seed = false) {
            navigateWithBottomBar("Manga")
            val add = "Add from AniList"
            val outgoingAddId = visibleActionId(add)
            navigateWithBottomBar("Anime", finishTransition = false)
            navigateWithBottomBar("Manga", finishTransition = false)
            assertSelected("Manga")
            clickVisibleAction(add, outgoingAddId)
            assertNoText("Search AniList for manga")

            finishNavigationTransition()
            assertNotEquals(outgoingAddId, visibleActionId(add))
        }
    }

    private fun assertOfflineManualAdd(forManga: Boolean) = withAniList(forManga) { api, requests ->
        val directory = Files.createTempDirectory("anibeaver-manual-add-").toFile()
        val path = directory.resolve("library.db").absolutePath
        val media = if (forManga) "manga" else "anime"
        val nameField = if (forManga) "Manga name" else "Anime Name"
        val title = "My offline $media"
        try {
            withApp(width = 400, height = 600, database = { Room.databaseBuilder<AppDatabase>(path) }, api = api, seed = false) {
                if (forManga) navigateWithBottomBar("Manga")
                assertText("No $media in your library yet.")
                activate("Add $media")
                assertText("Add $media manually")
                assertFieldValue(nameField, "")
                focusField(nameField)
                type(title)
                activate("Create entry")
                awaitText(title)
            }
            val reopened = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
            try {
                runBlocking {
                    val entry = reopened.getDao().getAll().single()
                    assertEquals(title, entry.animeName)
                    assertEquals((if (forManga) EntryType.Manga else EntryType.Anime).id, entry.type)
                    assertTrue(reopened.referenceDao().getByEntryId(entry.id).isEmpty())
                }
            } finally {
                reopened.close()
            }
            assertEquals(emptyList(), requests, "Manual add must not contact AniList")
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun assertLibraryLookup(forManga: Boolean) = withAniList(forManga) { api, requests ->
        val media = if (forManga) "manga" else "anime"
        withApp(width = 400, height = 600, api = api, seed = false) {
            if (forManga) navigateWithBottomBar("Manga")
            activate("Add from AniList")
            assertText("Search AniList for $media")
            assertFocusedField("Title")
            press(Key.Escape)
            assertNoText("Search AniList for $media")
            assertTrue(requests.isEmpty(), "Opening and dismissing a blank search must not contact AniList")

            activate("Add from AniList")
            type("Fixture")
            awaitText("Fixture result")
            press(Key.Enter)
            awaitText("Apply selected fields")
            activate("Apply selected fields")
            activate("Yes")
            assertText("Add $media from AniList")
            assertFieldValue(if (forManga) "Manga name" else "Anime Name", "Fixture result")
            activate("Create entry")
            awaitText("Fixture result")
            val added = EntriesController.entries.single { it.entryData.title == "Fixture result" }.entryData
            assertEquals(if (forManga) EntryType.Manga else EntryType.Anime, added.type)
            assertEquals("42", added.references.single().alId)
        }
        assertEquals(listOf("search:${media.uppercase()}", "metadata:${media.uppercase()}"), requests)
    }

    private fun withAniList(forManga: Boolean, test: (ApiHandler, List<String>) -> Unit) {
        val requests = CopyOnWriteArrayList<String>()
        val mediaType = if (forManga) "MANGA" else "ANIME"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val variables = Json.parseToJsonElement(it.requestBody.bufferedReader().readText())
                    .jsonObject.getValue("variables").jsonObject
                val type = variables["type"]?.jsonPrimitive?.content
                val searching = "search" in variables
                requests += "${if (searching) "search" else "metadata"}:$type"
                val response = if (searching) {
                    """{"data":{"Page":{"media":[{"id":42,"title":{"english":"Fixture result","native":null}}]}}}"""
                } else {
                    """{"data":{"Media":{"id":42,"type":"$mediaType","episodes":12,"chapters":24,"title":{"english":"Metadata title"}}}}"""
                }.encodeToByteArray()
                it.responseHeaders.set("Content-Type", "application/json")
                it.sendResponseHeaders(200, response.size.toLong())
                it.responseBody.write(response)
            }
        }
        val api = ApiHandler(DesktopApiAuthorizationHandler(), "http://127.0.0.1:${server.address.port}/")
        server.start()
        try {
            test(api, requests)
        } finally {
            api.client?.close()
            server.stop(0)
        }
    }
}
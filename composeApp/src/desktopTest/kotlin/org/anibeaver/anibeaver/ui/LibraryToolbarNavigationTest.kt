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
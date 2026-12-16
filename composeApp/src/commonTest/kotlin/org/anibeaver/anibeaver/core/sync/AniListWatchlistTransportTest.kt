package org.anibeaver.anibeaver.core.sync

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AniListWatchlistTransportTest {
    @Test
    fun fullPullIncludesCustomOnlyRowsAndDeduplicatesTheSameListEntryAcrossGroupsAndChunks() = runBlocking {
        val current = row(10, 100, 0, "CURRENT")
        val customOnly = row(11, 200, null, "REPEATING")
        val ambiguous = row(12, 200, 3, null)
        val http = MockHttp(
            ok(""""Viewer":{"id":7,"name":"test-viewer"}"""),
            collection(true, listOf(listOf(current), listOf(current, customOnly))),
            collection(false, listOf(listOf(customOnly, ambiguous))),
        )

        val snapshot = AniListWatchlistClient(http).readAnimeList(testBearer)

        assertEquals(AniListWatchlistAccount(7, "test-viewer"), snapshot.account)
        assertEquals(listOf(10, 11, 12), snapshot.entries.map { it.entryId })
        assertEquals(listOf(100, 200, 200), snapshot.entries.map { it.part.key.id })
        assertTrue(snapshot.entries.all { it.part.key.kind == MediaKind.ANIME })
        assertEquals(listOf(0, null, 3), snapshot.entries.map { it.part.progress })
        assertEquals(listOf("CURRENT", "REPEATING", null), snapshot.entries.map { it.part.status })
        assertEquals("Title 100", snapshot.entries.first().title)
        assertEquals(2024, snapshot.entries.first().year)
        assertEquals(12, snapshot.entries.first().total)
        assertEquals(listOf("Viewer", "AnimeWatchlist", "AnimeWatchlist"), http.requests.map { it.operation })
        assertEquals(listOf(variables(), variables("userId" to 7, "chunk" to 1), variables("userId" to 7, "chunk" to 2)), http.requests.map { it.variables })
        assertTrue(http.requests.drop(1).all { "type: ANIME" in it.query && "status:" !in it.query })
    }

    @Test
    fun updatingProgressToZeroOmitsStatusAndReadsBackTheSavedEntry() = runBlocking {
        val http = MockHttp(lookup(row(10, 100, 2, "PAUSED")), saved(), lookup(row(10, 100, 0, "PAUSED")))

        val result = AniListWatchlistClient(http).publish(testBearer, 7, 100, AniListWatchlistState(10, 2, "PAUSED"), progress = 0)

        assertEquals(AniListWatchlistState(10, 0, "PAUSED"), result.state)
        assertEquals(listOf("AnimeWatchlistEntry", "PublishAnimeWatchlist", "AnimeWatchlistEntry"), http.requests.map { it.operation })
        assertEquals(variables("id" to 10, "progress" to 0), http.requests[1].variables)
        assertTrue("SaveMediaListEntry(id: \$id, progress: \$progress)" in http.requests[1].query)
    }

    @Test
    fun explicitAddWithStatusDoesNotSendNullProgress() = runBlocking {
        val http = MockHttp(lookup(null), saved(), lookup(row(10, 100, null, "PLANNING")))

        val result = AniListWatchlistClient(http).publish(testBearer, 7, 100, expected = null, status = "PLANNING")

        assertEquals(AniListWatchlistState(10, null, "PLANNING"), result.state)
        assertEquals(buildJsonObject { put("mediaId", 100); put("status", "PLANNING") }, http.requests[1].variables)
        assertTrue("SaveMediaListEntry(mediaId: \$mediaId, status: \$status)" in http.requests[1].query)
    }

    @Test
    fun preflightDistinguishesNullFromZeroAndRefusesStalePreview() = runBlocking {
        val http = MockHttp(lookup(row(10, 100, 0, "CURRENT")))

        val error = assertFailsWith<AniListWatchlistException> {
            AniListWatchlistClient(http).publish(testBearer, 7, 100, AniListWatchlistState(10, null, "CURRENT"), progress = 1)
        }

        assertEquals(AniListWatchlistFailure.REMOTE_CHANGED, error.reason)
        assertEquals(listOf("AnimeWatchlistEntry"), http.requests.map { it.operation })
    }

    @Test
    fun preflightRefusesAnotherAccount() = runBlocking {
        val http = MockHttp(lookup(null, viewerId = 8))

        val error = assertFailsWith<AniListWatchlistException> {
            AniListWatchlistClient(http).publish(testBearer, 7, 100, expected = null, status = "PLANNING")
        }

        assertEquals(AniListWatchlistFailure.ACCOUNT_CHANGED, error.reason)
        assertEquals(listOf("AnimeWatchlistEntry"), http.requests.map { it.operation })
    }

    @Test
    fun missingLookupFieldIsNotProofThatAnEntryIsAbsent() = runBlocking {
        val http = MockHttp(ok(""""Viewer":{"id":7,"name":"test-viewer"},"Media":{"id":100}"""))

        val error = assertFailsWith<AniListWatchlistException> {
            AniListWatchlistClient(http).publish(testBearer, 7, 100, expected = null, status = "PLANNING")
        }

        assertEquals(AniListWatchlistFailure.INVALID_RESPONSE, error.reason)
        assertEquals(listOf("AnimeWatchlistEntry"), http.requests.map { it.operation })
    }

    @Test
    fun successfulMutationIsUnconfirmedIfReadbackDisagrees() = runBlocking {
        val http = MockHttp(lookup(row(10, 100, 2, "CURRENT")), saved(), lookup(row(10, 100, 2, "CURRENT")))

        val error = assertFailsWith<AniListWatchlistException> {
            AniListWatchlistClient(http).publish(testBearer, 7, 100, AniListWatchlistState(10, 2, "CURRENT"), progress = 0)
        }

        assertEquals(AniListWatchlistFailure.UNCONFIRMED, error.reason)
        assertEquals(1, http.requests.count { it.operation == "PublishAnimeWatchlist" })
    }

    @Test
    fun laterGraphQlErrorDoesNotReturnAPartialCollection() = runBlocking {
        val http = MockHttp(
            ok(""""Viewer":{"id":7,"name":"test-viewer"}"""),
            collection(true, listOf(listOf(row(10, 100, 0, "CURRENT")))),
            AniListWatchlistHttpResponse(200, """{"data":{"MediaListCollection":null},"errors":[{"message":"private payload"}]}"""),
        )

        val error = assertFailsWith<AniListWatchlistException> { AniListWatchlistClient(http).readAnimeList(testBearer) }

        assertEquals(AniListWatchlistFailure.GRAPHQL, error.reason)
        assertFalse("private payload" in error.message.orEmpty())
        assertEquals(3, http.requests.size)
    }

    private class MockHttp(vararg responses: AniListWatchlistHttpResponse) : AniListWatchlistHttp {
        private val pending = ArrayDeque(responses.toList())
        val requests = mutableListOf<Request>()

        override suspend fun post(url: String, bearer: String, body: String): AniListWatchlistHttpResponse {
            assertEquals("https://graphql.anilist.co", url)
            assertEquals(testBearer, bearer)
            val request = Json.parseToJsonElement(body).jsonObject
            requests += Request(
                request.getValue("operationName").jsonPrimitive.content,
                request.getValue("query").jsonPrimitive.content,
                request.getValue("variables").jsonObject,
            )
            return pending.removeFirst()
        }
    }

    private data class Request(val operation: String, val query: String, val variables: JsonObject)

    private companion object {
        const val testBearer = "test-only-bearer"

        fun variables(vararg pairs: Pair<String, Int>) = buildJsonObject {
            pairs.forEach { (key, value) -> put(key, value) }
        }

        fun ok(data: String) = AniListWatchlistHttpResponse(200, """{"data":{$data}}""")

        fun lookup(entry: String?, viewerId: Int = 7) = ok("""
            "Viewer":{"id":$viewerId,"name":"test-viewer"},
            "Media":{"id":100,"title":{"userPreferred":"Title 100"},"seasonYear":2024,"episodes":12,"mediaListEntry":$entry}
        """.trimIndent())

        fun saved() = ok(""""SaveMediaListEntry":{"id":10,"mediaId":100,"userId":7}""")

        fun collection(next: Boolean, groups: List<List<String>>): AniListWatchlistHttpResponse {
            val lists = groups.joinToString(",") { """{"entries":[${it.joinToString(",")}]}""" }
            return ok(""""MediaListCollection":{"hasNextChunk":$next,"lists":[$lists]}""")
        }

        fun row(id: Int, mediaId: Int, progress: Int?, status: String?, userId: Int = 7): String {
            val statusJson = status?.let { "\"$it\"" }
            return """{"id":$id,"mediaId":$mediaId,"userId":$userId,"progress":$progress,"status":$statusJson,
                "media":{"title":{"userPreferred":"Title $mediaId"},"seasonYear":2024,"episodes":12}}"""
        }
    }
}

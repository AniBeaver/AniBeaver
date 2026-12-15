package org.anibeaver.anibeaver.api

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.anibeaver.anibeaver.api.jsonStructures.AutofillMediaQuery
import org.anibeaver.anibeaver.api.jsonStructures.MediaQuery
import org.anibeaver.anibeaver.api.jsonStructures.PageQuery
import org.anibeaver.anibeaver.core.AutofillController
import org.anibeaver.anibeaver.core.ParsedAutofillData
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LegacyAniListLookupTest {
    @Test
    fun singleMediaLookupRejectsTheWrongType() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Wrong type"}}}}""",
    ) { api, _ ->
        var published = false
        assertFails {
            api.makeRequest(mapOf("mediaId" to "42", "type" to "MANGA"), ValueSetter<MediaQuery> { published = true })
        }
        assertFalse(published)
    }

    @Test
    fun mangaReleaseYearComesFromItsStartDate() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","seasonYear":null,"startDate":{"year":2019},"chapters":65}}}""",
    ) { api, requests ->
        val result = autofill(api, listOf("42"), forManga = true)
        assertEquals(2019, result.startYear)
        assertEquals(2019, result.endYear)
        assertEquals(65, result.eps_total)
        assertEquals(JsonPrimitive("MANGA"), requests.single().variables["type"])
        assertTrue("startDate" in requests.single().query)
    }

    @Test
    fun unknownChapterCountDoesNotBecomeAPartialSeriesTotal() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","chapters":65}}}""",
        """{"data":{"Media":{"id":43,"type":"MANGA","chapters":null}}}""",
    ) { api, _ ->
        assertEquals(0, autofill(api, listOf("42", "43"), forManga = true).eps_total)
    }

    @Test
    fun mangaArtCreditsDoNotIncludeAssistants() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA","staff":{"edges":[
            {"role":"Story & Art","node":{"name":{"full":"Author"}}},
            {"role":"Art (Chapter 1)","node":{"name":{"full":"Artist"}}},
            {"role":"Art Assistant","node":{"name":{"full":"Assistant"}}}
        ]}}}}""",
    ) { api, _ ->
        assertEquals(listOf("Author", "Artist"), autofill(api, listOf("42"), forManga = true).author)
    }

    @Test
    fun aSingleMediaTitleIsNeverRewrittenAsASeasonLabel() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"The Four Seasons: Season2"}}}}""",
    ) { api, _ ->
        assertEquals("The Four Seasons: Season2", autofill(api, listOf("42"), forManga = false).name_en)
    }

    @Test
    fun groupedMediaTitlesRemoveCompactNumberedSeasonSuffixes() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","title":{"english":"Example Season1","romaji":"Rei: Season1"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","title":{"english":"Example Season2","romaji":"Rei: Season 2"}}}}""",
    ) { api, _ ->
        val result = autofill(api, listOf("42", "43"), forManga = false)
        assertEquals("Example", result.name_en)
        assertEquals("Rei", result.name_rm)
    }

    @Test
    fun numericAliasesAreFetchedOnceWithoutMovingThePreferredArt() = withLookup(
        """{"data":{"Media":{"id":42,"type":"ANIME","episodes":12,"coverImage":{"medium":"https://example.test/first.jpg"}}}}""",
        """{"data":{"Media":{"id":43,"type":"ANIME","episodes":5,"coverImage":{"medium":"https://example.test/preferred.jpg"}}}}""",
    ) { api, requests ->
        val result = autofill(api, listOf("42", "042", "43"), forManga = false, priorityIndex = 2)
        assertEquals(listOf(JsonPrimitive(42), JsonPrimitive(43)), requests.map { it.variables["id"] })
        assertEquals(17, result.eps_total)
        assertEquals("https://example.test/preferred.jpg", result.cover_link)
    }

    @Test
    fun anAnimePreviewIsRejectedWhenAnyLinkReturnsManga() = withLookup(
        """{"data":{"Media":{"id":12,"type":"ANIME","episodes":12}}}""",
        """{"data":{"Media":{"id":42,"type":"MANGA","chapters":200}}}""",
    ) { api, requests ->
        var published = false
        var error: String? = null
        withAutofill(api) {
            AutofillController.pullParsedAutofill(listOf("12", "42"), { published = true }, this, onError = { error = it }, forManga = false)
        }
        assertFalse(published)
        assertEquals(listOf(JsonPrimitive("ANIME"), JsonPrimitive("ANIME")), requests.map { it.variables["type"] })
        assertTrue(error.orEmpty().contains("42"))
    }
    @Test
    fun pageAndPageSizeAreJsonIntegersButNumericSearchIsStillText() = withLookup(
        """{"data":{"Page":{"media":[]}}}"""
    ) { api, requests ->
        api.makeRequest(
            mapOf("page" to "1", "perPage" to "10", "search" to "86", "type" to "ANIME"),
            ValueSetter<PageQuery> {},
        )
        assertEquals(JsonPrimitive(1), requests.single().variables["page"])
        assertEquals(JsonPrimitive(10), requests.single().variables["perPage"])
        assertEquals(JsonPrimitive("86"), requests.single().variables["search"])
    }

    @Test
    fun autofillQueryConstrainsTheMediaTypeAndSendsAnIntegerId() = withLookup(
        """{"data":{"Media":{"id":42,"type":"MANGA"}}}"""
    ) { api, requests ->
        api.makeRequest(mapOf("id" to "42", "type" to "MANGA"), ValueSetter<AutofillMediaQuery> {})
        assertTrue("Media(id: \$id, type: \$type)" in requests.single().query)
        assertEquals(JsonPrimitive(42), requests.single().variables["id"])
        assertEquals(JsonPrimitive("MANGA"), requests.single().variables["type"])
    }

    @Test
    fun graphQlErrorsDoNotPublishPartialPublicResults() = withLookup(
        """{"data":{"Page":{"media":[]}},"errors":[{"message":"fixture error"}]}"""
    ) { api, _ ->
        var published = false
        assertFails {
            api.makeRequest(mapOf("search" to "Example", "type" to "ANIME"), ValueSetter<PageQuery> { published = true })
        }
        assertFalse(published)
    }
}

internal data class LookupRequest(val query: String, val variables: JsonObject)

internal suspend fun withAutofill(api: ApiHandler, test: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
    startKoin { modules(module { single { api } }) }
    try {
        coroutineScope(test)
    } finally {
        stopKoin()
    }
}

private suspend fun autofill(api: ApiHandler, ids: List<String>, forManga: Boolean, priorityIndex: Int? = null): ParsedAutofillData {
    var result: ParsedAutofillData? = null
    withAutofill(api) {
        AutofillController.pullParsedAutofill(ids, { result = it }, this, priorityIndex, { error(it) }, forManga)
    }
    return checkNotNull(result)
}

internal fun withLookup(
    vararg responses: String,
    test: suspend (ApiHandler, List<LookupRequest>) -> Unit,
) {
    val requests = java.util.concurrent.CopyOnWriteArrayList<LookupRequest>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/graphql") { exchange ->
        exchange.use {
            val json = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
            val index = requests.size
            requests += LookupRequest(json.getValue("query").let { (it as JsonPrimitive).content }, json.getValue("variables").jsonObject)
            val response = responses.getOrNull(index)
            val valid = exchange.requestMethod == "POST" && exchange.requestHeaders.getFirst("Authorization") == null && response != null
            val body = (response ?: "{}").encodeToByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (valid) 200 else 400, body.size.toLong())
            exchange.responseBody.write(body)
        }
    }
    val auth = object : ApiAuthorizationHandler(null) {
        override fun openUrl(url: String) = error("Public lookup tried to authorize")
    }
    auth.authCodeStorage.accessToken = "must-not-be-sent"
    val api = ApiHandler(auth, "http://127.0.0.1:${server.address.port}/graphql")
    server.start()
    try {
        runBlocking { test(api, requests) }
    } finally {
        api.client?.close()
        server.stop(0)
    }
}

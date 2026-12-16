package org.anibeaver.anibeaver.core.sync

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer

internal fun interface AniListWatchlistHttp {
    suspend fun post(url: String, bearer: String, body: String): AniListWatchlistHttpResponse
}

internal data class AniListWatchlistHttpResponse(val status: Int, val body: String)

@Serializable
internal data class AniListWatchlistAccount(val id: Int, val name: String)

internal data class AniListWatchlistEntry(
    val entryId: Int,
    val mediaId: Int,
    val title: String?,
    val year: Int?,
    val total: Int?,
    val progress: Int?,
    val status: String?,
) {
    val part: RemotePart get() = RemotePart(MediaKey(MediaKind.ANIME, mediaId), progress, status)
    val state: AniListWatchlistState get() = AniListWatchlistState(entryId, progress, status)
}

internal data class AniListWatchlistSnapshot(val account: AniListWatchlistAccount, val entries: List<AniListWatchlistEntry>)
internal data class AniListWatchlistState(val entryId: Int, val progress: Int?, val status: String?)

internal enum class AniListWatchlistFailure {
    NETWORK, HTTP, GRAPHQL, INVALID_RESPONSE, ACCOUNT_CHANGED, REMOTE_CHANGED, UNCONFIRMED,
}

internal class AniListWatchlistException(
    val reason: AniListWatchlistFailure,
    val httpStatus: Int? = null,
) : Exception("AniList watchlist: ${reason.name}" + (httpStatus?.let { " (HTTP $it)" } ?: ""))

/** Opt-in transport; does not own the caller's HTTP client, credentials, or local library. */
internal class AniListWatchlistClient(private val http: AniListWatchlistHttp) {
    /** Use a dedicated client without HTTP logging or automatic mutation retries. */
    constructor(client: HttpClient) : this(AniListWatchlistHttp { url, bearer, body ->
        val response = client.post(url) {
            expectSuccess = false
            bearerAuth(bearer)
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            setBody(body)
        }
        AniListWatchlistHttpResponse(response.status.value, response.bodyAsText())
    })

    suspend fun readAnimeList(bearer: String): AniListWatchlistSnapshot {
        val account = request<ViewerData>(bearer, "Viewer", "query Viewer { Viewer { id name } }").account()
        val entries = linkedMapOf<Int, AniListWatchlistEntry>()
        var chunk = 1
        while (true) {
            val collection = request<CollectionData>(bearer, "AnimeWatchlist", collectionQuery, buildJsonObject {
                put("userId", account.id)
                put("chunk", chunk)
            }).MediaListCollection ?: invalidResponse()
            for (group in collection.lists.orEmpty()) {
                for (row in group.entries.orEmpty()) {
                    val entry = row.toEntry(account.id)
                    val previous = entries.put(entry.entryId, entry)
                    if (previous != null && previous != entry) fail(AniListWatchlistFailure.REMOTE_CHANGED)
                }
            }
            if (!collection.hasNextChunk) return AniListWatchlistSnapshot(account, entries.values.toList())
            // AniList caps the collection at 11,000 unique entries; don't loop indefinitely on a broken response.
            if (chunk >= 22) invalidResponse()
            chunk++
        }
    }

    /**
     * Send one explicitly approved change. [expected] is the previously pulled row state, or null for
     * an explicit add. Null progress/status leaves that field out of the mutation; zero is written.
     * Preflight checks are not atomic with AniList's mutation. On UNCONFIRMED, pull before retrying.
     */
    suspend fun publish(
        bearer: String,
        expectedViewerId: Int,
        mediaId: Int,
        expected: AniListWatchlistState?,
        progress: Int? = null,
        status: String? = null,
    ): AniListWatchlistEntry {
        require(expectedViewerId > 0 && mediaId > 0 && (expected == null || expected.entryId > 0))
        require(progress != null || status != null) { "Choose a status or progress to publish" }
        require(progress == null || progress >= 0) { "Progress must not be negative" }
        require(status == null || status in nativeStatuses) { "Invalid AniList status" }
        require(expected != null || status != null) { "A new list entry requires a status" }

        val current = readEntry(bearer, expectedViewerId, mediaId)
        if (current?.state != expected) fail(AniListWatchlistFailure.REMOTE_CHANGED)
        val idArgument = if (current == null) "mediaId" else "id"
        val types = buildMap {
            put(idArgument, "Int!")
            if (progress != null) put("progress", "Int!")
            if (status != null) put("status", "MediaListStatus!")
        }
        val variables = buildJsonObject {
            put(idArgument, current?.entryId ?: mediaId)
            progress?.let { put("progress", it) }
            status?.let { put("status", it) }
        }
        val definitions = types.entries.joinToString { (name, type) -> "$$name: $type" }
        val arguments = types.keys.joinToString { name -> "$name: $$name" }
        val mutation = "mutation PublishAnimeWatchlist($definitions) { SaveMediaListEntry($arguments) { id userId mediaId } }"

        try {
            val saved = request<SaveData>(bearer, "PublishAnimeWatchlist", mutation, variables).SaveMediaListEntry
            if (saved == null || saved.id <= 0 || saved.userId != expectedViewerId || saved.mediaId != mediaId ||
                (current != null && saved.id != current.entryId)
            ) invalidResponse()
            val verified = readEntry(bearer, expectedViewerId, mediaId)
            if (verified == null || verified.entryId != saved.id ||
                (progress != null && verified.progress != progress) || (status != null && verified.status != status)
            ) fail(AniListWatchlistFailure.UNCONFIRMED)
            return verified
        } catch (e: AniListWatchlistException) {
            throw AniListWatchlistException(AniListWatchlistFailure.UNCONFIRMED, e.httpStatus)
        }
    }

    private suspend fun readEntry(bearer: String, expectedViewerId: Int, mediaId: Int): AniListWatchlistEntry? {
        val result = request<EntryData>(bearer, "AnimeWatchlistEntry", entryQuery, buildJsonObject {
            put("mediaId", mediaId)
        })
        if (result.account().id != expectedViewerId) fail(AniListWatchlistFailure.ACCOUNT_CHANGED)
        val media = result.Media ?: invalidResponse()
        if (media.id != mediaId) invalidResponse()
        return media.mediaListEntry?.let { row ->
            if (row.mediaId != mediaId) invalidResponse()
            row.toEntry(expectedViewerId, MediaFields(media.title, media.seasonYear, media.episodes))
        }
    }

    private suspend inline fun <reified T> request(
        bearer: String,
        operation: String,
        query: String,
        variables: JsonObject = buildJsonObject {},
    ): T {
        require(bearer.isNotBlank() && bearer.none { it.isWhitespace() || it.isISOControl() }) { "A bearer token is required" }
        val body = buildJsonObject {
            put("operationName", operation)
            put("query", query)
            put("variables", variables)
        }.toString()
        val response = try {
            http.post(endpoint, bearer, body)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fail(AniListWatchlistFailure.NETWORK)
        }
        if (response.status !in 200..299) throw AniListWatchlistException(AniListWatchlistFailure.HTTP, response.status)
        try {
            val envelope = json.decodeFromString<Envelope>(response.body)
            if (envelope.errors.orEmpty().isNotEmpty()) fail(AniListWatchlistFailure.GRAPHQL)
            return json.decodeFromJsonElement(serializer<T>(), envelope.data ?: invalidResponse())
        } catch (_: SerializationException) {
            invalidResponse()
        }
    }

    private fun EntryRow.toEntry(ownerId: Int, metadata: MediaFields? = media): AniListWatchlistEntry {
        if (id <= 0 || mediaId <= 0 || userId != ownerId || (progress != null && progress < 0)) invalidResponse()
        return AniListWatchlistEntry(id, mediaId, metadata?.title?.userPreferred, metadata?.seasonYear, metadata?.episodes, progress, status)
    }

    private fun ViewerData.account() = validatedAccount(Viewer)
    private fun EntryData.account() = validatedAccount(Viewer)
    private fun validatedAccount(account: AniListWatchlistAccount?) =
        account?.takeIf { it.id > 0 && it.name.isNotBlank() } ?: invalidResponse()

    private fun invalidResponse(): Nothing = fail(AniListWatchlistFailure.INVALID_RESPONSE)
    private fun fail(reason: AniListWatchlistFailure): Nothing = throw AniListWatchlistException(reason)


    @Serializable private data class Envelope(val data: JsonObject? = null, val errors: List<JsonObject>? = null)
    @Serializable private data class ViewerData(val Viewer: AniListWatchlistAccount?)
    @Serializable private data class CollectionData(val MediaListCollection: Collection?)
    @Serializable private data class Collection(val hasNextChunk: Boolean, val lists: List<Group>?)
    @Serializable private data class Group(val entries: List<EntryRow>?)
    @Serializable private data class EntryData(val Viewer: AniListWatchlistAccount?, val Media: MediaLookup?)
    @Serializable private data class SaveData(val SaveMediaListEntry: SavedRow?)
    @Serializable private data class SavedRow(val id: Int, val mediaId: Int, val userId: Int)
    @Serializable private data class EntryRow(
        val id: Int, val mediaId: Int, val userId: Int, val progress: Int?, val status: String?, val media: MediaFields? = null,
    )
    @Serializable private data class MediaFields(
        val title: Title?, val seasonYear: Int?, val episodes: Int?,
    )
    // The lookup field must be explicitly present and null before we can offer a create.
    @Serializable private data class MediaLookup(
        val id: Int, val mediaListEntry: EntryRow?, val title: Title?, val seasonYear: Int?, val episodes: Int?,
    )
    @Serializable private data class Title(val userPreferred: String?)

    private companion object {
        const val endpoint = "https://graphql.anilist.co"
        val json = Json { ignoreUnknownKeys = true }
        val nativeStatuses = setOf("CURRENT", "PLANNING", "COMPLETED", "DROPPED", "PAUSED", "REPEATING")
        const val mediaFields = "title { userPreferred } seasonYear episodes"
        const val entryFields = "id mediaId userId progress status"
        val collectionQuery = """
            query AnimeWatchlist(${'$'}userId: Int!, ${'$'}chunk: Int!) {
                MediaListCollection(userId: ${'$'}userId, type: ANIME, chunk: ${'$'}chunk, perChunk: 500, sort: MEDIA_ID) {
                    hasNextChunk
                    lists { entries { $entryFields media { $mediaFields } } }
                }
            }
        """.trimIndent()
        val entryQuery = """
            query AnimeWatchlistEntry(${'$'}mediaId: Int!) {
                Viewer { id name }
                Media(id: ${'$'}mediaId, type: ANIME) {
                    id $mediaFields
                    mediaListEntry { $entryFields }
                }
            }
        """.trimIndent()
    }
}

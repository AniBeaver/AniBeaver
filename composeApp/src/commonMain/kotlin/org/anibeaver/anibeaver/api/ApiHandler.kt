package org.anibeaver.anibeaver.api

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import org.anibeaver.anibeaver.api.jsonStructures.*
import kotlin.reflect.KClass

class ApiHandler internal constructor(
    val apiAuthorizationHandler: ApiAuthorizationHandler,
    private val endpointUrl: String,
) {
    constructor(apiAuthorizationHandler: ApiAuthorizationHandler) : this(apiAuthorizationHandler, "https://graphql.anilist.co")

    val client: HttpClient? = HttpClient(CIO) {
        engine {
            // this: CIOEngineConfig
            maxConnectionsCount = 1000
            endpoint {
                // this: EndpointConfig
                maxConnectionsPerRoute = 100
                pipelineMaxSize = 20
                keepAliveTime = 5000
                connectTimeout = 5000
                connectAttempts = 5
            }
        }
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                prettyPrint = true
            })
        }
    }

    fun isAuthorized(): Boolean {
        // TODO: Also fetch the access token from storage
        return apiAuthorizationHandler.authCodeStorage.accessToken != null
    }

    fun logout() {
        apiAuthorizationHandler.authCodeStorage.accessToken = null
    }

    suspend inline fun <reified T> makeAuthorizedRequest(variables: Map<String, String>, valueSetter: ValueSetter<T>) {
        val requestType: RequestType? = getRequestTypeByClass(T::class)
        check(requestType != null) { "No valid requestType was found. Try giving request type manually" }
        makeAuthorizedRequest(variables = variables, valueSetter = valueSetter, requestType = requestType)
    }

    suspend inline fun <reified T> makeAuthorizedRequest(
        variables: Map<String, String>,
        valueSetter: ValueSetter<T>,
        requestType: RequestType
    ) {
        try {
            if (apiAuthorizationHandler.authCodeStorage.accessToken == null) {
                apiAuthorizationHandler.getValidAccessToken()
            }
            check(apiAuthorizationHandler.authCodeStorage.accessToken != null) { "Access token was null" }

            var response: HttpResponse = makeManualRequest(
                query = requestType.query,
                variables = variables,
                accessToken = apiAuthorizationHandler.authCodeStorage.accessToken
            )
            if (isExpiredTokenResponse(response)) {
                println("Access token no longer valid. Retrying ...")
                apiAuthorizationHandler.getValidAccessToken()
                response = makeManualRequest(
                    query = requestType.query,
                    variables = variables,
                    accessToken = apiAuthorizationHandler.authCodeStorage.accessToken
                )
            }

            check(isValidResponse(response)) { "Invalid Http Response: " + response.status.toString() }
            val jsonBody: T = response.body()
            valueSetter.callValueSet(jsonBody)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            println("Api request failed with following error:")
            println(e.toString())
        }
    }

    suspend inline fun <reified T> makeRequest(variables: Map<String, String>, valueSetter: ValueSetter<T>) {
        val requestType: RequestType? = getRequestTypeByClass(T::class)
        check(requestType != null) { "No valid requestType was found. Try giving request type manually" }
        makeRequest(variables = variables, valueSetter = valueSetter, requestType = requestType)
    }

    suspend inline fun <reified T> makeRequest(
        variables: Map<String, String>,
        valueSetter: ValueSetter<T>,
        requestType: RequestType
    ) {
        valueSetter.callValueSet(publicLookupJson.decodeFromJsonElement<T>(publicLookupBody(requestType, variables)))
    }

    @PublishedApi
    internal suspend fun publicLookupBody(requestType: RequestType, variables: Map<String, String>): JsonObject {
        val intVariables = when (requestType) {
            RequestType.PAGE -> setOf("page", "perPage")
            RequestType.MEDIA -> setOf("mediaId")
            RequestType.AUTOFILL_MEDIA -> setOf("id")
            else -> emptySet()
        }
        val response = postGraphQL(requestType.query, JsonObject(variables.mapValues { (key, value) ->
            if (key in intVariables) JsonPrimitive(value.toInt()) else JsonPrimitive(value)
        }), endpointUrl, accessToken = null)
        check(isValidResponse(response)) { "AniList lookup failed (HTTP ${response.status.value})." }
        val body = response.bodyAsText()
        val payload = publicLookupJson.parseToJsonElement(body) as? JsonObject
            ?: error("Invalid AniList lookup response.")
        val errors = payload["errors"]
        check(errors == null || (errors is JsonArray && errors.isEmpty())) { "AniList returned lookup errors." }
        val mediaIdKey = when (requestType) {
            RequestType.MEDIA -> "mediaId"
            RequestType.AUTOFILL_MEDIA -> "id"
            else -> null
        }
        if (mediaIdKey != null) {
            val media = (payload["data"] as? JsonObject)?.get("Media") as? JsonObject
            check(media != null && media["type"] == JsonPrimitive(variables.getValue("type")) &&
                media["id"] == JsonPrimitive(variables.getValue(mediaIdKey).toInt())) {
                "AniList returned a different media item."
            }
        }
        return payload
    }

    suspend fun makeManualRequest(
        query: String = "",
        variables: Map<String, String>,
        url: String = endpointUrl,
        accessToken: String? = null
    ): HttpResponse {
        require(query != null) { "Null was passed as query" }
        require(!query.isEmpty()) { "An empty String has been passed as query" }
        require(isValidQuery(query)) { "An invalid query has been passed" }
        require(variables.size != 0) { "No variables were passed" }
        return postGraphQL(query, JsonObject(variables.mapValues { JsonPrimitive(it.value) }), url, accessToken)
    }

    private suspend fun postGraphQL(
        query: String,
        variables: JsonObject,
        url: String,
        accessToken: String?,
    ): HttpResponse = checkNotNull(client).post(url) {
        contentType(ContentType.Application.Json)
        if (accessToken != null) {
            header("Authorization", "Bearer " + accessToken)
        }
        setBody(
            GraphQLRequest(
                query = query.trimIndent(),
                variables = variables
            )
        )
    }

    private fun isValidQuery(query: String): Boolean {
        return true
    }

    fun isValidResponse(response: HttpResponse): Boolean {
        return (response.status.value == 200)
    }

    fun isExpiredTokenResponse(response: HttpResponse): Boolean {
        return (response.status.value == 404)
    }

    suspend fun getRequestTypeByClass(expectedClass: KClass<*>): RequestType? {
        for (requestType in RequestType.entries) {
            if (requestType.associateClass == expectedClass) {
                return requestType
            }
        }
        return null
    }
}

@PublishedApi
internal val publicLookupJson = Json { ignoreUnknownKeys = true }

@Serializable
data class GraphQLRequest(
    val query: String,
    val variables: JsonObject
)

class ValueSetter<T>(val callValueSet: (T) -> Unit)

enum class RequestType(val query: String, val associateClass: KClass<*>) {
    MEDIA_LIST_COLLECTION(
        query = """
            query (${'$'}userName: String, ${'$'}type: MediaType, ${'$'}status: MediaListStatus, ${'$'}userId: Int, ${'$'}chunk: Int, ${'$'}perChunk: Int) {
                MediaListCollection(userName: ${'$'}userName, type: ${'$'}type) {
                    lists {
                        entries {
                            media {
                                id
                                title {
                                    english
                                }
                                coverImage {
                                    medium
                                }
                            }
                        }
                    }
                }
            }""",
        associateClass = MediaListQuery::class
    ),
    MEDIA(
        query = """
            query Media(${'$'}mediaId: Int!, ${'$'}type: MediaType!) {
                Media(id: ${'$'}mediaId, type: ${'$'}type) {
                    id
                    type
                    title {
                        english
                    }
                    coverImage {
                        medium
                    }
                }
            }""",
        associateClass = MediaQuery::class
    ),
    AUTOFILL_MEDIA(
        query = """
            query (${'$'}id: Int!, ${'$'}type: MediaType!) {
            Media(id: ${'$'}id, type: ${'$'}type) {
                id
                format
                meanScore
                bannerImage
                nextAiringEpisode { airingAt }
                airingSchedule(notYetAired: true, perPage: 4) {
                    nodes {
                        airingAt
                    }
                }
                seasonYear
                startDate { year }
                duration
                episodes
                chapters
                volumes
                status
                studios {
                    nodes {
                        name
                        isAnimationStudio
                    }
                }
                staff {
                    edges {
                        role
                        node {
                            name {
                                full
                            }
                        }
                    }
                }
                genres
                tags {
                    name
                    rank
                    isGeneralSpoiler
                    isMediaSpoiler
                    isAdult
                }
                coverImage {
                    medium,
                    color
                }
                type
                title {
                    romaji
                    english
                    native
                }
            }
        }
        """,
        associateClass = AutofillMediaQuery::class
    ),
    SAVE_MEDIA_LIST_ENTRY(
        query = """
            mutation Mutation(${'$'}saveMediaListEntryId: Int, ${'$'}status: MediaListStatus, ${'$'}score: Float, ${'$'}scoreRaw: Int, ${'$'}progress: Int, ${'$'}progressVolumes: Int, ${'$'}private: Boolean, ${'$'}notes: String, ${'$'}mediaId: Int) {
                SaveMediaListEntry(id: ${'$'}saveMediaListEntryId, status: ${'$'}status, score: ${'$'}score, scoreRaw: ${'$'}scoreRaw, progress: ${'$'}progress, progressVolumes: ${'$'}progressVolumes, private: ${'$'}private, notes: ${'$'}notes, mediaId: ${'$'}mediaId) {
                    id
                    notes
                }
            }""",
        associateClass = SaveMediaListQuery::class
    ),
    GET_AUTHED_USER_PROFILE(
        query = """
            query Viewer {
                Viewer {
                    id
                    name
                    avatar {
                        large
                        medium
                    }
                    bannerImage
                    statistics {
                        anime {
                            count
                            minutesWatched
                            episodesWatched
                        }
                        manga {
                            count
                            chaptersRead
                            volumesRead
                        }
                    }
                }
            }""",
        associateClass = UserProfileQuery::class
    ),
    PAGE(
        query = """
            query Query(${'$'}page: Int, ${'$'}perPage: Int, ${'$'}search: String, ${'$'}type: MediaType) {
                Page(page: ${'$'}page, perPage: ${'$'}perPage) {
                    media(search: ${'$'}search, type: ${'$'}type) {
                        title {
                            english
                            native
                        }
                        id
                        episodes
                    }
                }
            }""",
        associateClass = PageQuery::class
    )
}
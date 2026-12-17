package org.anibeaver.anibeaver.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.RequestType
import org.anibeaver.anibeaver.api.ValueSetter
import org.anibeaver.anibeaver.api.jsonStructures.AutofillData
import org.anibeaver.anibeaver.api.jsonStructures.AutofillMediaQuery
import org.anibeaver.anibeaver.api.jsonStructures.AutofillTitle
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.koin.core.context.GlobalContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class ParsedAutofillData(
    val name_jp: String,
    val name_rm: String,
    val name_en: String,
    val startYear: Int,
    val endYear: Int,
    val cover_link: String,
    var banner_link: String,
    val studios: List<String>,
    val author: List<String>,
    val genres: List<String>,
    val tags: List<String>,
    val airingScheduleWeekday: ReleaseSchedule,
    val eps_total: Int,
    val avg_score: Float,
    val runtime: Int,
    val linkedMedia: Map<Int, LinkedCatalogMedia> = emptyMap(),
)

data class LinkedCatalogMedia(
    val title: String?,
    val format: String?,
    val total: Int?,
    val runtimeMinutes: Long?,
    val volumes: Int?,
    val communityScore: Int?,
)

val emptyParsedAutofillData =
    ParsedAutofillData(
        name_jp = "",
        name_rm = "",
        name_en = "",
        startYear = 0,
        endYear = 0,
        cover_link = "",
        banner_link = "",
        studios = emptyList(),
        author = emptyList(),
        genres = emptyList(),
        tags = emptyList(),
        airingScheduleWeekday = ReleaseSchedule.Irregular,
        eps_total = 0, // chapters for manga
        avg_score = 0f,
        runtime = 0,
    )

object AutofillController {
    fun idIsValid(mediaId: String): Boolean {
        return mediaId.all { it in '0'..'9' } && (mediaId.toIntOrNull() ?: 0) > 0
    }

    fun pullParsedAutofill(
        mediaIds: List<String>,
        onResult: (ParsedAutofillData) -> Unit,
        scope: CoroutineScope,
        priorityIndex: Int? = null,
        onError: ((String) -> Unit)? = null,
        forManga: Boolean,
    ) {
        val linkedIds = mediaIds.filter(::idIsValid).distinct()
        val preferredId = priorityIndex?.let(linkedIds::getOrNull)?.toInt()
        val validIds = linkedIds.distinctBy { it.toInt() }

        fun inferCoverLink(autofillDataList: List<AutofillData>): String =
            autofillDataList.find { it.id == preferredId }?.coverImage?.medium?.takeIf { it.isNotBlank() }
                ?: autofillDataList.firstNotNullOfOrNull { it.coverImage?.medium?.takeIf(String::isNotBlank) } ?: ""

        fun inferBannerLink(autofillDataList: List<AutofillData>): String =
            autofillDataList.find { it.id == preferredId }?.bannerImage?.takeIf { it.isNotBlank() }
                ?: autofillDataList.firstNotNullOfOrNull { it.bannerImage?.takeIf(String::isNotBlank) } ?: ""

        fun inferAvgScore(autofillDataList: List<AutofillData>): Float {
            val scores = autofillDataList.mapNotNull { it.meanScore?.takeIf { score -> score > 0 } }
            return if (scores.isNotEmpty()) scores.average().toFloat() else 0f
        }

        fun inferStudios(autofillDataList: List<AutofillData>, forManga: Boolean): List<String> {
            if (forManga) {
                return emptyList()
            } else {
                return autofillDataList.flatMap { data ->
                    data.studios?.nodes?.filter { it.isAnimationStudio == true }?.mapNotNull { it.name } ?: emptyList()
                }.distinct()
            }
        }

        fun inferAuthor(autofillDataList: List<AutofillData>, forManga: Boolean): List<String> {
            if (!forManga) {
                return emptyList()
            } else {
                val result = autofillDataList
                    .flatMap { data ->
                        data.staff?.edges
                            ?.filter { edge -> edge.role?.substringBefore('(')?.trim()?.lowercase() in mangaCreatorRoles }
                            ?.mapNotNull { edge -> edge.node?.name?.full }
                            ?: emptyList()
                    }
                    .distinct()
                return result

            }
        }

        fun catalogDetails(media: AutofillData): LinkedCatalogMedia {
            val total = (if (forManga) media.chapters else media.episodes)?.takeIf { it > 0 }
            val duration = media.duration?.takeIf { it > 0 }
            return LinkedCatalogMedia(
                title = media.title?.let { title ->
                    listOf(title.english, title.romaji, title.native)
                        .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
                },
                format = media.format?.takeIf(String::isNotBlank),
                total = total,
                runtimeMinutes = if (!forManga && total != null && duration != null) total.toLong() * duration else null,
                volumes = if (forManga) media.volumes?.takeIf { it > 0 } else null,
                communityScore = media.meanScore?.takeIf { it in 1..100 },
            )
        }

        fun inferRuntime(autofillDataList: List<AutofillData>, forManga: Boolean): Int {
            var total = 0L
            for (data in autofillDataList) {
                val part = if (forManga) {
                    data.volumes?.takeIf { it > 0 }?.toLong() ?: return 0
                } else {
                    val episodes = data.episodes?.takeIf { it > 0 } ?: return 0
                    val duration = data.duration?.takeIf { it > 0 } ?: return 0
                    episodes.toLong() * duration
                }
                if (part > Int.MAX_VALUE - total) return 0
                total += part
            }
            return total.toInt()
        }

        fun parseAutofillDataList(autofillDataList: List<AutofillData>): ParsedAutofillData {
            if (autofillDataList.isEmpty()) return emptyParsedAutofillData
            val releaseYears = autofillDataList.mapNotNull {
                it.startDate?.year?.takeIf { year -> year > 0 } ?: it.seasonYear?.takeIf { year -> year > 0 }
            }
            val genres = autofillDataList.flatMap { it.genres.orEmpty() }.map(String::trim)
                .filter { it.isNotEmpty() && !it.equals(adultGenre, ignoreCase = true) }
                .distinctBy(String::lowercase).take(10)

            val mediaById = autofillDataList.associate { it.id to catalogDetails(it) }
            val totals = mediaById.values.mapNotNull { it.total }
            val completeTotal = totals.sumOf(Int::toLong).takeIf { totals.size == mediaById.size && it <= Int.MAX_VALUE }
            return ParsedAutofillData(
                name_jp = inferNames(autofillDataList) { it.native },
                name_rm = inferNames(autofillDataList) { it.romaji },
                name_en = inferNames(autofillDataList) { it.english },
                startYear = releaseYears.minOrNull() ?: 0,
                endYear = releaseYears.maxOrNull() ?: 0,
                cover_link = inferCoverLink(autofillDataList),
                banner_link = inferBannerLink(autofillDataList),
                studios = inferStudios(autofillDataList, forManga),
                author = inferAuthor(autofillDataList, forManga),
                genres = genres,
                tags = inferTagSuggestions(autofillDataList, genres),
                airingScheduleWeekday = if (forManga) ReleaseSchedule.Irregular else inferAiringWeekday(autofillDataList),
                eps_total = completeTotal?.toInt() ?: 0,
                avg_score = inferAvgScore(autofillDataList),
                runtime = inferRuntime(autofillDataList, forManga),
                linkedMedia = mediaById,
            )
        }

        if (validIds.isEmpty()) {
            onResult(emptyParsedAutofillData)
            return
        }
        scope.launch {
            val apiHandler: ApiHandler = GlobalContext.get().get()
            val results = mutableListOf<AutofillData>()
            val mediaType = if (forManga) "MANGA" else "ANIME"
            for (mediaId in validIds) {
                try {
                    apiHandler.makeRequest(
                        variables = mapOf("id" to mediaId, "type" to mediaType),
                        valueSetter = ValueSetter { mediaQuery: AutofillMediaQuery ->
                            results.add(mediaQuery.data.media)
                        },
                        requestType = RequestType.AUTOFILL_MEDIA
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ensureActive()
                    onError?.invoke("Couldn’t load ${mediaType.lowercase()} metadata for AniList ID $mediaId.")
                    return@launch
                }
            }
            ensureActive()
            onResult(parseAutofillDataList(results))
        }
    }

    private fun inferTagSuggestions(media: List<AutofillData>, genres: List<String>): List<String> {
        val tags = media.flatMap { it.tags.orEmpty() }
        val excludedNames = genres.map(String::lowercase).toMutableSet()
        excludedNames += adultGenre.lowercase()
        // Suppress a label if any linked release flags it, even if another release doesn't.
        tags.filter { it.isAdult == true || it.isGeneralSpoiler == true || it.isMediaSpoiler == true }
            .mapNotNullTo(excludedNames) { it.name?.trim()?.lowercase() }
        return tags.asSequence()
            .filter { (it.rank ?: 0) in 70..100 }
            .sortedByDescending { it.rank }
            .mapNotNull { it.name?.trim() }
            .filter { it.isNotEmpty() && it.lowercase() !in excludedNames }
            .distinctBy(String::lowercase)
            .take(10)
            .toList()
    }

    @OptIn(ExperimentalTime::class)
    private fun inferAiringWeekday(media: List<AutofillData>): ReleaseSchedule {
        val now = Clock.System.now().epochSeconds
        val upcomingByTitle = media.filter { it.status == "RELEASING" }.map { title ->
            (listOfNotNull(title.nextAiringEpisode) + title.airingSchedule?.nodes.orEmpty())
                .mapNotNull { it.airingAt?.takeIf { timestamp -> timestamp > now } }
                .toSet()
        }
        val secondsPerDay = 86_400L
        val secondsPerWeek = 7 * secondsPerDay
        // Require a weekly pair from the same title; a later skipped week is not a conflict.
        val hasWeeklyPair = upcomingByTitle.any { times ->
            times.any { later -> later - secondsPerWeek in times }
        }
        if (!hasWeeklyPair) return ReleaseSchedule.Irregular

        val candidateDays = upcomingByTitle.flatten()
            // Keep UTC (day zero of Unix time was a Thursday).
            .map { ReleaseSchedule.entries[((it / secondsPerDay + ReleaseSchedule.Thursday.ordinal) % 7).toInt()] }
            .toSet()
        return candidateDays.singleOrNull() ?: ReleaseSchedule.Irregular
    }

    private fun inferNames(media: List<AutofillData>, select: (AutofillTitle) -> String?): String {
        val names = media.mapNotNull { it.title?.let(select)?.trim()?.takeIf(String::isNotEmpty) }
        val fallback = names.firstOrNull().orEmpty()
        if (names.size < 2) return fallback

        // Only remove numbered release labels, from the end inwards. Keep the longest shared stem.
        val stems = names.map { name ->
            generateSequence(name) { it.withoutReleaseTitleSuffix() }.toList()
        }
        val stemKeys = stems.map { variants -> variants.map(String::lowercase).toSet() }
        return stems.first().firstOrNull { stem -> stemKeys.all { stem.lowercase() in it } }
            ?: names.firstOrNull { base ->
                // An arbitrary subtitle is safe to drop only when a linked title supplies the base.
                names.indices.all { i ->
                    base.lowercase() in stemKeys[i] ||
                        (names[i].startsWith(base, ignoreCase = true) &&
                            subtitleBoundary.containsMatchIn(names[i].substring(base.length)))
                }
            }
            ?: fallback
    }

    private fun String.withoutReleaseTitleSuffix(): String? {
        // Scan from the end without backtracking or parsing the number into an integer.
        val end = skipTitleWhitespaceBefore(length)
        val digitsStart = skipReleaseDigitsBefore(end)
        val suffixStart = if (digitsStart < end) {
            // Season2 / Part 2
            releaseLabelStartBefore(skipTitleWhitespaceBefore(digitsStart)) ?: return null
        } else {
            // 2nd Season / 1st Part
            val labelStart = releaseLabelStartBefore(end) ?: return null
            val ordinalEnd = skipTitleWhitespaceBefore(labelStart)
            if (ordinalEnd == labelStart || ordinalEnd < 2) return null
            val digitsEnd = ordinalEnd - 2
            if (!regionMatches(digitsEnd, "st", 0, 2, ignoreCase = true) &&
                !regionMatches(digitsEnd, "nd", 0, 2, ignoreCase = true) &&
                !regionMatches(digitsEnd, "rd", 0, 2, ignoreCase = true) &&
                !regionMatches(digitsEnd, "th", 0, 2, ignoreCase = true)
            ) return null
            skipReleaseDigitsBefore(digitsEnd).takeIf { it < digitsEnd } ?: return null
        }

        // Consume the entire divider, including whitespace between punctuation code points.
        var stemEnd = suffixStart
        while (stemEnd > 0) {
            val codePoint = Character.codePointBefore(this, stemEnd)
            if (!this[stemEnd - 1].isTitleWhitespace() &&
                codePoint != ':'.code && codePoint != '：'.code && codePoint != '−'.code &&
                Character.getType(codePoint) != Character.DASH_PUNCTUATION.toInt()
            ) break
            stemEnd -= Character.charCount(codePoint)
        }
        // A suffix needs a real separator and a nonempty title before it.
        return if (stemEnd in 1 until suffixStart) substring(0, stemEnd) else null
    }

    private fun String.releaseLabelStartBefore(end: Int): Int? = when {
        regionMatches(end - 6, "season", 0, 6, ignoreCase = true) -> end - 6
        regionMatches(end - 4, "part", 0, 4, ignoreCase = true) -> end - 4
        else -> null
    }

    private fun String.skipTitleWhitespaceBefore(end: Int): Int {
        var start = end
        while (start > 0 && this[start - 1].isTitleWhitespace()) start--
        return start
    }

    private fun Char.isTitleWhitespace(): Boolean =
        Character.isSpaceChar(this) || this in '\t'..'\r' || this == '\u0085' // NEXT LINE

    private fun String.skipReleaseDigitsBefore(end: Int): Int {
        var start = end
        while (start > 0 && this[start - 1] in '0'..'9') start--
        return start
    }

    private val subtitleBoundary = Regex("^(?:\\s*[:：]\\s*|\\s+[-–—]\\s+)\\S")
    private const val adultGenre = "Hentai"
    private val mangaCreatorRoles = setOf("story", "art", "story & art", "original story", "original creator")
}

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

data class ParsedAutofillData(
    val name_jp: String,
    val name_rm: String,
    val name_en: String,
    val startYear: Int,
    val endYear: Int,
    val cover_link: String,
    var banner_link: String,
    val avg_score: Float,
    val studios: List<String>,
    val author: List<String>,
    val genres: List<String>,
    val tags: List<String>,
    val airingScheduleWeekday: ReleaseSchedule,
    val eps_total: Int,
    val runtime: Int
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
        avg_score = 0f,
        studios = emptyList(),
        author = emptyList(),
        genres = emptyList(),
        tags = emptyList(),
        airingScheduleWeekday = ReleaseSchedule.Irregular,
        eps_total = 0,//chapters
        runtime = 0 //volumes,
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

        fun inferAiringScheduleWeekday(airingAts: List<Long>, airingScheduleErrorRatio: Float): ReleaseSchedule {
            val weekdays = ReleaseSchedule.entries.filter { it != ReleaseSchedule.Irregular }
            val secondsInDay = 86400L
            val airingWeekdays = airingAts.mapNotNull { ts ->
                // Calculate weekday from epoch seconds (1970-01-01 is a Thursday)
                // 1970-01-01 = Thursday, Schedule.Thursday.ordinal = 3
                val daysSinceEpoch = ts / secondsInDay
                val weekdayIndex = ((daysSinceEpoch + 3) % 7).toInt() // +3 to align epoch to Thursday
                weekdays.getOrNull(if (weekdayIndex < 0) weekdayIndex + 7 else weekdayIndex)
            }
            val mostCommonWeekday = airingWeekdays.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val mismatchCount = airingWeekdays.count { it != mostCommonWeekday }
            val irregular =
                airingWeekdays.isNotEmpty() && mismatchCount > airingWeekdays.size * airingScheduleErrorRatio
            return if (airingWeekdays.isEmpty() || mostCommonWeekday == null) ReleaseSchedule.Irregular
            else if (irregular) ReleaseSchedule.Irregular
            else mostCommonWeekday
        }

        fun cleanName(name: String?): String? {
            return name?.replace(Regex("(?i)(?:\\s*:\\s*|\\s+)season\\s*\\d+$"), "")?.trimEnd()
        }

        fun commonPrefix(strings: List<String>): String {
            if (strings.isEmpty()) return ""
            val minLen = strings.minOf { it.length }
            var end = 0
            while (end < minLen && strings.all { it[end] == strings[0][end] }) {
                end++
            }
            return strings[0].substring(0, end).trim().replace(Regex(":+$"), "")
        }

        fun releaseYear(data: AutofillData): Int? = data.startDate?.year ?: data.seasonYear

        fun inferYearRange(autofillDataList: List<AutofillData>): Pair<Int, Int> {
            val years = autofillDataList.mapNotNull(::releaseYear)
            return Pair(years.minOrNull() ?: 0, years.maxOrNull() ?: 0)
        }

        fun inferCoverLink(autofillDataList: List<AutofillData>): String =
            autofillDataList.find { it.id == preferredId }?.coverImage?.medium?.takeIf { it.isNotBlank() }
                ?: autofillDataList.firstNotNullOfOrNull { it.coverImage?.medium?.takeIf(String::isNotBlank) } ?: ""

        fun inferBannerLink(autofillDataList: List<AutofillData>): String =
            autofillDataList.find { it.id == preferredId }?.bannerImage?.takeIf { it.isNotBlank() }
                ?: autofillDataList.firstNotNullOfOrNull { it.bannerImage?.takeIf(String::isNotBlank) } ?: ""

        fun inferAvgScore(autofillDataList: List<AutofillData>): Float =
            autofillDataList.mapNotNull { it.meanScore }.let { if (it.isNotEmpty()) it.average().toFloat() else 0f }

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

        fun inferGenres(autofillDataList: List<AutofillData>): List<String> =
            autofillDataList.flatMap { it.genres ?: emptyList() }
                .distinct()
                .take(10)

        fun inferTags(autofillDataList: List<AutofillData>): List<String> =
            autofillDataList.flatMap { it.tags ?: emptyList() }
                .filter { it.rank != null }
                .sortedByDescending { it.rank }
                .mapNotNull { it.name }
                .distinct()
                .take(10)

        fun inferAiringAts(autofillDataList: List<AutofillData>): List<Long> =
            autofillDataList.flatMap { it.airingSchedule?.nodes ?: emptyList() }
                .mapNotNull { it.airingAt }

        fun inferEpsTotal(autofillDataList: List<AutofillData>, forManga: Boolean): Int {
            val counts = autofillDataList.map { if (forManga) it.chapters else it.episodes }
            if (counts.any { it == null || it <= 0 }) return 0
            return counts.sumOf { it!!.toLong() }.takeIf { it <= Int.MAX_VALUE }?.toInt() ?: 0
        }

        fun inferMostCurrentAiringAts(autofillDataList: List<AutofillData>): List<Long> {
            val mostCurrentYear = autofillDataList.mapNotNull(::releaseYear).maxOrNull()
            val mostCurrent = autofillDataList.filter { releaseYear(it) == mostCurrentYear }
            return mostCurrent.flatMap { it.airingSchedule?.nodes ?: emptyList() }
                .mapNotNull { it.airingAt }
            //TODO: Change infer airing and UI so instead of just a checkbox it has a series of radio buttons (just like Sync Name but under Sync Schedule) with an airing date for each reference's note (e.g "Season 1 airing Saturday", "Seasong 2 airing Sunday" etc. Also if the note is "Season" you can automatically shorten it to s. for these ui elements - just maybe, for now this works
        }

        fun inferNames(autofillDataList: List<AutofillData>, selector: (AutofillTitle) -> String?): String {
            val names = autofillDataList.mapNotNull { it.title?.let(selector)?.trim() }
                .filter { it.isNotBlank() }
            if (names.distinct().size <= 1) return names.firstOrNull().orEmpty()
            return commonPrefix(names.mapNotNull(::cleanName))
        }

        fun inferRuntime(autofillDataList: List<AutofillData>, forManga: Boolean): Int =
            if (!forManga) {
                autofillDataList.mapNotNull { data ->
                    val eps = data.episodes ?: 0
                    val dur = data.duration ?: 0
                    if (eps > 0 && dur > 0) eps * dur else null
                }.sum()
            } else {
                autofillDataList.mapNotNull { data ->
                    data.volumes
                }.sum()
            }

        fun parseAutofillDataList(autofillDataList: List<AutofillData>): ParsedAutofillData {
            if (autofillDataList.isEmpty()) return emptyParsedAutofillData

            return ParsedAutofillData(
                name_jp = inferNames(autofillDataList) { it.native },
                name_rm = inferNames(autofillDataList) { it.romaji },
                name_en = inferNames(autofillDataList) { it.english },
                startYear = inferYearRange(autofillDataList).first,
                endYear = inferYearRange(autofillDataList).second,
                cover_link = inferCoverLink(autofillDataList),
                banner_link = inferBannerLink(autofillDataList),
                avg_score = inferAvgScore(autofillDataList),
                studios = inferStudios(autofillDataList, forManga),
                author = inferAuthor(autofillDataList, forManga),
                genres = inferGenres(autofillDataList),
                tags = inferTags(autofillDataList),
                airingScheduleWeekday = inferAiringScheduleWeekday(inferMostCurrentAiringAts(autofillDataList), 0.2f),
                eps_total = inferEpsTotal(autofillDataList, forManga),
                runtime = inferRuntime(autofillDataList, forManga)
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

    private val mangaCreatorRoles = setOf("story", "art", "story & art", "original story", "original creator")
}

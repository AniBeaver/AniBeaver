package org.anibeaver.anibeaver.core.datastructures

import org.anibeaver.anibeaver.core.AutofillController

/** Tag categories are always ANDed; the mode only changes matching within each category. */
enum class TagMatchMode { Any, All }

enum class AniListLinkFilter { Any, Linked, Unlinked }

data class FilterData(
    val selectedStatus: List<Status> = emptyList(),
    val selectedSchedule: List<ReleaseSchedule> = emptyList(),
    val minYear: String? = null,
    val maxYear: String? = null,
    val minRating: Float? = null,
    val maxRating: Float? = null,
    val selectedTagIds: List<Int> = emptyList(),
    val tagMatchMode: TagMatchMode = TagMatchMode.Any,
    val linkFilter: AniListLinkFilter = AniListLinkFilter.Any,
)

internal fun TagType.appliesTo(entryType: EntryType): Boolean = when (this) {
    TagType.GENRE -> true
    TagType.STUDIO -> entryType == EntryType.Anime
    TagType.AUTHOR -> entryType == EntryType.Manga
}

internal fun FilterData.applicableTagIds(tagTypes: Map<Int, TagType>, entryType: EntryType): List<Int> =
    selectedTagIds.distinct().filter { tagTypes[it]?.appliesTo(entryType) == true }

internal fun FilterData.hasUnavailableTags(tagTypes: Map<Int, TagType>, entryType: EntryType): Boolean =
    selectedTagIds.any { tagTypes[it]?.appliesTo(entryType) != true }

/** Resolve the catalog and bounds once per filter, not for every title. */
internal fun FilterData.entryPredicate(tagTypes: Map<Int, TagType>, entryType: EntryType): (EntryData) -> Boolean {
    if (hasUnavailableTags(tagTypes, entryType)) return { false }
    val statuses = selectedStatus.toSet()
    val days = selectedSchedule.toSet()
    val firstYear = minYear?.let(::parseFilterYear)
    val lastYear = maxYear?.let(::parseFilterYear)
    val tagsByType = applicableTagIds(tagTypes, entryType).groupBy { tagTypes.getValue(it) }

    return match@{ entry ->
        if (statuses.isNotEmpty() && entry.status !in statuses) return@match false
        if (days.isNotEmpty() && entry.releasingEvery !in days) return@match false
        if (firstYear != null || lastYear != null) {
            val years = releaseYears(entry.releaseYear) ?: return@match false
            if (firstYear != null && years.last < firstYear) return@match false
            if (lastYear != null && years.first > lastYear) return@match false
        }
        if (minRating != null || maxRating != null) {
            if (!isRated(entry.rating)) return@match false
            if (minRating != null && entry.rating < minRating) return@match false
            if (maxRating != null && entry.rating > maxRating) return@match false
        }
        if (linkFilter != AniListLinkFilter.Any) {
            val linked = entry.references.any { AutofillController.idIsValid(it.alId) }
            if (linked != (linkFilter == AniListLinkFilter.Linked)) return@match false
        }
        tagsByType.all { (type, ids) ->
            fun includes(id: Int): Boolean = when (type) {
                TagType.GENRE -> id in entry.genreIds || id in entry.tagIds // includes legacy personal tags
                TagType.STUDIO -> id in entry.studioIds
                TagType.AUTHOR -> id in entry.authorIds
            }
            when (tagMatchMode) {
                TagMatchMode.Any -> ids.any(::includes)
                TagMatchMode.All -> ids.all(::includes)
            }
        }
    }
}

internal fun FilterData.activeCriteria(tagTypes: Map<Int, TagType>, entryType: EntryType): List<String> = buildList {
    fun <T> addChoices(label: String, chosen: List<T>, options: List<T>) {
        if (chosen.isNotEmpty() && !chosen.containsAll(options)) {
            add("$label: ${options.filter { it in chosen }.joinToString()}")
        }
    }
    addChoices("Status", selectedStatus, Status.entries)
    addChoices("Schedule", selectedSchedule, ReleaseSchedule.entries)
    yearOrRatingCriterion("Year", minYear, maxYear)?.let(::add)
    yearOrRatingCriterion("Rating", minRating, maxRating)?.let(::add)
    val tagCount = selectedTagIds.distinct().size
    if (hasUnavailableTags(tagTypes, entryType)) add("Tags: selection includes unavailable tags")
    else if (tagCount > 0) add("Tags: $tagCount selected (${tagMatchMode.name.lowercase()} per category)")
    if (linkFilter != AniListLinkFilter.Any) add("AniList: ${linkFilter.name.lowercase()}")
}

private fun yearOrRatingCriterion(label: String, min: Any?, max: Any?): String? = when {
    min != null && max != null -> "$label: $min–$max"
    min != null -> "$label: at least $min"
    max != null -> "$label: at most $max"
    else -> null
}

internal fun parseFilterYear(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..9999 }

internal fun parseFilterRating(text: String): Float? = text.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }

private fun isRated(rating: Float): Boolean = rating.isFinite() && rating > 0f

private val releaseYearRange = Regex("([0-9]{1,4})\\s*[-–—]\\s*([0-9]{1,4})")

private fun releaseYears(text: String): IntRange? {
    val trimmed = text.trim()
    parseFilterYear(trimmed)?.let { return it..it }
    val (startText, endText) = releaseYearRange.matchEntire(trimmed)?.destructured ?: return null
    val start = parseFilterYear(startText) ?: return null
    val end = parseFilterYear(endText) ?: return null
    return (start..end).takeUnless { it.isEmpty() }
}

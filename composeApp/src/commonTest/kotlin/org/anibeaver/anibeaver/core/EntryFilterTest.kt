package org.anibeaver.anibeaver.core

import org.anibeaver.anibeaver.core.datastructures.Entry
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.FilterData
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EntryFilterTest {
    @Test
    fun missingMinimumRatingDoesNotCrashAndMaximumStillApplies() {
        val filter = FilterData(emptyList(), emptyList(), null, null, null, 8f, emptyList())
        assertTrue(Entry(EntryData(rating = 7f), id = 1).matchesFilter(filter))
        assertFalse(Entry(EntryData(rating = 9f), id = 2).matchesFilter(filter))
    }

    @Test
    fun maximumOnlyRatingExcludesBothUnratedSentinels() {
        val range = FilterData(maxRating = 8f)
        for (rating in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val entry = Entry(EntryData(rating = rating), id = 1)
            assertFalse(entry.matchesFilter(range), "With a rating bound: $rating")
            assertTrue(entry.matchesFilter(FilterData()), "With no rating bounds: $rating")
        }
        assertTrue(Entry(EntryData(rating = 8f), id = 1).matchesFilter(range))
    }

    @Test
    fun groupedReleaseYearsMatchOnlyWhenTheyOverlapTheInclusiveBounds() {
        val filter = FilterData(emptyList(), emptyList(), "2020", "2022", null, null, emptyList())
        for (years in listOf("2020", "2016–2020", "2022 - 2024", "2021 — 2025")) {
            assertTrue(Entry(EntryData(releaseYear = years), id = 1).matchesFilter(filter), years)
        }
        for (years in listOf("2019", "2016–2019", "2023 - 2025", "2025–2019")) {
            assertFalse(Entry(EntryData(releaseYear = years), id = 1).matchesFilter(filter), years)
        }
    }

    @Test
    fun unknownYearsAreExcludedOnlyWhenAReleaseYearBoundIsSet() {
        val open = FilterData(emptyList(), emptyList(), null, null, null, null, emptyList())
        for (years in listOf("", "0", "  unknown  ")) {
            val entry = Entry(EntryData(releaseYear = years), id = 1)
            assertTrue(entry.matchesFilter(open), years)
            assertFalse(entry.matchesFilter(open.copy(maxYear = "2022")), years)
        }
        assertTrue(Entry(EntryData(releaseYear = " 1901 "), id = 1).matchesFilter(open.copy(maxYear = "2022")))
        assertFalse(Entry(EntryData(releaseYear = "2018—2019"), id = 1).matchesFilter(open.copy(minYear = "2020")))
    }
}

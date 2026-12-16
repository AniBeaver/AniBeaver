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
}

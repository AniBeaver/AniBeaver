package org.anibeaver.anibeaver.ui

import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorTrackingRulesTest {
    @Test
    fun completionUsesOnlyPositiveKnownTotalsWithoutShrinkingProgress() {
        for (unknown in listOf(null, 0)) {
            assertNull(completedTrackingProgress(null, unknown))
            assertEquals(3, completedTrackingProgress(3, unknown))
            assertEquals(Status.Watching, editedCountStatus(Status.Watching, 0, unknown))
            assertEquals(Status.Completed, editedCountStatus(Status.Completed, 0, unknown))
        }
        assertEquals(8, completedTrackingProgress(null, 8))
        assertEquals(9, completedTrackingProgress(9, 8))
        assertEquals(Status.Completed, editedCountStatus(null, 9, 8))
        assertEquals(Status.Watching, editedCountStatus(Status.Completed, null, 8))
    }

    @Test
    fun derivedStatusHonorsExplicitSeasonStatusesAndDoesNotAssumeBlankRowsAreFinished() {
        val blank = Reference(note = "Catalog", alId = "42")
        val full = Reference(note = "Full", alId = "", progress = 8, total = 8)
        val completeUnknown = Reference(note = "Unknown", alId = "", status = Status.Completed)
        assertNull(seasonDerivedStatus(emptyList(), forManga = false))
        assertNull(seasonDerivedStatus(listOf(blank), forManga = false))
        assertNull(seasonDerivedStatus(listOf(blank.copy(progress = 0)), forManga = false))
        assertNull(seasonDerivedStatus(listOf(blank.copy(progress = 0, total = 0)), forManga = false))
        assertNull(seasonDerivedStatus(listOf(blank.copy(total = 12)), forManga = false))
        assertEquals(Status.Planning, seasonDerivedStatus(listOf(blank.copy(progress = 0, total = 12)), forManga = false))
        assertEquals(Status.Planning, seasonDerivedStatus(listOf(blank.copy(alId = "", progress = 0, total = 0)), forManga = false))
        assertNull(seasonDerivedStatus(listOf(full), forManga = true))
        assertEquals(Status.Completed, seasonDerivedStatus(listOf(full, completeUnknown), forManga = false))
        assertEquals(Status.Watching, seasonDerivedStatus(listOf(full, blank), forManga = false))
        assertEquals(Status.Paused, seasonDerivedStatus(listOf(full.copy(status = Status.Paused)), forManga = false))
        assertNull(seasonDerivedStatus(listOf(full.copy(status = Status.Planning), completeUnknown.copy(status = Status.Dropped)), forManga = false))
    }

    @Test
    fun catalogTotalsWithoutProgressAreNotTrackingChanges() {
        val full = Reference(note = "Watched season", alId = "", progress = 8, total = 8)
        val catalog = Reference(note = "Catalog", alId = "42", total = 12)
        assertFalse(seasonTrackingChanged(listOf(full, catalog), listOf(full, catalog.copy(total = 13))))
    }

    @Test
    fun existingRowGainsAndLosesTrackabilityWhenWatchedZeroChanges() {
        val full = Reference(note = "Watched season", alId = "", progress = 8, total = 8)
        val catalog = Reference(note = "Catalog", alId = "42", total = 12)
        val untracked = listOf(full, catalog)
        val tracked = listOf(full, catalog.copy(progress = 0))
        assertTrue(seasonTrackingChanged(untracked, tracked))
        assertTrue(seasonTrackingChanged(tracked, untracked))
        // A local edit can trigger derivation, but missing tracking is still not completion evidence.
        assertEquals(Status.Watching, seasonDerivedStatus(tracked, forManga = false))
        assertEquals(Status.Watching, seasonDerivedStatus(untracked, forManga = false))
    }

    @Test
    fun trackingChangesUseRowIdentityButIgnoreOrderAndCatalogDetails() {
        val first = Reference(note = "Season", alId = "42", progress = 1, total = 8)
        val second = Reference(note = "Season", alId = "", progress = 1, total = 8)
        val before = listOf(first, second)
        assertFalse(seasonTrackingChanged(before, listOf(second, first.copy(note = "Renamed", alId = "73"))))
        assertTrue(seasonTrackingChanged(before, listOf(first, second.copy(progress = 2))))
        assertTrue(seasonTrackingChanged(before, listOf(second)))
        assertTrue(seasonTrackingChanged(before, before + Reference(note = "Season", alId = "")))
    }
}

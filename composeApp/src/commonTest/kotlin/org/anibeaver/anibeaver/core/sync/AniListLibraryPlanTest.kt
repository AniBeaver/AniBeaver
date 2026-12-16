package org.anibeaver.anibeaver.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AniListLibraryPlanTest {
    @Test
    fun duplicateRemoteRowsAreReportedEvenWhenOneHasNoTitle() {
        val titled = AniListWatchlistEntry(1, 42, "Fixture", 2020, 12, 0, "PLANNING")
        val snapshot = AniListWatchlistSnapshot(AniListWatchlistAccount(7, "Fixture"),
            listOf(titled, titled.copy(entryId = 2, title = null)))
        val plan = inspectAniListRows(snapshot)
        assertEquals(listOf(42), plan.ambiguousMediaIds)
        assertTrue(plan.importRows.isEmpty())
    }

    @Test
    fun existingDifferencesAreSeparateFieldConflicts() {
        val local = LocalPart("Fixture", MediaKey(MediaKind.ANIME, 42), 0, "PLANNING")
        val remote = AniListWatchlistEntry(1, 42, "Fixture", null, 12, 12, "COMPLETED")
        val changes = planPublications(listOf(local), AniListWatchlistSnapshot(AniListWatchlistAccount(7, "Fixture"), listOf(remote)))
        assertEquals(listOf(0 to null, null to "PLANNING"), changes.map { it.progress to it.status })
        assertTrue(changes.all { it.conflict })
    }
}

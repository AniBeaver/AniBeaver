package org.anibeaver.anibeaver.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class WatchlistPreviewTest {
    @Test
    fun mergesIndependentChangesWithoutDiscardingZero() {
        assertEquals(SyncAction.PUSH, decideField(1, 0, 1).action)
        assertEquals(SyncAction.PULL, decideField("CURRENT", "CURRENT", "COMPLETED").action)
    }

    @Test
    fun divergentEditsAndFirstContactDisagreementsAreConflicts() {
        assertEquals(SyncAction.CONFLICT, decideField(1, 2, 3).action)
        assertEquals(SyncAction.CONFLICT, decideField(null, 2, 3).action)
    }

    @Test
    fun unsetLocalValuesAreNeverPushedAsDeletions() {
        assertEquals(SyncAction.SKIP, decideField(1, null, 1).action)
        assertEquals(SyncAction.PULL, decideField(null, null, 0).action)
    }

    @Test
    fun skipsDuplicatesAndKeepsAnimeAndMangaIdsSeparate() {
        val anime = MediaKey(MediaKind.ANIME, 123)
        val manga = MediaKey(MediaKind.MANGA, 123)
        val local = listOf(LocalPart("One", anime, 2, "CURRENT"), LocalPart("Two", anime, 4, "CURRENT"), LocalPart("Book", manga, 1, "CURRENT"), LocalPart("Manual", null, 3, "CURRENT"))
        val preview = previewWatchlist(local, listOf(RemotePart(anime, 2, "CURRENT"), RemotePart(manga, 1, "REPEATING")))
        assertEquals(listOf("Duplicate local link", "Duplicate local link", null, "Not linked"), preview.map { it.skipped })
        assertEquals(SyncAction.UNCHANGED, preview[2].progress?.action)
        assertEquals(SyncAction.SKIP, preview[2].status?.action)
    }
}

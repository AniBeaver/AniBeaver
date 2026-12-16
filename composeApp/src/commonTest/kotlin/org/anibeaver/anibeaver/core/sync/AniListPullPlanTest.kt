package org.anibeaver.anibeaver.core.sync

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.anibeaver.anibeaver.core.datastructures.Status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AniListPullPlanTest {
    @Test
    fun plansIndependentConflictsAndUnsetFillsFromReadOnlySnapshot() = runBlocking {
        val operations = mutableListOf<String>()
        val snapshot = AniListWatchlistClient(AniListWatchlistHttp { _, _, body ->
            val operation = Json.parseToJsonElement(body).jsonObject.getValue("operationName").jsonPrimitive.content
            operations += operation
            AniListWatchlistHttpResponse(200, when (operation) {
                "Viewer" -> """{"data":{"Viewer":{"id":7,"name":"fixture"}}}"""
                "AnimeWatchlist" -> """{"data":{"MediaListCollection":{"hasNextChunk":false,"lists":[{"entries":[
                    {"id":1,"mediaId":101,"userId":7,"progress":0,"status":"COMPLETED"},
                    {"id":2,"mediaId":102,"userId":7,"progress":null,"status":"REPEATING"},
                    {"id":3,"mediaId":103,"userId":7,"progress":3,"status":"PLANNING"}
                ]}]}}}"""
                else -> error("Unexpected operation $operation")
            })
        }).readAnimeList("offline-fixture")
        val plan = planAniListPull(listOf(
            LinkedAnimeSeason(1, 1, "101", "First season", 4, Status.Watching.id),
            LinkedAnimeSeason(2, 1, "102", "Second season", 2, Status.Paused.id),
            LinkedAnimeSeason(3, 1, "103", "Third season", null, null),
        ), snapshot)
        assertEquals(listOf("Viewer", "AnimeWatchlist"), operations)
        assertEquals(listOf(1L, 3L), plan.changes.map { it.season.id })
        val (first, third) = plan.changes
        assertEquals(0, first.progress?.aniList)
        assertEquals(Status.Completed, first.status?.aniList)
        assertTrue(first.progress!!.conflict)
        assertTrue(first.status!!.conflict)
        assertFalse(third.progress!!.conflict)
        assertFalse(third.status!!.conflict)
    }

    @Test
    fun excludesManualMissingAndAmbiguousLinksButDoesNotRequireCatalogMetadata() {
        val snapshot = AniListWatchlistSnapshot(AniListWatchlistAccount(7, "fixture"), listOf(
            row(11, 101), row(12, 102), row(13, 102), row(14, 103),
        ))
        val plan = planAniListPull(listOf(
            LinkedAnimeSeason(1, 1, "101", "Duplicate A", null, null),
            LinkedAnimeSeason(2, 2, "0101", "Duplicate B", null, null),
            LinkedAnimeSeason(3, 1, "102", "Duplicate remote", null, null),
            LinkedAnimeSeason(4, 1, "103", "Unique", null, null),
            LinkedAnimeSeason(5, 1, "104", "Absent", null, null),
            LinkedAnimeSeason(6, 1, "", "Manual", null, null),
        ), snapshot)
        assertEquals(listOf(4L), plan.changes.map { it.season.id })
        assertEquals(setOf(101), plan.duplicateLocalIds)
        assertEquals(setOf(102), plan.duplicateRemoteIds)
    }

    @Test
    fun unsupportedStatusesDoNotBlockValidProgressOrReplaceInvalidLocalStatuses() {
        val snapshot = AniListWatchlistSnapshot(AniListWatchlistAccount(7, "fixture"), listOf(
            row(11, 101).copy(status = "REPEATING"), row(12, 102).copy(status = "NEW_STATUS"), row(13, 103),
        ))
        val plan = planAniListPull(listOf(
            LinkedAnimeSeason(1, 1, "101", "Rewatch", 0, null),
            LinkedAnimeSeason(2, 1, "102", "Unsupported", 0, null),
            LinkedAnimeSeason(3, 1, "103", "Invalid local", null, 999),
        ), snapshot)
        assertEquals(listOf(1L, 2L, 3L), plan.changes.map { it.season.id })
        assertTrue(plan.changes.all { it.progress?.aniList == 3 && it.status == null })
    }

    private fun row(id: Int, mediaId: Int) =
        AniListWatchlistEntry(id, mediaId, null, null, null, 3, "COMPLETED")
}

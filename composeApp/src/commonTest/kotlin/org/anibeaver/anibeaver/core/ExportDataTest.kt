package org.anibeaver.anibeaver.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ExportDataTest {
    @Test
    fun rejectsDuplicateEntryIdsWhenDecodingBackup() {
        assertFailsWith<IllegalArgumentException> { decodeBackup(42, 42) }
    }

    @Test
    fun rejectsGeneratedIdPlaceholderWhenDecodingBackup() {
        assertFailsWith<IllegalArgumentException> { decodeBackup(0, 1) }
    }

    @Test
    fun preservesDistinctPersistedEntryIds() {
        assertEquals(listOf(1, 42), decodeBackup(1, 42).entries.map { it.id })
    }

    @Test
    fun rejectsUnsafeEntryIdsAtDecodeAndPreview() {
        for (id in listOf(Int.MAX_VALUE, Int.MAX_VALUE - 1, Int.MAX_VALUE - 999_999, -1)) {
            assertRejected(backupJson(id), "entry ID $id")
        }
    }

    @Test
    fun rejectsUnsafeTagIdsAtDecodeAndPreview() {
        for (id in listOf(Int.MAX_VALUE, Int.MAX_VALUE - 1, Int.MAX_VALUE - 999_999, 0, -1)) {
            val tags = """[{"id":$id,"name":"Genre","color":"#ffffff","type":"GENRE"}]"""
            assertRejected(backupJson(1, tags = tags), "tag ID $id")
        }
    }

    @Test
    fun rejectsUnsupportedEntryType() = assertRejected(backupJson(1, type = 2), "entry type")

    @Test
    fun rejectsUnsupportedEntryStatus() = assertRejected(backupJson(1, status = 5), "entry status")

    @Test
    fun rejectsUnsupportedReleaseSchedule() = assertRejected(backupJson(1, schedule = 8), "release schedule")

    @Test
    fun rejectsUnsupportedReferenceStatus() = assertRejected(
        backupJson(1, references = """[{"note":"Part","anilistId":"","orderIndex":0,"status":5}]"""),
        "reference status",
    )

    private fun assertRejected(json: String, context: String) {
        assertFailsWith<IllegalArgumentException>("decode: $context") { ExportController.importFromJson(json) }
        assertFailsWith<IllegalArgumentException>("preview: $context") {
            LibraryRestorePreview.inspect(json, portableArtworkSupported = false)
        }
    }

    private fun decodeBackup(vararg ids: Int): ExportData = Json.decodeFromString(backupJson(*ids))

    private fun backupJson(
        vararg ids: Int,
        tags: String = "[]",
        type: Int = 0,
        status: Int = 0,
        schedule: Int = 0,
        references: String = "[]",
    ): String {
        val entries = ids.joinToString(",") { id ->
            """{"id":$id,"title":"Fixture","releaseYear":"2020","description":"",
                "rating":0,"status":$status,"releasingEvery":$schedule,"coverArtSource":"","coverArtLocalPath":"",
                "bannerArtSource":"","bannerArtLocalPath":"","studioTagIds":[],"authorTagIds":[],
                "genreTagIds":[],"episodesTotal":0,"episodesProgress":0,"rewatches":0,"type":$type,"references":$references}"""
        }
        return """{"entries":[$entries],"tags":$tags}"""
    }
}

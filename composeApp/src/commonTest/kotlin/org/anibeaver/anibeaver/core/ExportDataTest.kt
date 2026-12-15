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

    private fun decodeBackup(vararg ids: Int): ExportData {
        val entries = ids.joinToString(",") { id ->
            """{"id":$id,"title":"Fixture","releaseYear":"2020","description":"",
                "rating":0,"status":0,"releasingEvery":0,"coverArtSource":"","coverArtLocalPath":"",
                "bannerArtSource":"","bannerArtLocalPath":"","studioTagIds":[],"authorTagIds":[],
                "genreTagIds":[],"episodesTotal":0,"episodesProgress":0,"rewatches":0,"type":0,"references":[]}"""
        }
        return Json.decodeFromString("""{"entries":[$entries],"tags":[]}""")
    }
}

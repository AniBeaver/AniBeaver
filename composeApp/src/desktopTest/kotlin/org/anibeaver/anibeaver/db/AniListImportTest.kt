package org.anibeaver.anibeaver.db

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.sync.AniListImportRow
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class AniListImportTest {
    @Test
    fun importsMissingAnimeOnceWithoutReplacingExistingEntriesOrSeasons() = runBlocking {
        val db = getRoomDatabase(Room.inMemoryDatabaseBuilder<AppDatabase>())
        try {
            val existing = AnimeEntryEntity(id = 1, animeName = "My grouped entry", episodesProgress = 5)
            db.saveEntry(existing, emptyList(), listOf(ReferenceEntity(entryId = 1, note = "Linked", anilistId = "101", orderIndex = 0, progress = 2)))
            val rows = listOf(
                AniListImportRow(101, "Remote title", 2020, 12, 9, "CURRENT"),
                AniListImportRow(102, "New show", 2024, null, 0, "PLANNING"),
                AniListImportRow(103, "Rewatch", null, 10, 4, "REPEATING"),
            )
            assertEquals(listOf(102, 103), db.previewAniListImport(rows).map { it.mediaId })
            assertEquals(2, db.appendAniListAnime(rows))
            assertEquals(0, db.appendAniListAnime(rows))
            assertEquals(existing, db.getDao().getById(1))
            assertEquals(2, db.referenceDao().getByEntryId(1).single().progress)
            val newEntry = db.getDao().getAll().single { it.animeName == "New show" }
            assertEquals(0, db.referenceDao().getByEntryId(newEntry.id).single().progress)
            assertEquals(null, db.referenceDao().getByEntryId(newEntry.id).single().total)
            val rewatch = db.getDao().getAll().single { it.animeName == "Rewatch" }
            assertEquals(null, db.referenceDao().getByEntryId(rewatch.id).single().status)
        } finally {
            db.close()
        }
    }
}

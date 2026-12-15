package org.anibeaver.anibeaver.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import java.nio.file.Files
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LegacyMigrationTest {
    @Test
    fun upgradeVersionSevenKeepsReferencesAndCustomTags() = withVersionSevenFixture { path ->
        val database = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        try {
            val entries = database.tagDao().getEntriesWithTags().associateBy { it.entry.id }
            assertEquals(setOf(7, 8), entries.keys)
            assertEquals(setOf(11, 12, 13), entries.getValue(7).tags.map { it.id }.toSet())
            assertEquals(setOf(11), entries.getValue(8).tags.map { it.id }.toSet())
            assertEquals(setOf(12, 13), entries.getValue(7).entry.genreTagIds.toSet())
            assertEquals(TagType.GENRE, database.tagDao().getTagById(12)?.type)
            assertEquals(4, entries.getValue(7).entry.episodesProgress)
            assertEquals(listOf(
                ReferenceEntity(21, 7, "Season 1", "123", "First", 0, true),
                ReferenceEntity(22, 7, "Season 2", "", "Second", 1, false),
            ), database.referenceDao().getByEntryId(7))
            assertEquals(41L, database.getDao().upsert(AnimeEntryEntity(animeName = "New entry")))
        } finally {
            database.close()
        }
    }

    @Test
    fun versionEightUpgradeLeavesSeasonProgressUnset() = withVersionSevenFixture { path ->
        BundledSQLiteDriver().open(path).use { connection ->
            MIGRATION_7_8.migrate(connection)
            connection.prepare("PRAGMA user_version = 8").use { it.step() }
        }
        val database = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        try {
            val references = database.referenceDao().getByEntryId(7)
            assertEquals(listOf("123", ""), references.map { it.anilistId })
            assertEquals(listOf(null, null), references.map { it.progress })
            assertEquals(listOf(null, null), references.map { it.total })
            assertEquals(listOf(null, null), references.map { it.status })
            assertEquals(4, database.getDao().getById(7)?.episodesProgress)
        } finally {
            database.close()
        }
    }

    @Test
    fun migrationPreservesChildRowsWithForeignKeysEnabled() = withVersionSevenFixture { path ->
        BundledSQLiteDriver().open(path).use { connection ->
            connection.prepare("PRAGMA foreign_keys = ON").use { it.step() }
            MIGRATION_7_8.migrate(connection)
            connection.prepare("PRAGMA foreign_key_check").use { assertFalse(it.step()) }
            connection.prepare("SELECT count(*) FROM ReferenceEntity WHERE entryId = 7").use {
                it.step()
                assertEquals(2L, it.getLong(0))
            }
            connection.prepare("SELECT count(*) FROM EntryTagEntity").use {
                it.step()
                assertEquals(4L, it.getLong(0))
            }
        }
    }

    private fun withVersionSevenFixture(test: suspend (String) -> Unit): Unit = runBlocking {
        val directory = Files.createTempDirectory("anibeaver-upgrade-")
        val path = directory.resolve("library.db").toString()
        try {
            BundledSQLiteDriver().open(path).use { connection ->
                for (sql in versionSevenFixture) connection.prepare(sql).use { it.step() }
            }
            test(path)
        } finally {
            Files.list(directory).use { files -> files.forEach { it.deleteIfExists() } }
            directory.deleteIfExists()
        }
    }

    // The beta release used schema 7: its entry table still included customTagIds.
    private val versionSevenFixture = listOf(
        """CREATE TABLE AnimeEntryEntity (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, animeName TEXT NOT NULL, releaseYear TEXT NOT NULL,
            description TEXT NOT NULL, rating REAL NOT NULL, status INTEGER NOT NULL, releasingEvery INTEGER NOT NULL,
            coverArtSource TEXT NOT NULL, coverArtLocalPath TEXT NOT NULL, bannerArtSource TEXT NOT NULL,
            bannerArtLocalPath TEXT NOT NULL, customTagIds TEXT NOT NULL, studioTagIds TEXT NOT NULL,
            authorTagIds TEXT NOT NULL, genreTagIds TEXT NOT NULL, episodesTotal INTEGER NOT NULL,
            episodesProgress INTEGER NOT NULL, rewatches INTEGER NOT NULL, type INTEGER NOT NULL)""",
        "CREATE TABLE TagEntity (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, color TEXT NOT NULL, type TEXT NOT NULL)",
        """CREATE TABLE EntryTagEntity (entryId INTEGER NOT NULL, tagId INTEGER NOT NULL, PRIMARY KEY (entryId, tagId),
            FOREIGN KEY (entryId) REFERENCES AnimeEntryEntity (id) ON DELETE CASCADE,
            FOREIGN KEY (tagId) REFERENCES TagEntity (id) ON DELETE CASCADE)""",
        "CREATE INDEX index_EntryTagEntity_entryId ON EntryTagEntity (entryId)",
        "CREATE INDEX index_EntryTagEntity_tagId ON EntryTagEntity (tagId)",
        """CREATE TABLE ReferenceEntity (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, entryId INTEGER NOT NULL,
            note TEXT NOT NULL, anilistId TEXT NOT NULL, name TEXT NOT NULL, orderIndex INTEGER NOT NULL,
            isPriority INTEGER NOT NULL, FOREIGN KEY (entryId) REFERENCES AnimeEntryEntity (id) ON DELETE CASCADE)""",
        "CREATE INDEX index_ReferenceEntity_entryId ON ReferenceEntity (entryId)",
        "INSERT INTO AnimeEntryEntity VALUES (7,'Fixture','2020','',0,0,0,'','','','','12,999','11','','13',24,4,0,0)",
        "INSERT INTO AnimeEntryEntity VALUES (8,'Other entry','2020','',0,0,0,'','','','','','11','','',12,0,0,0)",
        "INSERT INTO TagEntity VALUES (11,'Studio','#ffffff','STUDIO'),(12,'My tag','#eeffdd','CUSTOM'),(13,'Genre','#abcdef','GENRE')",
        "INSERT INTO EntryTagEntity VALUES (7,11),(7,13),(8,11)",
        "INSERT INTO ReferenceEntity VALUES (21,7,'Season 1','123','First',0,1),(22,7,'Season 2','','Second',1,0)",
        "UPDATE sqlite_sequence SET seq = 40 WHERE name = 'AnimeEntryEntity'",
        "PRAGMA user_version = 7",
    )
}

package org.anibeaver.anibeaver.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LegacyMigrationTest {
    @Test
    fun betaVersionSevenPreservesTheLibraryAndAllocatedIds() = withFixture(7) { path ->
        withLibrary(path) { assertLibrary() }
        assertMigratedFile(path)
        withLibrary(path) {
            assertLibrary()
            assertEquals(setOf(12, 13), getDao().getById(7)?.genreTagIds?.toSet())
            val added = assertNotNull(saveEditorEntry(
                AnimeEntryEntity(animeName = "New title"), emptyList(),
                listOf(ReferenceEntity(entryId = 0, note = "", anilistId = "", orderIndex = 0)),
                expectedRevision = null,
            ))
            assertEquals(41, added.id)
            assertEquals(81L, added.references.single().id)
        }
    }

    @Test
    fun beta2VersionEightOpensInPlaceAndSupportsGuardedEditorSave() = withFixture(8) { path ->
        withLibrary(path) { assertLibrary() }
        assertMigratedFile(path)
        val renamed = anime.copy(animeName = "New name after migration")
        withLibrary(path) {
            val snapshot = assertLibrary()
            val dao = getDao()
            val revision = assertNotNull(dao.trackingRevision("entry:7"))
            val references = snapshot.references.getValue(7)
            val saved = assertNotNull(saveEditorEntry(renamed, emptyList(), references, revision))
            assertEquals(7, saved.id)
            assertEquals(references, saved.references)
            assertNotEquals(revision, saved.revision)
            assertNull(saveEditorEntry(anime, emptyList(), references, revision))
        }
        withLibrary(path) { assertLibrary(expectedAnime = renamed) }
    }

    @Test
    fun versionNineKeepsTrackingValuesAndSupportsGuardedProgressUndoAcrossReopen() = withFixture(9) { path ->
        val change = withLibrary(path) {
            assertLibrary(hasTracking = true)
            val dao = getDao()
            val entryRevision = assertNotNull(dao.trackingRevision("entry:7"))
            val progressRevision = assertNotNull(dao.trackingRevision("progress:21"))
            val statusRevision = assertNotNull(dao.trackingRevision("status:21"))
            val change = assertNotNull(dao.incrementProgress(7, 21, entryRevision))
            assertEquals(3, change.previous)
            assertEquals(4, change.progress)
            assertNotEquals(progressRevision, assertNotNull(dao.trackingRevision("progress:21")))
            assertEquals(statusRevision, dao.trackingRevision("status:21"))
            assertNull(dao.incrementProgress(7, 21, entryRevision))
            change
        }
        assertMigratedFile(path)
        withLibrary(path) {
            assertLibrary(hasTracking = true, expectedLinkedProgress = 4)
            assertTrue(getDao().undoProgress(change))
            assertFalse(getDao().undoProgress(change))
        }
        withLibrary(path) { assertLibrary(hasTracking = true) }
    }

    @Test
    fun versionSevenTableRebuildRetainsChildrenWithForeignKeysEnabled() = withFixture(7) { path ->
        BundledSQLiteDriver().open(path).use { connection ->
            connection.execSQL("PRAGMA foreign_keys = ON")
            MIGRATION_7_8.migrate(connection)
            connection.prepare("PRAGMA foreign_key_check").use { assertFalse(it.step()) }
            connection.prepare("SELECT count(*) FROM ReferenceEntity").use {
                assertTrue(it.step())
                assertEquals(3L, it.getLong(0))
            }
            connection.prepare("SELECT count(*) FROM EntryTagEntity").use {
                assertTrue(it.step())
                assertEquals(5L, it.getLong(0))
            }
        }
    }

    @Test
    fun unknownVersionsRefuseToOpenWithoutErasingTheLibrary() {
        for (version in listOf(6, 999)) {
            withFixture(8) { path ->
                BundledSQLiteDriver().open(path).use { it.execSQL("PRAGMA user_version = $version") }
                val failure = assertFailsWith<IllegalStateException> {
                    withLibrary(path) { getDao().count() }
                }
                assertContains(failure.message.orEmpty(), "migration from $version to 10")
                BundledSQLiteDriver().open(path).use { connection ->
                    connection.prepare("PRAGMA user_version").use {
                        assertTrue(it.step())
                        assertEquals(version.toLong(), it.getLong(0))
                    }
                    // Reset the test-only marker; the original library must still upgrade unchanged.
                    connection.execSQL("PRAGMA user_version = 8")
                }
                withLibrary(path) { assertLibrary() }
            }
        }
    }

    private suspend fun AppDatabase.assertLibrary(
        expectedAnime: AnimeEntryEntity = anime,
        hasTracking: Boolean = false,
        expectedLinkedProgress: Int = 3,
    ): LibrarySnapshot {
        val snapshot = readLibrarySnapshot()
        assertEquals(listOf(expectedAnime, manga), snapshot.entries.sortedBy { it.id })
        assertEquals(tags, snapshot.tags.sortedBy { it.id })
        val linked = ReferenceEntity(21, 7, "Keep this pinned note", "12345", "Second season", 1, true)
        val mangaPart = ReferenceEntity(31, 8, "Volume notes", "54321", "Volume one", 0, true)
        assertEquals(mapOf(
            7 to listOf(
                ReferenceEntity(22, 7, "Watch the side story first", "", "Side story", 0),
                if (hasTracking) linked.copy(progress = expectedLinkedProgress, total = 12, status = Status.Watching.id)
                else linked,
            ),
            8 to listOf(if (hasTracking) mangaPart.copy(progress = 0, status = Status.Paused.id) else mangaPart),
        ), snapshot.references)
        return snapshot
    }

    private fun assertMigratedFile(path: String) {
        BundledSQLiteDriver().open(path).use { connection ->
            connection.prepare("PRAGMA user_version").use {
                assertTrue(it.step())
                assertEquals(10L, it.getLong(0))
            }
            connection.prepare("PRAGMA foreign_key_check").use { assertFalse(it.step()) }
        }
    }

    private suspend fun <T> withLibrary(path: String, test: suspend AppDatabase.() -> T): T {
        val database = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        return try {
            database.test()
        } finally {
            database.close()
        }
    }

    private fun withFixture(version: Int, test: suspend (String) -> Unit): Unit = runBlocking {
        val directory = Files.createTempDirectory("anibeaver-upgrade-").toFile()
        val path = directory.resolve("anibeaver.db").absolutePath
        try {
            BundledSQLiteDriver().open(path).use { connection ->
                connection.execSQL("PRAGMA foreign_keys = ON")
                val schema = checkNotNull(javaClass.getResourceAsStream("/db/room-$version.sql"))
                schema.bufferedReader().useLines { lines ->
                    lines.filter { it.isNotBlank() && !it.startsWith("--") }.forEach(connection::execSQL)
                }
                val personalTag = if (version == 7) "CUSTOM" else "GENRE"
                val animeGenres = if (version == 7) "13" else "12,13"
                connection.execSQL("""
                    INSERT INTO TagEntity (id, name, color, type) VALUES
                      (11,'Studio','#ffffff','STUDIO'), (12,'My tag','#eeffdd','$personalTag'),
                      (13,'Shared genre','#abcdef','GENRE'), (14,'Author','#123456','AUTHOR'),
                      (15,'Unused tag','#abcdef','GENRE')
                """.trimIndent())
                val customColumn = if (version == 7) ", customTagIds" else ""
                val animeCustom = if (version == 7) ", '12,999'" else ""
                val mangaCustom = if (version == 7) ", ''" else ""
                connection.execSQL("""
                    INSERT INTO AnimeEntryEntity (
                        id, animeName, releaseYear, description, rating, status, releasingEvery,
                        coverArtSource, coverArtLocalPath, bannerArtSource, bannerArtLocalPath,
                        studioTagIds, authorTagIds, genreTagIds, episodesTotal, episodesProgress, rewatches, type$customColumn
                    ) VALUES
                      (7,'The Observatory – 星','2020','Don''t skip the credits.' || char(10) || 'Rewatch later.',8.5,2,1,
                       'custom','/fixture/art/Original cover.png','https://example.invalid/banner.png','/fixture/art/banner.png',
                       '11','','$animeGenres',24,4,2,0$animeCustom),
                      (8,'Paper Lanterns','1998','Library notes',7.25,3,7,
                       'custom','C:\fixture\art\Manga cover.png','','', '', '14','13',42,42,1,1$mangaCustom)
                """.trimIndent())
                connection.execSQL("INSERT INTO EntryTagEntity (entryId, tagId) VALUES (7,11),(7,13),(8,13),(8,14)")
                if (version != 7) connection.execSQL("INSERT INTO EntryTagEntity (entryId, tagId) VALUES (7,12)")
                // v7 has a valid CSV-only CUSTOM tag and a retired tag ID with no surviving tag row.
                connection.execSQL("""
                    INSERT INTO ReferenceEntity (id, entryId, note, anilistId, name, orderIndex, isPriority) VALUES
                      (21,7,'Keep this pinned note','12345','Second season',1,1),
                      (22,7,'Watch the side story first','','Side story',0,0),
                      (31,8,'Volume notes','54321','Volume one',0,1)
                """.trimIndent())
                if (version == 9) {
                    connection.execSQL("UPDATE ReferenceEntity SET progress = 3, total = 12, status = 1 WHERE id = 21")
                    connection.execSQL("UPDATE ReferenceEntity SET progress = 0, status = 2 WHERE id = 31")
                }
                connection.execSQL("UPDATE sqlite_sequence SET seq = 40 WHERE name = 'AnimeEntryEntity'")
                connection.execSQL("UPDATE sqlite_sequence SET seq = 80 WHERE name = 'ReferenceEntity'")
            }
            test(path)
        } finally {
            directory.deleteRecursively()
        }
    }

    private val anime = AnimeEntryEntity(
        id = 7, animeName = "The Observatory – 星", releaseYear = "2020",
        description = "Don't skip the credits.\nRewatch later.", rating = 8.5f,
        status = Status.Paused.id, releasingEvery = ReleaseSchedule.Tuesday.id,
        coverArtSource = "custom", coverArtLocalPath = "/fixture/art/Original cover.png",
        bannerArtSource = "https://example.invalid/banner.png", bannerArtLocalPath = "/fixture/art/banner.png",
        studioTagIds = listOf(11), genreTagIds = listOf(12, 13),
        episodesTotal = 24, episodesProgress = 4, rewatches = 2, type = EntryType.Anime.id,
    )
    private val manga = AnimeEntryEntity(
        id = 8, animeName = "Paper Lanterns", releaseYear = "1998", description = "Library notes", rating = 7.25f,
        status = Status.Completed.id, releasingEvery = ReleaseSchedule.Irregular.id,
        coverArtSource = "custom", coverArtLocalPath = "C:\\fixture\\art\\Manga cover.png",
        authorTagIds = listOf(14), genreTagIds = listOf(13),
        episodesTotal = 42, episodesProgress = 42, rewatches = 1, type = EntryType.Manga.id,
    )
    private val tags = listOf(
        TagEntity(11, "Studio", "#ffffff", TagType.STUDIO), TagEntity(12, "My tag", "#eeffdd", TagType.GENRE),
        TagEntity(13, "Shared genre", "#abcdef", TagType.GENRE), TagEntity(14, "Author", "#123456", TagType.AUTHOR),
        TagEntity(15, "Unused tag", "#abcdef", TagType.GENRE),
    )
}

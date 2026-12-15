package org.anibeaver.anibeaver.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.daos.AnimeEntryDao
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickProgressTest {
    @Test
    fun revisionSetupCanBeRepeatedWithoutReplacingExistingTokens() = withPath { path ->
        val before = open(path).use { db ->
            val dao = db.getDao()
            dao.upsert(AnimeEntryEntity(id = 1))
            assertNotNull(dao.revision(1))
        }
        BundledSQLiteDriver().open(path).use { connection ->
            installQuickProgressGuards(connection)
            installTrackingRevisions(connection)
        }
        open(path).use { db ->
            val dao = db.getDao()
            assertEquals(before, dao.revision(1))
            assertNotNull(dao.incrementProgress(1, null, before))
        }
    }

    @Test
    fun selectedPartIncrementsIndependentlyAndUndoRestoresNullAcrossReopen() = withFile { open ->
        val change = open().use { db ->
            val id = db.seedParts()
            val (manual, linked) = db.referenceDao().getByEntryId(id)
            val dao = db.getDao()
            val expected = dao.revision(id)
            assertNull(dao.incrementProgress(id, null, expected), "Must not use parent progress when parts exist")
            dao.upsert(AnimeEntryEntity(id = id + 1))
            assertNull(dao.incrementProgress(id + 1, manual.id, dao.revision(id + 1)), "Part must belong to the entry")
            assertNull(dao.incrementProgress(id, linked.id, expected), "Known total is a ceiling")
            assertNotNull(dao.incrementProgress(id, manual.id, expected))
        }
        open().use { db ->
            assertEquals(8, db.getDao().getById(1)?.episodesProgress)
            val (manual, linked) = db.referenceDao().getByEntryId(1)
            assertEquals(1, manual.progress)
            assertEquals(5, linked.progress)
            assertEquals(2, manual.status, "Quick progress never changes status")
            assertTrue(db.getDao().undoProgress(change))
            assertFalse(db.getDao().undoProgress(change))
        }
        open().use { db ->
            assertNull(db.referenceDao().getByEntryId(1).first().progress)
            assertEquals(8, db.getDao().getById(1)?.episodesProgress)
        }
    }

    @Test
    fun standaloneProgressIsAtomicAndStopsAtKnownTotal() = withFile { open ->
        open().use { db ->
            val dao = db.getDao()
            dao.upsert(AnimeEntryEntity(id = 1, episodesTotal = 2, status = 1))
            val expected = dao.revision(1)
            val results = coroutineScope {
                (1..3).map { async { dao.incrementProgress(1, null, expected) } }.map { it.await() }
            }
            val first = assertNotNull(results.single { it != null })
            assertNotNull(dao.incrementCurrent(1))
            assertNull(dao.incrementCurrent(1), "Current revision must still respect the ceiling")
            assertEquals(2, db.getDao().getById(1)?.episodesProgress)
            assertEquals(1, db.getDao().getById(1)?.status)
            assertFalse(db.getDao().undoProgress(first))
        }
        open().use { db -> assertEquals(2, db.getDao().getById(1)?.episodesProgress) }
    }

    @Test
    fun undoNeverRevertsNewerProgressEvenAfterSameValueIsRestored() = withFile { open ->
        val change = open().use { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, episodesProgress = 3))
            assertNotNull(db.getDao().incrementCurrent(1))
        }
        open().use { db ->
            val entry = assertNotNull(db.getDao().getById(1))
            db.getDao().upsert(entry.copy(episodesProgress = 7))
            db.getDao().upsert(entry.copy(episodesProgress = 4))
            assertFalse(db.getDao().undoProgress(change))
            assertEquals(4, db.getDao().getById(1)?.episodesProgress)
        }
    }

    @Test
    fun undoCannotWriteToAReusedParentIdOrReplacedPart() = withFile { open ->
        open().use { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1))
            val parentChange = assertNotNull(db.getDao().incrementCurrent(1))
            db.getDao().deleteById(1)
            db.getDao().upsert(AnimeEntryEntity(id = 1, episodesProgress = 1))
            assertFalse(db.getDao().undoProgress(parentChange))
            val id = db.seedParts(id = 2)
            val manual = db.referenceDao().getByEntryId(id).first()
            val partChange = assertNotNull(db.getDao().incrementCurrent(id, manual.id))
            db.referenceDao().deleteByEntryId(id)
            db.referenceDao().insertAll(listOf(manual.copy(progress = 1)))
            assertFalse(db.getDao().undoProgress(partChange))
            assertEquals(1, db.referenceDao().getByEntryId(id).single().progress)
        }
    }

    @Test
    fun integerMaximumDoesNotWrapAnUnknownTotal() = withFile { open ->
        open().use { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, episodesProgress = Int.MAX_VALUE))
            assertNull(db.getDao().incrementCurrent(1))
            assertEquals(Int.MAX_VALUE, db.getDao().getById(1)?.episodesProgress)
        }
    }

    @Test
    fun failureToRegisterUndoRollsBackTheIncrement() = withPath { path ->
        open(path).use { db -> db.getDao().upsert(AnimeEntryEntity(id = 1, episodesProgress = 3)) }
        BundledSQLiteDriver().open(path).use { connection ->
            connection.execSQL("""
                CREATE TRIGGER fail_guard BEFORE INSERT ON QuickProgressGuard
                BEGIN SELECT RAISE(ABORT, 'test guard failure'); END
            """.trimIndent())
        }
        open(path).use { db -> assertFails { db.getDao().incrementCurrent(1) } }
        open(path).use { db -> assertEquals(3, db.getDao().getById(1)?.episodesProgress) }
    }

    @Test
    fun versionNineUpgradePreservesTrackingAndInstallsUndoGuards() = withPath { path ->
        open(path).use { db -> db.seedParts() }
        // V9 had tracking fields, but no revision/guard tables or their triggers.
        BundledSQLiteDriver().open(path).use { connection ->
            val triggers = connection.prepare("SELECT name FROM sqlite_master WHERE type = 'trigger' AND (name GLOB 'quick_progress_*' OR name GLOB 'tracking_revision_*')").use {
                buildList { while (it.step()) add(it.getText(0)) }
            }
            triggers.forEach { connection.execSQL("DROP TRIGGER $it") }
            connection.execSQL("DROP TABLE QuickProgressGuard")
            connection.execSQL("DROP TABLE TrackingRevision")
            connection.execSQL("DELETE FROM room_master_table")
            connection.execSQL("PRAGMA user_version = 9")
        }
        val change = open(path).use { db ->
            assertEquals(8, db.getDao().getById(1)?.episodesProgress)
            val (manual, linked) = db.getDao().progressParts(1)
            assertNull(manual.progress)
            assertEquals(5, linked.total)
            assertNotNull(db.getDao().incrementCurrent(1, manual.id))
        }
        open(path).use { db ->
            val manual = db.getDao().progressParts(1).first()
            db.referenceDao().deleteByEntryId(1)
            db.referenceDao().insertAll(listOf(manual))
            assertFalse(db.getDao().undoProgress(change), "Upgrade must install the invalidating triggers")
            assertEquals(1, db.getDao().progressParts(1).single().progress)
        }
    }

    @Test
    fun oldStandaloneRevisionCannotUpdateIdenticalReplacementAfterReopen() = withFile { open ->
        val entry = AnimeEntryEntity(id = 1, episodesProgress = 4)
        val old = open().use { db ->
            val dao = db.getDao()
            dao.upsert(entry)
            val expected = dao.revision(1)
            db.restoreLibrary(ExportController.convertToExportData(listOf(entry), emptyMap(), emptyList()))
            expected
        }
        open().use { db -> assertNull(db.getDao().incrementProgress(1, null, old)) }
        open().use { db -> assertEquals(entry, db.getDao().getById(1)) }
    }

    private suspend fun AnimeEntryDao.revision(entryId: Int) = checkNotNull(trackingRevision(progressKey(entryId, null)))

    private suspend fun AnimeEntryDao.incrementCurrent(entryId: Int, partId: Long? = null) =
        incrementProgress(entryId, partId, revision(entryId))

    private suspend fun AppDatabase.seedParts(id: Int = 1): Int {
        getDao().upsert(AnimeEntryEntity(id = id, episodesProgress = 8, episodesTotal = 12))
        referenceDao().insertAll(listOf(
            ReferenceEntity(entryId = id, note = "Manual", anilistId = "", orderIndex = 0, status = 2),
            ReferenceEntity(entryId = id, note = "Linked", anilistId = "123", orderIndex = 1, progress = 5, total = 5),
        ))
        return id
    }

    private inline fun <T> AppDatabase.use(block: (AppDatabase) -> T): T = try {
        block(this)
    } finally {
        close()
    }

    private fun open(path: String): AppDatabase = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))

    private fun withFile(block: suspend (() -> AppDatabase) -> Unit) = withPath { path -> block { open(path) } }

    private fun withPath(block: suspend (String) -> Unit) {
        val dir = Files.createTempDirectory("anibeaver-quick-progress")
        try {
            runBlocking {
                block(dir.resolve("test.db").toString())
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}

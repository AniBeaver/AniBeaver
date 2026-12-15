package org.anibeaver.anibeaver.db

import androidx.room.Room
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.imports.parseMalExport
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MalImportTest {
    @Test
    fun ambiguousLocalMatchesStaySkippedEvenWhenRemovedAfterPreview() = runBlocking {
        val db = getRoomDatabase(Room.inMemoryDatabaseBuilder<AppDatabase>())
        try {
            db.saveEntry(AnimeEntryEntity(id = 1, animeName = "Same title"), emptyList(), emptyList())
            db.saveEntry(AnimeEntryEntity(id = 2, animeName = "Group"), emptyList(), listOf(
                ReferenceEntity(entryId = 2, note = "Season", name = " same title ", anilistId = "", orderIndex = 0),
            ))
            val source = parseMalExport("""<myanimelist><anime><series_animedb_id>1</series_animedb_id>
                <series_title>Same title</series_title><my_status>Watching</my_status></anime></myanimelist>""".byteInputStream())
            val preview = db.previewMalImport(source)
            assertEquals(1, preview.ambiguous)
            assertTrue(preview.additions.isEmpty())
            db.getDao().deleteAll()
            assertTrue(db.appendMalImport(preview).added.isEmpty())
            assertEquals(0, db.getDao().count())
        } finally {
            db.close()
        }
    }

    @Test
    fun failedSecondInsertRollsBackFirstWithoutTouchingExistingRows() = runBlocking {
        val dir = Files.createTempDirectory("mal-import-rollback")
        fun open() = getRoomDatabase(Room.databaseBuilder<AppDatabase>(dir.resolve("library.db").toString()))
        val original = AnimeEntryEntity(animeName = "Original", episodesProgress = 5)
        val xml = """<myanimelist><anime><series_animedb_id>1</series_animedb_id><series_title>First</series_title>
            <my_status>Completed</my_status></anime><anime><series_animedb_id>2</series_animedb_id><series_title>Second</series_title>
            <my_status>Watching</my_status></anime></myanimelist>"""
        try {
            val db = open()
            try {
                db.saveEntry(original, emptyList(), emptyList())
                val preview = db.previewMalImport(parseMalExport(xml.byteInputStream()))
                db.useWriterConnection { writer -> writer.immediateTransaction {
                    usePrepared("""CREATE TRIGGER abort_second BEFORE INSERT ON AnimeEntryEntity
                        WHEN NEW.animeName = 'Second' BEGIN SELECT RAISE(ABORT, 'fixture failure'); END""") { it.step() }
                } }
                assertFailsWith<androidx.sqlite.SQLiteException> { db.appendMalImport(preview) }
            } finally {
                db.close()
            }
            val reopened = open()
            try { assertEquals(listOf(original.copy(id = 1)), reopened.getDao().getAll()) }
            finally { reopened.close() }
        } finally {
            dir.toFile().deleteRecursively()
        }
        Unit
    }

    @Test
    fun previewsTypedRowsThenAppendsOnlyThoseStillMissing() = runBlocking {
        val dir = Files.createTempDirectory("mal-import-test")
        suspend fun withDatabase(block: suspend (AppDatabase) -> Unit) {
            val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(dir.resolve("library.db").toString()))
            try { block(db) } finally { db.close() }
        }
        val anime = AnimeEntryEntity(id = 1, animeName = "My Group", episodesProgress = 2)
        try {
            withDatabase { db ->
                db.saveEntry(anime, emptyList(), listOf(
                    ReferenceEntity(entryId = 1, note = "Season", name = "Same  Title", anilistId = "91", orderIndex = 0),
                ))
                val xml = """<myanimelist><myinfo><user_name>local</user_name></myinfo>
                    <anime><series_animedb_id>7</series_animedb_id><series_title> same title </series_title>
                      <series_episodes>12</series_episodes><my_watched_episodes>9</my_watched_episodes><my_status>Watching</my_status></anime>
                    <manga><manga_mangadb_id>7</manga_mangadb_id><manga_title>Same Title</manga_title>
                      <manga_chapters>42</manga_chapters><my_read_chapters>12</my_read_chapters><my_status>Reading</my_status></manga>
                    <anime><series_animedb_id>91</series_animedb_id><series_title><![CDATA[New & Different]]></series_title>
                      <series_episodes>12</series_episodes><my_watched_episodes>12</my_watched_episodes><my_status>Completed</my_status></anime>
                    <anime><series_animedb_id>31</series_animedb_id><series_title>Added after preview</series_title>
                      <my_status>Plan to Watch</my_status></anime>
                    </myanimelist>"""
                val source = parseMalExport(xml.byteInputStream())
                val preview = db.previewMalImport(source)
                assertEquals(listOf("Same Title", "New & Different", "Added after preview"), preview.additions.map { it.title })
                assertEquals(1, preview.existing)
                assertEquals(1, db.getDao().count())
                db.saveEntry(AnimeEntryEntity(animeName = "Added after preview", episodesProgress = 4), emptyList(), emptyList())

                val result = db.appendMalImport(preview)
                assertEquals(2, result.added.size)
                assertEquals(1, result.noLongerMissing)
                assertTrue(result.added.all { it.revision.isNotBlank() })
                assertTrue(db.previewMalImport(source).additions.isEmpty())
            }
            withDatabase { db ->
                val rows = db.getDao().getAll()
                assertEquals(4, rows.size)
                assertEquals(anime, db.getDao().getById(1))
                assertEquals("91", db.referenceDao().getByEntryId(1).single().anilistId)
                val manga = rows.single { it.type == EntryType.Manga.id }
                assertEquals(Status.Watching.id, manga.status)
                assertEquals(12, manga.episodesProgress)
                assertEquals(42, manga.episodesTotal)
                val imported = rows.single { it.animeName == "New & Different" }
                assertEquals(Status.Completed.id, imported.status)
                assertTrue(db.referenceDao().getByEntryId(imported.id).isEmpty())
                assertNotNull(db.getDao().trackingRevision(progressKey(imported.id, null)))
                assertEquals(4, rows.single { it.animeName == "Added after preview" }.episodesProgress)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
        Unit
    }
}

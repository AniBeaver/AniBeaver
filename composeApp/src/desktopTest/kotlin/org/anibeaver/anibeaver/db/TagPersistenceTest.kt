package org.anibeaver.anibeaver.db

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals

class TagPersistenceTest {
    @Test
    fun renamingAndRetypingSharedTagPreservesBothAssignmentsAfterReopen() = withDatabaseFile { path ->
        val tag = TagEntity(id = 1, name = "Drama", color = "#123456", type = TagType.GENRE)
        val updated = tag.copy(name = "Studio", color = "#654321", type = TagType.STUDIO)
        withOpenDatabase(path) { db ->
            val first = db.getDao().upsert(AnimeEntryEntity(animeName = "First")).toInt()
            val second = db.getDao().upsert(AnimeEntryEntity(animeName = "Second")).toInt()
            db.tagDao().upsertTag(tag)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(first, tag.id), EntryTagEntity(second, tag.id)))
            db.tagDao().upsertTag(updated)
        }
        withOpenDatabase(path) { db ->
            val entries = db.tagDao().getEntriesWithTags()
            assertEquals(setOf("First", "Second"), entries.map { it.entry.animeName }.toSet())
            assertEquals(listOf(listOf(updated), listOf(updated)), entries.map { it.tags })
        }
    }

    @Test
    fun savingAnEntryWithASharedTagDoesNotUnlinkTheOtherEntry() = withDatabaseFile { path ->
        val tag = TagEntity(id = 1, name = "Drama", color = "#ffffff", type = TagType.GENRE)
        withOpenDatabase(path) { db ->
            val first = db.getDao().upsert(AnimeEntryEntity(animeName = "First")).toInt()
            val second = db.getDao().upsert(AnimeEntryEntity(animeName = "Second")).toInt()
            db.tagDao().upsertTag(tag)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(first, tag.id), EntryTagEntity(second, tag.id)))
            db.tagDao().upsertTags(listOf(tag))
            db.getDao().upsert(AnimeEntryEntity(id = first, animeName = "Edited"))
            db.tagDao().clearEntryTags(first)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(first, tag.id)))
        }
        withOpenDatabase(path) { db ->
            assertEquals(
                mapOf("Edited" to listOf(tag), "Second" to listOf(tag)),
                db.tagDao().getEntriesWithTags().associate { it.entry.animeName to it.tags }
            )
        }
    }

    @Test
    fun updatingAnEntryDoesNotCascadeDeleteItsReferences() = withDatabaseFile { path ->
        val entry = AnimeEntryEntity(id = 1, animeName = "Original")
        withOpenDatabase(path) { db ->
            db.getDao().upsert(entry)
            db.referenceDao().insertAll(listOf(ReferenceEntity(entryId = entry.id, note = "Season 1", anilistId = "", orderIndex = 0)))
            db.getDao().upsert(entry.copy(animeName = "Edited"))
        }
        withOpenDatabase(path) { db ->
            assertEquals("Edited", db.getDao().getById(entry.id.toLong())?.animeName)
            assertEquals(listOf("Season 1"), db.referenceDao().getByEntryId(entry.id).map { it.note })
        }
    }

    private suspend fun withOpenDatabase(path: Path, block: suspend (AppDatabase) -> Unit) {
        val database = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path.absolutePathString()))
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun withDatabaseFile(test: suspend (Path) -> Unit): Unit = runBlocking {
        val directory = Files.createTempDirectory("anibeaver-room-")
        try {
            test(directory.resolve("library.db"))
        } finally {
            Files.list(directory).use { files -> files.forEach { it.deleteIfExists() } }
            directory.deleteIfExists()
        }
    }
}

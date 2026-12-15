package org.anibeaver.anibeaver.db

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.ExportData
import org.anibeaver.anibeaver.core.ExportEntry
import org.anibeaver.anibeaver.core.ExportReference
import org.anibeaver.anibeaver.core.ExportTag
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.materializeArtwork
import org.anibeaver.anibeaver.core.withPortableArtwork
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
import kotlin.test.assertContentEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith

class TagPersistenceTest {
    @Test
    fun manualAndLinkedSeasonsKeepIndependentTrackingThroughReorderAndBackup() = withDatabaseFile { path ->
        val entry = AnimeEntryEntity(id = 1, animeName = "Series", episodesProgress = 6, episodesTotal = 20)
        val manual = ReferenceEntity(entryId = 1, note = "Manual", anilistId = "", orderIndex = 0, progress = 0, status = 0)
        val linked = ReferenceEntity(entryId = 1, note = "Linked", anilistId = "123", orderIndex = 1, progress = 3, total = 12, status = 1)
        withOpenDatabase(path) { database ->
            database.saveEntry(entry, emptyList(), listOf(manual, linked))
        }
        val json = withOpenDatabase(path) { database ->
            val references = database.referenceDao().getByEntryId(1)
            assertEquals(listOf(0, 3), references.map { it.progress })
            database.saveEntry(entry, emptyList(), listOf(references[1].copy(orderIndex = 0), references[0].copy(orderIndex = 1)))
            val snapshot = database.readLibrarySnapshot()
            ExportController.exportToJson(ExportController.convertToExportData(snapshot.entries, snapshot.references, snapshot.tags))
        }
        val backup = ExportController.importFromJson(json)
        assertEquals(3, backup.version)
        val restoredPath = path.resolveSibling("restored.db")
        withOpenDatabase(restoredPath) { it.restoreLibrary(backup) }
        withOpenDatabase(restoredPath) { database ->
            assertEquals(entry, database.getDao().getById(1))
            val references = database.referenceDao().getByEntryId(1)
            assertEquals(listOf(linked.copy(orderIndex = 0), manual.copy(orderIndex = 1)), references.map { it.copy(id = 0) })
        }
    }


    @Test
    fun portableBackupRestoresArtworkAndReferencesInFreshLibrary() = withDatabaseFile { path ->
        val root = path.parent
        val cover = root.resolve("fixture.png")
        val bytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jqo0AAAAASUVORK5CYII="
        )
        Files.write(cover, bytes)
        val source = backupWithMissingTag().let { fixture ->
            fixture.copy(entries = listOf(fixture.entries.first().copy(coverArtSource = "custom", coverArtLocalPath = cover.toString())))
        }
        val portable = source.withPortableArtwork(root)
        val json = ExportController.exportToJson(portable)
        kotlin.test.assertFalse(cover.toString() in json)
        Files.delete(cover)
        val target = Files.createDirectory(root.resolve("restored"))
        try {
            val restored = ExportController.importFromJson(json).materializeArtwork(target)
            withOpenDatabase(path) { it.restoreLibrary(restored) }
            withOpenDatabase(path) { database ->
                val entry = database.getDao().getAll().single()
                val image = Path.of(entry.coverArtLocalPath)
                assertEquals(target, image.parent)
                assertContentEquals(bytes, Files.readAllBytes(image))
                assertEquals("custom", entry.coverArtSource)
                assertEquals(listOf("Replacement season"), database.referenceDao().getByEntryId(entry.id).map { it.note })
                assertEquals(listOf("New tag"), database.tagDao().getEntriesWithTags().single().tags.map { it.name })
            }
        } finally {
            Files.list(target).use { files -> files.forEach { it.deleteIfExists() } }
            target.deleteIfExists()
        }
    }

    @Test
    fun rejectsBackupArtworkPathsBeforeWritingAnyFiles() = withDatabaseFile { path ->
        val source = backupWithMissingTag()
        val invalid = source.copy(
            version = 2,
            entries = listOf(source.entries.first().copy(coverArtLocalPath = "../outside.png")),
            artwork = mapOf("../outside.png" to "YQ=="),
        )
        assertFailsWith<IllegalArgumentException> { invalid.materializeArtwork(path.parent) }
        Files.list(path.parent).use { assertEquals(0L, it.count()) }
    }

    @Test
    fun backupUsesLiveTagLinksAndCategoriesRatherThanStaleEntryColumns() = withDatabaseFile { path ->
        val retired = TagEntity(1, "Retired", "#ffffff", TagType.GENRE)
        val kept = TagEntity(2, "Kept", "#ffffff", TagType.GENRE)
        val entry = AnimeEntryEntity(id = 1, animeName = "Original", genreTagIds = listOf(1, 2))
        withOpenDatabase(path) { db ->
            db.saveEntry(entry, listOf(retired, kept), emptyList())
            db.tagDao().deleteTag(retired)
            db.tagDao().upsertTag(kept.copy(type = TagType.STUDIO))
        }
        withOpenDatabase(path) { db ->
            val snapshot = db.readLibrarySnapshot()
            assertEquals(listOf(entry.copy(genreTagIds = emptyList(), studioTagIds = listOf(2))), snapshot.entries)
            assertEquals(listOf(kept.copy(type = TagType.STUDIO)), snapshot.tags)
        }
    }

    @Test
    fun failedEntryEditRollsBackTitleTagsAndReferences() = withDatabaseFile { path ->
        val oldTag = TagEntity(1, "Old", "#ffffff", TagType.GENRE)
        val newTag = TagEntity(2, "New", "#ffffff", TagType.GENRE)
        val entry = AnimeEntryEntity(id = 1, animeName = "Original", genreTagIds = listOf(oldTag.id))
        val reference = ReferenceEntity(entryId = 1, note = "Original season", anilistId = "", orderIndex = 0)
        withOpenDatabase(path) { db ->
            db.saveEntry(entry, listOf(oldTag), listOf(reference))
            assertFailsWith<androidx.sqlite.SQLiteException> {
                db.saveEntry(entry.copy(animeName = "Edited", genreTagIds = listOf(newTag.id, 999)), listOf(newTag), emptyList())
            }
        }
        withOpenDatabase(path) { db ->
            val saved = db.tagDao().getEntriesWithTags().single()
            assertEquals(entry, saved.entry)
            assertEquals(listOf(oldTag), saved.tags)
            assertEquals(listOf(oldTag), db.tagDao().getAllTags())
            assertEquals(listOf(reference.note), db.referenceDao().getByEntryId(1).map { it.note })
        }
    }

    @Test
    fun standaloneTagRejectsExhaustedIdSpaceWithoutReusingLowerIds() = withDatabaseFile { path ->
        val highest = TagEntity(Int.MAX_VALUE, "Last", "#123456", TagType.GENRE)
        withOpenDatabase(path) { db ->
            db.tagDao().upsertTag(highest)
            TagsController.clear()
            try {
                assertFailsWith<IllegalStateException> {
                    createStandaloneTag(db.tagDao(), "New", "#ffffff", TagType.GENRE)
                }
                assertEquals(listOf(highest), db.tagDao().getAllTags())
            } finally {
                TagsController.clear()
            }
        }
    }

    @Test
    fun standaloneTagDoesNotReuseDeletedTagIdAfterRestart() = withDatabaseFile { path ->
        val removed = TagEntity(8, "Removed", "#123456", TagType.GENRE)
        withOpenDatabase(path) { db ->
            db.tagDao().upsertTag(removed)
            db.tagDao().deleteTag(removed)
        }
        withOpenDatabase(path) { db ->
            TagsController.clear()
            try {
                createStandaloneTag(db.tagDao(), "New", "#ffffff", TagType.GENRE)
            } finally {
                TagsController.clear()
            }
            assertEquals(9, db.tagDao().getAllTags().single().id)
        }
    }

    @Test
    fun standaloneTagDoesNotCollideWithExistingTagBeforeCacheLoads() = withDatabaseFile { path ->
        val existing = TagEntity(1, "Existing", "#123456", TagType.GENRE)
        withOpenDatabase(path) { db ->
            db.tagDao().upsertTag(existing)
            TagsController.clear()
            try {
                createStandaloneTag(db.tagDao(), "New", "#ffffff", TagType.GENRE)
            } finally {
                TagsController.clear()
            }
        }
        withOpenDatabase(path) { db ->
            assertEquals(setOf("Existing", "New"), db.tagDao().getAllTags().map { it.name }.toSet())
            assertEquals(existing, db.tagDao().getTagById(1))
        }
    }

    @Test
    fun standaloneTagSurvivesReopenWithoutAnEntry() = withDatabaseFile { path ->
        val name = "Standalone fixture"
        val color = "#123456"
        withOpenDatabase(path) { db ->
            try {
                createStandaloneTag(db.tagDao(), name, color, TagType.GENRE)
            } finally {
                TagsController.clear()
            }
        }
        withOpenDatabase(path) { db ->
            val tags = db.tagDao().getAllTags()
            assertEquals(listOf(Triple(name, color, TagType.GENRE)), tags.map { Triple(it.name, it.color, it.type) })
            assertEquals(emptyList(), db.tagDao().getEntriesWithTags())
        }
    }

    @Test
    fun restoreWriteFailureKeepsOriginalLibraryAfterReopen() = withDatabaseFile { path ->
        val originalTag = TagEntity(1, "Original tag", "#ffffff", TagType.GENRE)
        withOpenDatabase(path) { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, animeName = "Original"))
            db.tagDao().upsertTag(originalTag)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(1, 1)))
            db.referenceDao().insertAll(listOf(ReferenceEntity(entryId = 1, note = "Original season", anilistId = "", orderIndex = 0)))
            assertFails { db.restoreLibrary(backupWithMissingTag()) }
        }
        withOpenDatabase(path) { db ->
            val entries = db.tagDao().getEntriesWithTags()
            assertEquals(listOf("Original"), entries.map { it.entry.animeName })
            val entry = entries.single()

            assertEquals(listOf(originalTag), entry.tags)
            assertEquals(listOf(originalTag), db.tagDao().getAllTags())
            assertEquals(listOf("Original season"), db.referenceDao().getByEntryId(1).map { it.note })
        }
    }

    @Test
    fun validRestoreReplacesEntriesAndPreservesImportedChildrenAfterReopen() = withDatabaseFile { path ->
        val invalid = backupWithMissingTag()
        val backup = invalid.copy(entries = invalid.entries.take(1))
        withOpenDatabase(path) { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, animeName = "Original"))
            db.restoreLibrary(backup)
        }
        withOpenDatabase(path) { db ->
            val entry = db.tagDao().getEntriesWithTags().single()
            assertEquals("Replacement", entry.entry.animeName)
            assertEquals(5, entry.entry.episodesProgress)
            assertEquals(listOf("New tag"), entry.tags.map { it.name })
            assertEquals(listOf("Replacement season"), db.referenceDao().getByEntryId(10).map { it.note })
        }
    }

    private fun backupWithMissingTag(): ExportData {
        val valid = ExportEntry(
            id = 10, title = "Replacement", releaseYear = "2020", description = "", rating = 0f,
            status = 0, releasingEvery = 0, coverArtSource = "", coverArtLocalPath = "",
            bannerArtSource = "", bannerArtLocalPath = "", studioTagIds = emptyList(),
            authorTagIds = emptyList(), genreTagIds = listOf(2), episodesTotal = 12,
            episodesProgress = 5, rewatches = 0, type = 0,
            references = listOf(ExportReference("Replacement season", "", orderIndex = 0)),
        )
        return ExportData(
            entries = listOf(valid, valid.copy(id = 11, genreTagIds = listOf(999))),
            tags = listOf(ExportTag(2, "New tag", "#ffffff", "GENRE")),
            version = 3,
        )
    }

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

    private suspend fun <T> withOpenDatabase(path: Path, block: suspend (AppDatabase) -> T): T {
        val database = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path.absolutePathString()))
        try {
            return block(database)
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

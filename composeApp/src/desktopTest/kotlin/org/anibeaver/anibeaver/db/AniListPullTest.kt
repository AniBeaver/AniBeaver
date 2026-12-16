package org.anibeaver.anibeaver.db

import androidx.room.Room
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.core.sync.*
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AniListPullTest {
    @Test
    fun editorProgressSaveLeavesReviewedStatusPullApplicable() = withDatabase { open ->
        val originalId = open().use { db ->
            val parent = AnimeEntryEntity(id = 1)
            db.saveEntry(parent, emptyList(), listOf(season("101", progress = 4)))
            val ref = db.referenceDao().getByEntryId(1).single()
            val proposal = db.previewAniListPull(snapshot(101)).changes.single()
            val revision = db.getDao().trackingRevision(progressKey(1, null))
            val saved = checkNotNull(db.saveEditorEntry(parent, emptyList(), listOf(ref.copy(progress = 7)), revision))
            assertEquals(ref.id, saved.references.single().id)
            val result = db.applyAniListPull(listOf(AniListPullSelection(proposal, takeStatus = true)))
            assertEquals(1, result.updatedFields)
            assertEquals(0, result.staleFields)
            ref.id
        }
        open().use { db ->
            val saved = db.referenceDao().getByEntryId(1).single()
            assertEquals(originalId, saved.id)
            assertEquals(7, saved.progress)
            assertEquals(Status.Completed.id, saved.status)
        }
    }

    @Test
    fun staleEditorDraftCannotOverwriteAPullOrWriteAnyDraftMetadata() = withDatabase { open ->
        val parent = AnimeEntryEntity(id = 1, animeName = "My group", description = "Original description")
        val pulled = open().use { db ->
            db.saveEntry(parent, emptyList(), listOf(season("101", progress = 4)))
            val draftRevision = db.getDao().trackingRevision(progressKey(1, null))
            val draftReference = db.referenceDao().getByEntryId(1).single()
            val proposal = db.previewAniListPull(snapshot(101)).changes.single()
            assertEquals(2, db.applyAniListPull(listOf(AniListPullSelection(proposal, takeProgress = true, takeStatus = true))).updatedFields)
            val draftTag = TagEntity(id = 7, name = "Draft tag", color = "#000000", type = TagType.GENRE)
            assertNull(db.saveEditorEntry(parent.copy(description = "Draft description", genreTagIds = listOf(7)),
                listOf(draftTag), listOf(draftReference), draftRevision))
            draftReference.copy(progress = 0, status = Status.Completed.id)
        }
        open().use { db ->
            assertEquals(parent, db.getDao().getById(1))
            assertEquals(listOf(pulled), db.referenceDao().getByEntryId(1))
            assertTrue(db.tagDao().getAllTags().isEmpty())
        }
    }

    @Test
    fun persistsOnlySelectedFieldOnLinkedSeasonAcrossReopen() = withDatabase { open ->
        val parent = AnimeEntryEntity(id = 1, animeName = "My group", description = "My description", rating = 5f,
            episodesProgress = 19, episodesTotal = 30, rewatches = 2, coverArtSource = "local cover", genreTagIds = listOf(7))
        val tag = TagEntity(id = 7, name = "My tag", color = "#000000", type = TagType.GENRE)
        val manual = season("", progress = 5, order = 0)
        val linked = season("101", progress = 4, order = 1).copy(isPriority = true, total = 12)
        val manga = AnimeEntryEntity(id = 2, animeName = "Manga", type = EntryType.Manga.id)
        val before = open().use { db ->
            db.saveEntry(parent, listOf(tag), listOf(manual, linked))
            db.saveEntry(manga, emptyList(), listOf(season("101", progress = 7)))
            val pull = db.previewAniListPull(snapshot(101)).changes.single()
            val priorReferences = db.referenceDao().getByEntryId(1)
            assertTrue(pull.progress!!.conflict && pull.status!!.conflict)
            assertEquals(0, db.applyAniListPull(listOf(AniListPullSelection(pull))).updatedFields)
            assertEquals(1, db.applyAniListPull(listOf(AniListPullSelection(pull, takeProgress = true))).updatedFields)
            priorReferences
        }
        open().use { db ->
            val saved = db.readLibrarySnapshot()
            assertEquals(listOf(parent, manga), saved.entries.sortedBy { it.id })
            assertEquals(listOf(tag), saved.tags)
            assertEquals(before.first(), saved.references.getValue(1).first())
            val applied = saved.references.getValue(1).last()
            assertEquals(before.last().copy(progress = 0), applied)
            assertEquals(7, saved.references.getValue(2).single().progress)
        }
    }

    @Test
    fun refusesStaleReplacedRelinkedDuplicatedAndRetypedSeasons() = withDatabase { open ->
        open().use { db ->
            for (id in 101..104) db.saveEntry(AnimeEntryEntity(id = id), emptyList(), listOf(season("$id", entryId = id)))
            val proposed = db.previewAniListPull(snapshot(101, 102, 103, 104)).changes.map {
                AniListPullSelection(it, takeProgress = true, takeStatus = true)
            }
            // Replacement at the same position with identical payload is still a different persisted reference.
            db.saveEntry(AnimeEntryEntity(id = 101), emptyList(), listOf(season("101", entryId = 101)))
            val relink = db.referenceDao().getByEntryId(102).single()
            db.referenceDao().insertAll(listOf(relink.copy(anilistId = "999")))
            db.saveEntry(AnimeEntryEntity(id = 105), emptyList(), listOf(season("0103", entryId = 105)))
            db.getDao().upsert(AnimeEntryEntity(id = 104, type = EntryType.Manga.id))
            val result = db.applyAniListPull(proposed)
            assertEquals(0, result.updatedFields)
            assertEquals(8, result.staleFields)
        }
        open().use { db ->
            for (id in 101..105) {
                val persisted = db.referenceDao().getByEntryId(id).single()
                assertEquals(null, persisted.progress)
                assertEquals(Status.Watching.id, persisted.status)
            }
        }
    }

    @Test
    fun rechecksEachSelectedValueAndPreservesConcurrentLocalEdits() = withDatabase { open ->
        open().use { db ->
            db.saveEntry(AnimeEntryEntity(id = 1), emptyList(), listOf(season("101", progress = 2)))
            val proposed = db.previewAniListPull(snapshot(101)).changes.single()
            val ref = db.referenceDao().getByEntryId(1).single()
            db.referenceDao().insertAll(listOf(ref.copy(progress = 8, note = "New local note")))
            val result = db.applyAniListPull(listOf(AniListPullSelection(proposed, takeProgress = true, takeStatus = true)))
            assertEquals(1, result.staleFields)
            assertEquals(1, result.updatedFields)
        }
        open().use { db ->
            val ref = db.referenceDao().getByEntryId(1).single()
            assertEquals(8, ref.progress)
            assertEquals("New local note", ref.note)
            assertEquals(Status.Completed.id, ref.status)
        }
    }

    @Test
    fun quickProgressAndUndoStaleOnlyTheReviewedProgressField() = withDatabase { open ->
        val proposed = open().use { db ->
            db.saveEntry(AnimeEntryEntity(id = 1), emptyList(), listOf(season("101", progress = 4)))
            val preview = db.previewAniListPull(snapshot(101)).changes.single()
            val dao = db.getDao()
            val expected = checkNotNull(dao.trackingRevision(progressKey(1, null)))
            val change = checkNotNull(dao.incrementProgress(1, preview.season.id, expected))
            assertTrue(db.getDao().undoProgress(change))
            preview
        }
        open().use { db ->
            val result = db.applyAniListPull(listOf(AniListPullSelection(proposed, takeProgress = true, takeStatus = true)))
            assertEquals(1, result.staleFields)
            assertEquals(1, result.updatedFields)
        }
        open().use { db ->
            val saved = db.referenceDao().getByEntryId(1).single()
            assertEquals(4, saved.progress)
            assertEquals(Status.Completed.id, saved.status)
        }
    }

    @Test
    fun statusChangedAwayAndBackStalesOnlyTheReviewedStatusField() = withDatabase { open ->
        val proposed = open().use { db ->
            db.saveEntry(AnimeEntryEntity(id = 1), emptyList(), listOf(season("101", progress = 4)))
            val preview = db.previewAniListPull(snapshot(101)).changes.single()
            val ref = db.referenceDao().getByEntryId(1).single()
            db.referenceDao().insertAll(listOf(ref.copy(status = null)))
            db.referenceDao().insertAll(listOf(ref))
            preview
        }
        open().use { db ->
            val result = db.applyAniListPull(listOf(AniListPullSelection(proposed, takeProgress = true, takeStatus = true)))
            assertEquals(1, result.staleFields)
            assertEquals(1, result.updatedFields)
            val saved = db.referenceDao().getByEntryId(1).single()
            assertEquals(0, saved.progress)
            assertEquals(Status.Watching.id, saved.status)
        }
    }

    private fun withDatabase(test: suspend (() -> AppDatabase) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("anibeaver-pull-").toFile()
        try {
            test { getRoomDatabase(Room.databaseBuilder<AppDatabase>(name = directory.resolve("library.db").absolutePath)) }
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun <T> AppDatabase.use(block: suspend (AppDatabase) -> T): T = try {
        block(this)
    } finally {
        close()
    }

    private fun season(link: String, progress: Int? = null, order: Int = 0, entryId: Int = 1) =
        ReferenceEntity(entryId = entryId, note = "My season", name = "My title", anilistId = link, orderIndex = order,
            progress = progress, status = Status.Watching.id)

    private fun snapshot(vararg mediaIds: Int) = AniListWatchlistSnapshot(AniListWatchlistAccount(7, "fixture"), mediaIds.map {
        AniListWatchlistEntry(it + 100, it, "Remote title", 2001, 24, 0, "COMPLETED")
    })
}

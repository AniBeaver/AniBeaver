package org.anibeaver.anibeaver.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity

internal data class SavedEditorEntry(val id: Int, val revision: String, val references: List<ReferenceEntity>)

/** Returns null on a stale, deleted, or replaced entry; check before writing any draft data. */
internal suspend fun AppDatabase.saveEditorEntry(
    entry: AnimeEntryEntity,
    tags: List<TagEntity>,
    references: List<ReferenceEntity>,
    expectedRevision: String?,
): SavedEditorEntry? = useWriterConnection { writer ->
    writer.immediateTransaction {
        if (entry.id != 0 && (expectedRevision == null ||
                getDao().trackingRevision(progressKey(entry.id, null)) != expectedRevision)) {
            return@immediateTransaction null
        }
        val id = writeEntry(entry, tags, references)
        SavedEditorEntry(
            id,
            checkNotNull(getDao().trackingRevision(progressKey(id, null))),
            referenceDao().getByEntryId(id),
        )
    }
}

/** Unconditional writes for fixtures; existing-entry drafts must use [saveEditorEntry]. */
internal suspend fun AppDatabase.saveEntry(
    entry: AnimeEntryEntity,
    tags: List<TagEntity>,
    references: List<ReferenceEntity>,
): Int = useWriterConnection { writer ->
    writer.immediateTransaction { writeEntry(entry, tags, references) }
}

private suspend fun AppDatabase.writeEntry(
    entry: AnimeEntryEntity,
    tags: List<TagEntity>,
    references: List<ReferenceEntity>,
): Int {
    val tagDao = tagDao()
    tagDao.upsertTags(tags)
    val insertedId = getDao().upsert(entry)
    val id = if (entry.id == 0) insertedId.toInt() else entry.id
    val tagIds = (entry.studioTagIds + entry.authorTagIds + entry.genreTagIds).distinct()
    tagDao.clearEntryTags(id)
    tagDao.upsertEntryTags(tagIds.map { EntryTagEntity(id, it) })
    val referenceDao = referenceDao()
    val stored = referenceDao.getByEntryId(id).associateBy { it.id }
    val retainedIds = references.map { it.id }.filter { it != 0L }.toSet()
    require(references.count { it.id != 0L } == retainedIds.size && retainedIds.all { it in stored }) {
        "Each existing reference must belong to the edited entry and appear only once"
    }
    referenceDao.deleteAll(stored.values.filter { it.id !in retainedIds })
    val normalized = references.map { it.copy(entryId = id) }
    referenceDao.updateAll(normalized.filter { it.id != 0L && it != stored[it.id] })
    referenceDao.insertAll(normalized.filter { it.id == 0L })
    return id
}

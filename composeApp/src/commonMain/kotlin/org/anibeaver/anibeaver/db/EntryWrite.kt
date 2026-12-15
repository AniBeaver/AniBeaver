package org.anibeaver.anibeaver.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity

internal suspend fun AppDatabase.saveEntry(
    entry: AnimeEntryEntity,
    tags: List<TagEntity>,
    references: List<ReferenceEntity>,
): Int = useWriterConnection { writer ->
    writer.immediateTransaction {
        val tagDao = tagDao()
        tagDao.upsertTags(tags)
        val insertedId = getDao().upsert(entry)
        val id = if (entry.id == 0) insertedId.toInt() else entry.id
        val tagIds = (entry.studioTagIds + entry.authorTagIds + entry.genreTagIds).distinct()
        tagDao.clearEntryTags(id)
        tagDao.upsertEntryTags(tagIds.map { EntryTagEntity(id, it) })
        val referenceDao = referenceDao()
        referenceDao.deleteByEntryId(id)
        referenceDao.insertAll(references.map { it.copy(entryId = id) })
        id
    }
}

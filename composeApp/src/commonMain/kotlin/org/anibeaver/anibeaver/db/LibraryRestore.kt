package org.anibeaver.anibeaver.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.ExportData
import org.anibeaver.anibeaver.db.entities.EntryTagEntity

internal suspend fun AppDatabase.restoreLibrary(backup: ExportData) {
    val tags = ExportController.convertTagsFromExportData(backup.tags)
    val (entries, referencesByEntry) = ExportController.convertFromExportData(backup)

    useWriterConnection { writer ->
        writer.immediateTransaction {
            getDao().deleteAll()
            tagDao().upsertTags(tags)
            for (entry in entries) {
                getDao().upsert(entry)
                val tagIds = (entry.genreTagIds + entry.studioTagIds + entry.authorTagIds).distinct()
                tagDao().upsertEntryTags(tagIds.map { EntryTagEntity(entry.id, it) })
                referenceDao().insertAll(referencesByEntry[entry.id].orEmpty())
            }
        }
    }
}
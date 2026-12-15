package org.anibeaver.anibeaver.db

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.sync.AniListImportRow
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity

internal suspend fun AppDatabase.previewAniListImport(rows: List<AniListImportRow>): List<AniListImportRow> =
    useReaderConnection { reader -> reader.deferredTransaction { missingAnime(rows) } }

internal suspend fun AppDatabase.appendAniListAnime(rows: List<AniListImportRow>): Int =
    useWriterConnection { writer -> writer.immediateTransaction {
        val missing = missingAnime(rows)
        for (row in missing) {
            val status = importedStatus(row.status)
            val total = row.total?.takeIf { it > 0 }
            val progress = row.progress?.takeIf { it >= 0 }
            val entryId = getDao().upsert(AnimeEntryEntity(
                animeName = row.title.trim(), releaseYear = row.year?.takeIf { it > 0 }?.toString().orEmpty(),
                status = status?.id ?: Status.Planning.id, episodesProgress = progress ?: 0,
                episodesTotal = total ?: 0, type = EntryType.Anime.id,
            )).toInt()
            referenceDao().insertAll(listOf(ReferenceEntity(
                entryId = entryId, note = "Season", anilistId = row.mediaId.toString(), name = row.title.trim(),
                orderIndex = 0, isPriority = true, progress = progress, total = total, status = status?.id,
            )))
        }
        missing.size
    } }

private suspend fun AppDatabase.missingAnime(rows: List<AniListImportRow>): List<AniListImportRow> {
    val linked = referenceDao().getAniListIdsForType(EntryType.Anime.id).mapNotNull(String::toIntOrNull).toSet()
    return rows.filter { it.mediaId > 0 && it.title.isNotBlank() && it.mediaId !in linked }
        .groupBy { it.mediaId }.values.mapNotNull { matches -> matches.distinct().singleOrNull() }
}

private fun importedStatus(status: String?): Status? = when (status) {
    "CURRENT" -> Status.Watching
    "COMPLETED" -> Status.Completed
    "PAUSED" -> Status.Paused
    "DROPPED" -> Status.Dropped
    "PLANNING" -> Status.Planning
    else -> null
}

package org.anibeaver.anibeaver.db

import androidx.room.TransactionScope
import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.sync.AniListPullPlan
import org.anibeaver.anibeaver.core.sync.AniListSeasonPull
import org.anibeaver.anibeaver.core.sync.AniListWatchlistSnapshot
import org.anibeaver.anibeaver.core.sync.LinkedAnimeSeason
import org.anibeaver.anibeaver.core.sync.planAniListPull
import org.anibeaver.anibeaver.db.entities.ReferenceEntity

internal data class AniListPullSelection(
    val proposal: AniListSeasonPull,
    val takeProgress: Boolean = false,
    val takeStatus: Boolean = false,
)

internal data class AniListPullResult(
    val updatedFields: Int,
    val staleFields: Int,
    val updatedReferences: Map<Int, List<ReferenceEntity>>,
)

internal suspend fun AppDatabase.previewAniListPull(snapshot: AniListWatchlistSnapshot): AniListPullPlan =
    useReaderConnection { reader -> reader.deferredTransaction { planAniListPull(animeSeasons(), snapshot) } }

internal suspend fun AppDatabase.applyAniListPull(selections: List<AniListPullSelection>): AniListPullResult =
    useWriterConnection { writer -> writer.immediateTransaction {
        val currentByMediaId = animeSeasons().groupBy { it.mediaId }
        var updated = 0
        var stale = 0
        val changedEntries = mutableSetOf<Int>()
        for ((proposal, takeProgress, takeStatus) in selections.distinctBy { it.proposal.season.id }) {
            val progress = proposal.progress?.takeIf { takeProgress }
            val status = proposal.status?.takeIf { takeStatus }
            val expected = proposal.season
            val current = expected.mediaId?.let { currentByMediaId[it]?.singleOrNull() }
                ?.takeIf { it.id == expected.id && it.entryId == expected.entryId && it.link == expected.link }
            if (progress != null) {
                if (current != null && current.progress == expected.progress &&
                    current.progressRevision != null && current.progressRevision == expected.progressRevision) {
                    updateSeasonField(current.id, progress.aniList, status = false)
                    updated++
                    changedEntries += current.entryId
                } else stale++
            }
            if (status != null) {
                if (current != null && current.statusId == expected.statusId &&
                    current.statusRevision != null && current.statusRevision == expected.statusRevision) {
                    updateSeasonField(current.id, status.aniList.id, status = true)
                    updated++
                    changedEntries += current.entryId
                } else stale++
            }
        }
        AniListPullResult(updated, stale, changedEntries.associateWith { referenceDao().getByEntryId(it) })
    } }

// Read identities and links in the same Room transaction as the preview or write; normalize IDs
// for duplicate detection, but use the original link string as part of the stale-preview check.
private suspend fun TransactionScope<*>.updateSeasonField(id: Long, value: Int, status: Boolean) {
    val column = if (status) "status" else "progress"
    usePrepared("UPDATE ReferenceEntity SET $column = ? WHERE id = ?") { statement ->
        statement.bindLong(1, value.toLong())
        statement.bindLong(2, id)
        statement.step()
    }
}

private suspend fun AppDatabase.animeSeasons(): List<LinkedAnimeSeason> =
    getDao().getAll().filter { it.type == EntryType.Anime.id }.flatMap { entry ->
        referenceDao().getByEntryId(entry.id).mapNotNull { ref ->
            val seasonName = ref.name.ifBlank { ref.note }.ifBlank { "Season ${ref.orderIndex + 1}" }
            if (ref.anilistId.toIntOrNull()?.takeIf { it > 0 } == null) return@mapNotNull null
            LinkedAnimeSeason(ref.id, entry.id, ref.anilistId, "${entry.animeName} · $seasonName", ref.progress, ref.status,
                getDao().trackingRevision("progress:${ref.id}"), getDao().trackingRevision("status:${ref.id}"))
        }
    }

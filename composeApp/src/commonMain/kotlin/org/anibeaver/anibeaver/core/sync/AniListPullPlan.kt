package org.anibeaver.anibeaver.core.sync

import org.anibeaver.anibeaver.core.datastructures.Status

internal data class LinkedAnimeSeason(
    val id: Long,
    val entryId: Int,
    val link: String,
    val label: String,
    val progress: Int?,
    val statusId: Int?,
    val progressRevision: String? = null,
    val statusRevision: String? = null,
) {
    val mediaId: Int? get() = link.toIntOrNull()?.takeIf { it > 0 }
}

internal data class AniListPullField<T>(val local: T?, val aniList: T) {
    val conflict: Boolean get() = local != null
}

internal data class AniListSeasonPull(
    val season: LinkedAnimeSeason,
    val progress: AniListPullField<Int>?,
    val status: AniListPullField<Status>?,
)

internal data class AniListPullPlan(
    val changes: List<AniListSeasonPull>,
    val duplicateLocalIds: Set<Int>,
    val duplicateRemoteIds: Set<Int>,
)

internal fun planAniListPull(seasons: List<LinkedAnimeSeason>, snapshot: AniListWatchlistSnapshot): AniListPullPlan {
    val localById = seasons.mapNotNull { season -> season.mediaId?.let { it to season } }.groupBy({ it.first }, { it.second })
    val remoteById = snapshot.entries.groupBy { it.mediaId }
    val changes = localById.mapNotNull { (mediaId, matches) ->
        val season = matches.singleOrNull() ?: return@mapNotNull null
        val remote = remoteById[mediaId]?.singleOrNull() ?: return@mapNotNull null
        val progress = pullField(season.progress, remote.progress?.takeIf { it >= 0 })
        val localStatus = season.statusId?.let(Status::fromId)
        val status = if (season.statusId == null || localStatus != null) pullField(localStatus, remote.status.toLocalStatus()) else null
        if (progress == null && status == null) null else AniListSeasonPull(season, progress, status)
    }
    return AniListPullPlan(changes, localById.filterValues { it.size > 1 }.keys, remoteById.filterValues { it.size > 1 }.keys)
}

private fun <T> pullField(local: T?, remote: T?): AniListPullField<T>? =
    remote?.takeIf { it != local }?.let { AniListPullField(local, it) }

private fun String?.toLocalStatus(): Status? = when (this) {
    "CURRENT" -> Status.Watching
    "COMPLETED" -> Status.Completed
    "PAUSED" -> Status.Paused
    "DROPPED" -> Status.Dropped
    "PLANNING" -> Status.Planning
    else -> null
}

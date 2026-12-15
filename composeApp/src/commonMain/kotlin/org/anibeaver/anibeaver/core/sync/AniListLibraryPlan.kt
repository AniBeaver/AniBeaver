package org.anibeaver.anibeaver.core.sync

internal data class AniListRows(val importRows: List<AniListImportRow>, val ambiguousMediaIds: List<Int>)

internal fun inspectAniListRows(snapshot: AniListWatchlistSnapshot): AniListRows {
    val byMedia = snapshot.entries.groupBy { it.mediaId }
    val rows = byMedia.values.mapNotNull { matches ->
        val row = matches.singleOrNull() ?: return@mapNotNull null
        val title = row.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        AniListImportRow(row.mediaId, title, row.year, row.total, row.progress, row.status)
    }
    return AniListRows(rows, byMedia.filterValues { it.size > 1 }.keys.sorted())
}

internal data class Publication(
    val part: LocalPart,
    val remote: AniListWatchlistEntry?,
    val progress: Int?,
    val status: String?,
    val conflict: Boolean,
)

internal fun planPublications(parts: List<LocalPart>, snapshot: AniListWatchlistSnapshot): List<Publication> {
    val remoteById = snapshot.entries.groupBy { it.mediaId }
    return parts.groupBy { it.key }.values.flatMap { matches ->
        val part = matches.singleOrNull() ?: return@flatMap emptyList()
        val key = part.key?.takeIf { it.kind == MediaKind.ANIME } ?: return@flatMap emptyList()
        val candidates = remoteById[key.id].orEmpty()
        if (candidates.size > 1) return@flatMap emptyList()
        val remote = candidates.singleOrNull()
        val progress = part.progress?.takeIf { it >= 0 && it != remote?.progress }
        val status = part.status?.takeIf { it != remote?.status && remote?.status != "REPEATING" }
        if (remote == null) {
            return@flatMap if (status == null) emptyList() else listOf(Publication(part, null, progress, status, false))
        }
        buildList {
            if (progress != null) add(Publication(part, remote, progress, null, remote.progress != null))
            if (status != null) add(Publication(part, remote, null, status, remote.status != null))
        }
    }
}

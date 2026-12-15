package org.anibeaver.anibeaver.core.sync

internal enum class MediaKind { ANIME, MANGA }
internal data class MediaKey(val kind: MediaKind, val id: Int) {
    init { require(id > 0) }
}
internal data class LocalPart(val label: String, val key: MediaKey?, val progress: Int?, val status: String?)
internal data class RemotePart(val key: MediaKey, val progress: Int?, val status: String?)
internal enum class SyncAction { UNCHANGED, PUSH, PULL, CONFLICT, SKIP }
internal data class FieldPreview<T>(val local: T?, val remote: T?, val action: SyncAction)
internal data class PartPreview(
    val local: LocalPart,
    val progress: FieldPreview<Int>? = null,
    val status: FieldPreview<String>? = null,
    val skipped: String? = null,
)

internal fun <T> decideField(baseline: T?, local: T?, remote: T?): FieldPreview<T> {
    val action = when {
        local == remote -> SyncAction.UNCHANGED
        remote == null -> SyncAction.SKIP
        local == null -> if (baseline == null) SyncAction.PULL else SyncAction.SKIP
        baseline == null -> SyncAction.CONFLICT
        local == baseline -> SyncAction.PULL
        remote == baseline -> SyncAction.PUSH
        else -> SyncAction.CONFLICT
    }
    return FieldPreview(local, remote, action)
}

private val supportedStatuses = setOf("CURRENT", "COMPLETED", "PAUSED", "DROPPED", "PLANNING")

internal fun previewWatchlist(local: List<LocalPart>, remote: List<RemotePart>, baseline: Map<MediaKey, RemotePart> = emptyMap()): List<PartPreview> {
    val localCounts = local.mapNotNull { it.key }.groupingBy { it }.eachCount()
    val remoteByKey = remote.groupBy { it.key }
    return local.map { part ->
        val key = part.key ?: return@map PartPreview(part, skipped = "Not linked")
        if (localCounts.getValue(key) > 1) return@map PartPreview(part, skipped = "Duplicate local link")
        val candidates = remoteByKey[key].orEmpty()
        if (candidates.size != 1) return@map PartPreview(part, skipped = if (candidates.isEmpty()) "Not on remote list" else "Duplicate remote item")
        val current = candidates.single()
        val previous = baseline[key]?.takeIf { it.key == key }
        val progress = if (part.progress?.let { it < 0 } == true || current.progress?.let { it < 0 } == true) {
            FieldPreview(part.progress, current.progress, SyncAction.SKIP)
        } else decideField(previous?.progress, part.progress, current.progress)
        val status = if (listOfNotNull(part.status, current.status).any { it !in supportedStatuses }) {
            FieldPreview(part.status, current.status, SyncAction.SKIP)
        } else decideField(previous?.status, part.status, current.status)
        PartPreview(part, progress, status)
    }
}

package org.anibeaver.anibeaver.ui

import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.Status

internal fun completedTrackingProgress(progress: Int?, total: Int?): Int? =
    if (total != null && total > 0 && (progress == null || progress < total)) total else progress

/** Reclassify edited counts only; never rewrite legacy status just for opening the editor. */
internal fun editedCountStatus(status: Status?, progress: Int?, total: Int?): Status? = when {
    total == null || total <= 0 -> status
    (progress ?: 0) >= total -> Status.Completed
    status == Status.Completed -> Status.Watching
    else -> status
}

internal data class CountTracking(val progress: Int?, val total: Int?, val status: Status?)

internal class CountTrackingEdit {
    private var baseline: CountTracking? = null
    private var lastApplied: CountTracking? = null

    fun update(before: CountTracking, progress: Int?, total: Int?): Status? {
        // The next keystroke must not use the previous keystroke's inferred status as intent.
        // Count/status changes from outside this sequence (e.g. catalog totals) establish a new baseline.
        val original = baseline?.takeIf { lastApplied == before } ?: before
        val status = if (progress == original.progress && total == original.total) original.status
        else editedCountStatus(original.status, progress, total)
        baseline = original
        lastApplied = CountTracking(progress, total, status)
        return status
    }

    fun reset() {
        baseline = null
        lastApplied = null
    }
}

private fun Reference.statusForParent(): Status? = status ?: when {
    editedCountStatus(null, progress, total) == Status.Completed -> Status.Completed
    (progress ?: 0) > 0 -> Status.Watching
    alId.isBlank() || (progress == 0 && total != null && total > 0) -> Status.Planning
    else -> null // A catalog total alone is not personal tracking; zero with an unknown total is ambiguous.
}

internal fun seasonDerivedStatus(references: List<Reference>, forManga: Boolean): Status? {
    if (forManga || references.isEmpty()) return null
    // Even when a local edit triggers derivation, an untracked row is not evidence of completion.
    val statuses = references.map(Reference::statusForParent)
    return when {
        statuses.all { it == Status.Completed } -> Status.Completed
        statuses.any { it == Status.Watching || it == Status.Completed } -> Status.Watching
        else -> statuses.distinct().singleOrNull() // Use an inactive status only when all seasons agree.
    }
}

private fun Reference.hasLocalTrackingInput(): Boolean =
    alId.isBlank() || progress != null || status != null

internal fun seasonTrackingChanged(before: List<Reference>, after: List<Reference>): Boolean {
    // A linked row with only catalog data cannot trigger reclassification, regardless of its total.
    val trackedBefore = before.filter(Reference::hasLocalTrackingInput)
    val trackedAfter = after.filter(Reference::hasLocalTrackingInput)
    if (trackedBefore.size != trackedAfter.size) return true
    val previousByKey = trackedBefore.associateBy(Reference::editorKey)
    return trackedAfter.any { season ->
        val previous = previousByKey[season.editorKey] ?: return@any true
        previous.progress != season.progress || previous.total != season.total || previous.status != season.status ||
            previous.statusForParent() != season.statusForParent()
    }
}

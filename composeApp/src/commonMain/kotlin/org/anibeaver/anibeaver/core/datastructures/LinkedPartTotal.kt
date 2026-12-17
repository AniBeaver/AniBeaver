package org.anibeaver.anibeaver.core.datastructures

import org.anibeaver.anibeaver.core.AutofillController.idIsValid

internal data class PartLink(
    val editorKey: String,
    val persistedId: Long,
    val exactLink: String,
    val revision: Int,
) {
    val mediaId: Int? get() = exactLink.takeIf(::idIsValid)?.toInt()
}

internal val Reference.partLink: PartLink
    get() = PartLink(editorKey, persistedId, alId, linkRevision)

internal data class LinkedPartTotal(
    val link: PartLink,
    val previousTotal: Int?,
    val progress: Int?,
    val total: Int,
)

// Numeric aliases count as duplicates, but only the exact reviewed link is eligible for a write.
internal fun List<Reference>.uniquePartLinks(): Set<PartLink> {
    val mediaCounts = groupingBy { it.partLink.mediaId }.eachCount()
    val draftCounts = groupingBy { it.editorKey }.eachCount()
    val storedCounts = groupingBy { it.persistedId }.eachCount()
    return mapNotNullTo(mutableSetOf()) { row ->
        row.partLink.takeIf {
            it.mediaId != null && mediaCounts[it.mediaId] == 1 && draftCounts[it.editorKey] == 1 &&
                (it.persistedId == 0L || storedCounts[it.persistedId] == 1)
        }
    }
}

internal fun List<Reference>.applyLinkedPartTotals(selected: Set<LinkedPartTotal>): List<Reference> {
    if (selected.isEmpty()) return this
    val uniqueLinks = uniquePartLinks()
    val choices = selected.groupBy { it.link }
    return map { row ->
        val link = row.partLink
        val choice = choices[link]?.singleOrNull()
        if (link in uniqueLinks && choice != null && row.total == choice.previousTotal && row.progress == choice.progress &&
            choice.total > 0 && choice.total >= (row.progress ?: 0)
        ) row.copy(total = choice.total) else row
    }
}

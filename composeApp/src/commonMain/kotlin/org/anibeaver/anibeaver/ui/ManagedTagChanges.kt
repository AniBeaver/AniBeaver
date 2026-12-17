package org.anibeaver.anibeaver.ui

import androidx.room.TransactionScope
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.Entry
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.db.daos.TagDao
import org.anibeaver.anibeaver.db.entities.TagEntity

internal enum class ManagedTagWriteResult { Applied, TagChanged, UsageChanged, Failed }

/** Identity from the rendered catalog, not looked up when the write eventually runs. */
internal class ManagedTagTarget(val tag: Tag, val restoreRevision: String?) {
    fun isCurrent() = TagsController.restoreRevision == restoreRevision &&
        TagsController.tags.firstOrNull { it.id == tag.id } === tag
}

internal sealed interface ManagedTagChange {
    val target: ManagedTagTarget
    val original: Tag get() = target.tag

    data class Edit(override val target: ManagedTagTarget, val updated: Tag) : ManagedTagChange
    data class Delete(override val target: ManagedTagTarget, val confirmedEntries: Set<Int>) : ManagedTagChange
}

// In production these cached IDs are loaded from the live Room junction. Count across all media
// and tolerate legacy memberships appearing in more than one list for the same entry.
internal fun managedTagUsages(entries: List<Entry>): Map<Int, Set<Int>> {
    val usage = mutableMapOf<Int, MutableSet<Int>>()
    for (entry in entries) {
        val data = entry.entryData
        for (ids in listOf(data.genreIds, data.studioIds, data.authorIds, data.tagIds)) {
            for (id in ids) usage.getOrPut(id) { mutableSetOf() }.add(entry.id)
        }
    }
    return usage
}

/** The caller holds the library lock and a Room writer transaction through this check and write. */
internal suspend fun TransactionScope<*>.applyManagedTagChange(dao: TagDao, change: ManagedTagChange): ManagedTagWriteResult {
    val original = change.original
    val expected = if (TagsController.isCacheOnly(original.id)) null
        else TagEntity(original.id, original.name, original.color, original.type)
    val persisted = dao.getTagById(original.id)
    if (persisted != expected) return ManagedTagWriteResult.TagChanged

    when (change) {
        is ManagedTagChange.Edit -> {
            val updated = change.updated
            if (persisted == null) {
                // Preserve the existing behavior for editor-created tags still only in the catalog cache.
                dao.insertTag(TagEntity(original.id, updated.name, updated.color, updated.type))
            } else {
                check(dao.updateTagDetails(original.id, updated.name, updated.color, updated.type) == 1)
            }
        }
        is ManagedTagChange.Delete -> {
            val entries = usePrepared("SELECT entryId FROM EntryTagEntity WHERE tagId = ?") { query ->
                query.bindLong(1, original.id.toLong())
                buildSet { while (query.step()) add(query.getLong(0).toInt()) }
            }
            if (entries != change.confirmedEntries) return ManagedTagWriteResult.UsageChanged
            dao.deleteTagById(original.id)
        }
    }
    return ManagedTagWriteResult.Applied
}

internal fun ManagedTagChange.publish() {
    val id = original.id
    when (this) {
        is ManagedTagChange.Edit -> {
            TagsController.markPersisted(id)
            TagsController.updateTag(id, updated.name, updated.color, updated.type)
            if (original.type != updated.type) EntriesController.applyTagMembershipChange(id, updated.type)
        }
        is ManagedTagChange.Delete -> {
            TagsController.removeTagById(id)
            EntriesController.applyTagMembershipChange(id, null)
        }
    }
}

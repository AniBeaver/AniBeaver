package org.anibeaver.anibeaver.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.core.datastructures.TagType

internal class TagIdExhaustedException : IllegalStateException("Tag ID space exhausted.")

object TagsController {
    private var nextId = 1L
    private val _tags = mutableStateListOf<Tag>()
    val tags: SnapshotStateList<Tag> get() = _tags
    private val cacheOnlyIds = mutableSetOf<Int>()
    internal var restoreRevision by mutableStateOf<String?>(null)
        private set

    internal fun isCacheOnly(id: Int): Boolean = id in cacheOnlyIds

    internal fun markPersisted(id: Int) {
        cacheOnlyIds.remove(id)
    }

    internal fun replaceWithPersisted(tags: List<Tag>, revision: String?) {
        clear()
        addAllTags(tags)
        restoreRevision = revision
    }

    init {
        // Tags are loaded from the database via AppViewModel.loadTags()
    }

    private fun debugPrint() {
        //println("[TagsController] Current tag ids: " + _tags.map { it.id })
    }

    fun getTagIdByNameAndType(name: String, type: TagType): Int {
        return _tags.find { it.name == name && it.type == type }?.id ?: -1
    }

    internal fun reserveId(afterId: Long = 0): Int {
        if (afterId >= Int.MAX_VALUE || nextId > Int.MAX_VALUE) throw TagIdExhaustedException()
        nextId = maxOf(nextId, afterId + 1)
        return (nextId++).toInt()
    }

    fun addTag(name: String, color: String, type: TagType, idOverride: Int? = null): Int {
        val assignedId = idOverride ?: reserveId()
        if (idOverride != null) {
            nextId = maxOf(nextId, idOverride.toLong() + 1)
        } else {
            cacheOnlyIds.add(assignedId)
        }
        val tag = Tag(name, color, type, assignedId)
        _tags.add(tag)
        debugPrint()
        return tag.id
    }

    fun addAllTags(tags: Collection<Tag>) {
        tags.forEach { tag ->
            if (_tags.any { it.id == tag.id }) return@forEach
            _tags.add(tag)
            nextId = maxOf(nextId, tag.id.toLong() + 1)
        }
    }

    fun safeCreateByName(name: String, color: String, type: TagType): Int {
        val existing = _tags.firstOrNull { it.name.equals(name, ignoreCase = true) && it.type == type }
        return existing?.id ?: addTag(name, color, type)
    }

    fun removeTagById(id: Int) {
        cacheOnlyIds.remove(id)
        _tags.removeAll { it.id == id }
        debugPrint()
    }

    fun clear() {
        cacheOnlyIds.clear()
        _tags.clear()
        nextId = 1L
        restoreRevision = null
    }

    fun updateTag(id: Int, name: String, color: String, type: TagType) {
        val index = _tags.indexOfFirst { it.id == id }
        if (index != -1) {
            _tags[index] = Tag(name, color, type, id)
            debugPrint()
        }
    }
}
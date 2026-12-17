package org.anibeaver.anibeaver.db

import androidx.room.RoomRawQuery
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.daos.TagDao
import org.anibeaver.anibeaver.db.entities.TagEntity

internal suspend fun createStandaloneTag(dao: TagDao, name: String, color: String, type: TagType): Tag {
    val sequence = dao.readTagIdSequence(RoomRawQuery("SELECT seq FROM sqlite_sequence WHERE name = 'TagEntity'"))
    val id = TagsController.reserveId(sequence ?: 0)
    dao.insertTag(TagEntity(id, name, color, type))
    return Tag(name, color, type, id).also { TagsController.addAllTags(listOf(it)) }
}

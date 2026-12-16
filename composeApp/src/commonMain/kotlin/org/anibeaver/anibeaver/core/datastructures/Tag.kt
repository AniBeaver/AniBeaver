package org.anibeaver.anibeaver.core.datastructures

import org.anibeaver.anibeaver.core.TagsController

enum class TagType {
    GENRE,
    STUDIO,
    AUTHOR
}

data class Tag(
    val name: String,
    val color: String,
    val type: TagType,
    val id: Int
) {
    companion object {
        fun getTypeById(id: Int): TagType? = TagsController.tags.firstOrNull { it.id == id }?.type
    }
}

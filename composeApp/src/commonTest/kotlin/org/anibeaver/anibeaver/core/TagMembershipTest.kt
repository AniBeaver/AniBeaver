package org.anibeaver.anibeaver.core

import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.core.datastructures.withTagMembership
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TagMembershipTest {
    @Test
    fun retypingMovesTagIntoExactlyOneCategoryAndDeletionRemovesIt() {
        val draft = EntryData(title = "Fixture", genreIds = listOf(5, 10), tagIds = listOf(5), episodesProgress = 4)
        val retyped = draft.withTagMembership(5, TagType.STUDIO)
        assertEquals(listOf(10), retyped.genreIds)
        assertEquals(emptyList(), retyped.tagIds)
        assertEquals(listOf(5), retyped.studioIds)
        assertEquals(draft.copy(tagIds = emptyList(), genreIds = listOf(10)), retyped.withTagMembership(5, null))
    }

    @Test
    fun tagTypeLookupTracksRetypeAndDelete() {
        TagsController.clear()
        try {
            val id = TagsController.addTag("Fixture", "#ffffff", TagType.GENRE)
            assertEquals(TagType.GENRE, Tag.getTypeById(id))
            TagsController.updateTag(id, "Fixture", "#ffffff", TagType.STUDIO)
            assertEquals(TagType.STUDIO, Tag.getTypeById(id))
            TagsController.removeTagById(id)
            assertNull(Tag.getTypeById(id))
        } finally {
            TagsController.clear()
        }
    }
}

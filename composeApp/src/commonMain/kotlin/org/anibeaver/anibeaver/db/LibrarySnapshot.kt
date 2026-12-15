package org.anibeaver.anibeaver.db

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity

internal data class LibrarySnapshot(
    val entries: List<AnimeEntryEntity>,
    val references: Map<Int, List<ReferenceEntity>>,
    val tags: List<TagEntity>,
)

internal suspend fun AppDatabase.readLibrarySnapshot(): LibrarySnapshot = useReaderConnection { reader ->
    reader.deferredTransaction {
        val entries = tagDao().getEntriesWithTags().map { (entry, tags) ->
            fun ids(type: TagType) = tags.filter { it.type == type }.map { it.id }.sorted()
            entry.copy(genreTagIds = ids(TagType.GENRE), studioTagIds = ids(TagType.STUDIO), authorTagIds = ids(TagType.AUTHOR))
        }
        val references = entries.associate { it.id to referenceDao().getByEntryId(it.id) }
        LibrarySnapshot(entries, references, tagDao().getAllTags())
    }
}

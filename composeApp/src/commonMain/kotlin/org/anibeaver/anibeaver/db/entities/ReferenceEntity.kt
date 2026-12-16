package org.anibeaver.anibeaver.db.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.Status

@Entity(
    foreignKeys = [
        ForeignKey(
            entity = AnimeEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["entryId"])]
)
data class ReferenceEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val entryId: Int,
    val note: String,
    val anilistId: String,
    val name: String = "",
    val orderIndex: Int,
    val isPriority: Boolean = false,
    val progress: Int? = null,
    val total: Int? = null,
    val status: Int? = null,
)

internal fun ReferenceEntity.toReference() = Reference(
    note = note, alId = anilistId, name = name, isPriority = isPriority,
    progress = progress, total = total, status = status?.let(Status::fromId),
    editorKey = "persisted:$id", persistedId = id,
)

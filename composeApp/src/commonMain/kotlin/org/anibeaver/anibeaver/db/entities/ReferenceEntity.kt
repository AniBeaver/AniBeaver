package org.anibeaver.anibeaver.db.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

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

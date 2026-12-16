package org.anibeaver.anibeaver.db.daos

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import org.anibeaver.anibeaver.db.entities.ReferenceEntity

@Dao
interface ReferenceDao {
    @Upsert
    suspend fun insertAll(references: List<ReferenceEntity>)

    @Update
    suspend fun updateAll(references: List<ReferenceEntity>)

    @Delete
    suspend fun deleteAll(references: List<ReferenceEntity>)

    @Query("SELECT * FROM ReferenceEntity WHERE entryId = :entryId ORDER BY orderIndex ASC")
    suspend fun getByEntryId(entryId: Int): List<ReferenceEntity>

    @Query("SELECT r.anilistId FROM ReferenceEntity r JOIN AnimeEntryEntity a ON a.id = r.entryId WHERE a.type = :type")
    suspend fun getAniListIdsForType(type: Int): List<String>

    @Query("DELETE FROM ReferenceEntity WHERE entryId = :entryId")
    suspend fun deleteByEntryId(entryId: Int)
}

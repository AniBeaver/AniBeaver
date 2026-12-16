package org.anibeaver.anibeaver.db.daos

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.anibeaver.anibeaver.db.QuickProgressChange
import org.anibeaver.anibeaver.db.canIncrementProgress
import org.anibeaver.anibeaver.db.progressKey
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Dao
interface AnimeEntryDao {
    @Upsert
    suspend fun upsert(item: AnimeEntryEntity): Long

    @Query("SELECT count(*) FROM AnimeEntryEntity")
    suspend fun count(): Int

    @Query("SELECT * FROM AnimeEntryEntity")
    fun getAllAsFlow(): Flow<List<AnimeEntryEntity>>

    @Query("SELECT * FROM AnimeEntryEntity")
    suspend fun getAll(): List<AnimeEntryEntity>

    @Query("SELECT * FROM AnimeEntryEntity WHERE id = :id")
    suspend fun getById(id: Long): AnimeEntryEntity?

    @Query("DELETE FROM AnimeEntryEntity WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM AnimeEntryEntity")
    suspend fun deleteAll()

    @Query("SELECT * FROM ReferenceEntity WHERE entryId = :entryId ORDER BY orderIndex, id")
    suspend fun progressParts(entryId: Int): List<ReferenceEntity>

    @Query("SELECT * FROM ReferenceEntity WHERE id = :partId AND entryId = :entryId")
    suspend fun progressPart(entryId: Int, partId: Long): ReferenceEntity?

    @Query("""
        UPDATE AnimeEntryEntity SET episodesProgress = :progress
        WHERE id = :entryId AND episodesProgress = :expected
        AND NOT EXISTS (SELECT 1 FROM ReferenceEntity WHERE entryId = :entryId)
    """)
    suspend fun compareEntryProgress(entryId: Int, expected: Int, progress: Int): Int

    @Query("""
        UPDATE ReferenceEntity SET progress = :progress
        WHERE id = :partId AND entryId = :entryId AND progress IS :expected
    """)
    suspend fun comparePartProgress(entryId: Int, partId: Long, expected: Int?, progress: Int?): Int

    @Query("INSERT OR REPLACE INTO QuickProgressGuard(targetKey, token) VALUES (:key, :token)")
    suspend fun setProgressGuard(key: String, token: String)

    @Query("SELECT token FROM QuickProgressGuard WHERE targetKey = :key")
    suspend fun getProgressGuard(key: String): String?

    @Query("SELECT token FROM TrackingRevision WHERE targetKey = :key")
    suspend fun trackingRevision(key: String): String?

    @OptIn(ExperimentalUuidApi::class)
    @Transaction
    suspend fun incrementProgress(entryId: Int, partId: Long?, expectedRevision: String): QuickProgressChange? {
        if (trackingRevision(progressKey(entryId, null)) != expectedRevision) return null
        val previous: Int?
        val total: Int?
        if (partId == null) {
            val entry = getById(entryId.toLong()) ?: return null
            previous = entry.episodesProgress
            total = entry.episodesTotal
        } else {
            val part = progressPart(entryId, partId) ?: return null
            previous = part.progress
            total = part.total
        }
        if (!canIncrementProgress(previous, total)) return null
        val next = (previous ?: 0) + 1
        val updated = if (partId == null) compareEntryProgress(entryId, checkNotNull(previous), next)
            else comparePartProgress(entryId, partId, previous, next)
        if (updated != 1) return null
        val token = Uuid.random().toString()
        setProgressGuard(progressKey(entryId, partId), token)
        return QuickProgressChange(entryId, partId, previous, next, token)
    }

    @Transaction
    suspend fun undoProgress(change: QuickProgressChange): Boolean {
        val (entryId, partId, previous, progress, token) = change
        if (getProgressGuard(progressKey(entryId, partId)) != token) return false
        // A successful compare-and-set also consumes the token via the UPDATE trigger.
        return if (partId == null) compareEntryProgress(entryId, progress, checkNotNull(previous)) == 1
            else comparePartProgress(entryId, partId, progress, previous) == 1
    }
}
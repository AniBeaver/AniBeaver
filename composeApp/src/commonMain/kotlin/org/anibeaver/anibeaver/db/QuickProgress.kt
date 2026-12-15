package org.anibeaver.anibeaver.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Only the latest quick write per target can be undone. Not part of a library backup. */
@Entity
internal data class QuickProgressGuard(@PrimaryKey val targetKey: String, val token: String)

/** Null part ID identifies the standalone entry. A part uses its persisted row ID, never its position. */
@ConsistentCopyVisibility
data class QuickProgressChange internal constructor(
    val entryId: Int,
    val partId: Long?,
    val previous: Int?,
    val progress: Int,
    internal val token: String,
)

internal fun progressKey(entryId: Int, partId: Long?): String =
    if (partId == null) "entry:$entryId" else "part:$partId"

internal fun installQuickProgressGuards(connection: SQLiteConnection) {
    // Invalidate even on a same-value edit, replacement, or delete followed by ID reuse.
    for ((event, row) in listOf("INSERT" to "NEW", "UPDATE" to "OLD", "DELETE" to "OLD")) {
        connection.execSQL("""
            CREATE TRIGGER IF NOT EXISTS quick_progress_entry_$event AFTER $event ON AnimeEntryEntity
            BEGIN
                DELETE FROM QuickProgressGuard WHERE targetKey = 'entry:' || $row.id;
            END
        """.trimIndent())
        connection.execSQL("""
            CREATE TRIGGER IF NOT EXISTS quick_progress_part_$event AFTER $event ON ReferenceEntity
            BEGIN
                DELETE FROM QuickProgressGuard WHERE targetKey = 'part:' || $row.id;
                DELETE FROM QuickProgressGuard WHERE targetKey = 'entry:' || $row.entryId;
            END
        """.trimIndent())
    }
}

internal fun canIncrementProgress(progress: Int?, total: Int?): Boolean =
    (progress ?: 0) < Int.MAX_VALUE && (total == null || total <= 0 || (progress ?: 0) < total)

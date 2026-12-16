package org.anibeaver.anibeaver.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Internal write history, deliberately excluded from portable backups. */
@Entity
internal data class TrackingRevision(@PrimaryKey val targetKey: String, val token: String)

internal fun installTrackingRevisions(connection: SQLiteConnection) {
    fun trigger(name: String, event: String, table: String, body: String, whenChanged: String? = null) {
        connection.execSQL("""
            CREATE TRIGGER IF NOT EXISTS tracking_revision_$name AFTER $event ON $table
            ${whenChanged?.let { "WHEN $it" }.orEmpty()}
            BEGIN $body END
        """.trimIndent())
    }

    fun delete(key: String) = "DELETE FROM TrackingRevision WHERE targetKey = $key;"
    fun advance(key: String) = """
        INSERT INTO TrackingRevision(targetKey, token) VALUES ($key, lower(hex(randomblob(16))))
        ON CONFLICT(targetKey) DO UPDATE SET token = excluded.token;
    """.trimIndent()

    // Any entry/part edit invalidates a quick-progress action captured from the old card.
    trigger("entry_insert", "INSERT", "AnimeEntryEntity", advance("'entry:' || NEW.id"))
    trigger("entry_update", "UPDATE", "AnimeEntryEntity", advance("'entry:' || NEW.id"))
    trigger("entry_delete", "DELETE", "AnimeEntryEntity", delete("'entry:' || OLD.id"))

    fun advanceOwner(row: String) = """
        UPDATE TrackingRevision SET token = lower(hex(randomblob(16))) WHERE targetKey = 'entry:' || $row.entryId;
    """.trimIndent()

    trigger("part_insert", "INSERT", "ReferenceEntity", advanceOwner("NEW") +
        advance("'progress:' || NEW.id") + advance("'status:' || NEW.id"))
    trigger("part_delete", "DELETE", "ReferenceEntity", advanceOwner("OLD") +
        delete("'progress:' || OLD.id") + delete("'status:' || OLD.id"))
    trigger("part_update", "UPDATE", "ReferenceEntity", """
        UPDATE TrackingRevision SET token = lower(hex(randomblob(16)))
        WHERE targetKey IN ('entry:' || OLD.entryId, 'entry:' || NEW.entryId);
    """.trimIndent())

    // A preview survives edits to the other field, but not an ABA edit to the selected field
    // or a change to the reference's identity/link (even if it is relinked back later).
    for (field in listOf("progress", "status")) {
        trigger("part_$field", "UPDATE", "ReferenceEntity", advance("'$field:' || NEW.id"),
            "OLD.$field IS NOT NEW.$field OR OLD.anilistId IS NOT NEW.anilistId OR OLD.entryId IS NOT NEW.entryId")
    }
    trigger("entry_type", "UPDATE OF type", "AnimeEntryEntity", """
        UPDATE TrackingRevision SET token = lower(hex(randomblob(16))) WHERE targetKey IN (
            SELECT 'progress:' || id FROM ReferenceEntity WHERE entryId = NEW.id
            UNION ALL SELECT 'status:' || id FROM ReferenceEntity WHERE entryId = NEW.id
        );
    """.trimIndent(), "OLD.type IS NOT NEW.type")
}
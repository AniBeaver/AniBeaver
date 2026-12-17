package org.anibeaver.anibeaver.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.ExportData
import org.anibeaver.anibeaver.core.LibraryRestorePreview
import org.anibeaver.anibeaver.core.normalizeBetaTags
import org.anibeaver.anibeaver.core.validateRestoreMetadata
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import java.nio.file.Files
import java.nio.file.Path

// Internal history, not exported. Existing libraries have no token until their first replacement.
internal const val TAG_CATALOG_REVISION_KEY = "tag-catalog:restore"

internal class RecoveryBackupFailedException(cause: Exception) :
    IllegalStateException("Recovery backup failed. The library was not replaced.\n${cause.message.orEmpty()}", cause)

internal class RestoreRolledBackException(cause: Exception, recoveryPath: String?) : IllegalStateException(
    "Restore failed. The library was not replaced.\n${cause.message.orEmpty()}" +
        (recoveryPath?.let { "\nRecovery backup: $it" } ?: ""),
    cause,
)

internal suspend fun AppDatabase.applyLibraryRestore(
    preview: LibraryRestorePreview,
    recoveryBackup: (suspend (LibrarySnapshot) -> String)? = null,
    imagesDir: (() -> Path)? = null,
): String? {
    val createdArtwork = mutableListOf<Path>()
    try {
        return useWriterConnection { writer ->
            writer.immediateTransaction {
                // Hold the writer from the recovery snapshot through replacement.
                val recoveryPath = recoveryBackup?.let { save ->
                    try {
                        save(readLibrarySnapshot())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw RecoveryBackupFailedException(e)
                    }
                }
                try {
                    val backup = withContext(Dispatchers.IO) {
                        preview.restoreData(imagesDir?.invoke()) { createdArtwork.add(it) }
                    }
                    replaceLibrary(backup)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Escape the transaction before surfacing a retryable error. Do not
                    // classify post-commit failures (e.g. reloading the UI) as rollbacks.
                    throw RestoreRolledBackException(e, recoveryPath)
                }
                recoveryPath
            }
        }
    } catch (e: CancellationException) {
        // Commit may already have succeeded; database-backed cleanup can reclaim unused files.
        throw e
    } catch (e: Exception) {
        withContext(Dispatchers.IO) { createdArtwork.forEach { runCatching { Files.deleteIfExists(it) } } }
        throw e
    }
}

internal suspend fun AppDatabase.restoreLibrary(backup: ExportData) {
    val normalized = backup.normalizeBetaTags().also { it.validateRestoreMetadata() }
    useWriterConnection { writer ->
        writer.immediateTransaction { replaceLibrary(normalized) }
    }
}

private suspend fun AppDatabase.replaceLibrary(backup: ExportData) {
    val tags = ExportController.convertTagsFromExportData(backup.tags)
    val (entries, referencesByEntry) = ExportController.convertFromExportData(backup)
    getDao().deleteAll()
    tagDao().deleteAllTags()
    tagDao().upsertTags(tags)
    for (entry in entries) {
        getDao().upsert(entry)
        val tagIds = (entry.genreTagIds + entry.studioTagIds + entry.authorTagIds).distinct()
        tagDao().upsertEntryTags(tagIds.map { EntryTagEntity(entry.id, it) })
        referenceDao().insertAll(referencesByEntry[entry.id].orEmpty())
    }
    // Keep the generation in the replacement transaction, even when every tag and link is identical.
    useWriterConnection { writer ->
        writer.usePrepared(
            "INSERT OR REPLACE INTO TrackingRevision(targetKey, token) VALUES (?, lower(hex(randomblob(16))))"
        ) { statement ->
            statement.bindText(1, TAG_CATALOG_REVISION_KEY)
            statement.step()
        }
    }
}
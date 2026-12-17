package org.anibeaver.anibeaver.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.useWriterConnection
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.LibraryRestorePreview
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.applyLibraryRestore
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.readLibrarySnapshot
import org.anibeaver.anibeaver.ui.components.DialogConfig
import org.anibeaver.anibeaver.ui.components.DialogState
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryRestoreSafetyTest {
    @Test
    fun committedRestoreReportsSuccessWhenReloadFails() = withDiskLibrary { path ->
        val preview = replacement(path)
        val result = runBlocking {
            model.applyLibraryRestore(preview, createRecoveryBackup = false) {
                assertEquals("Replacement", readEntry(path))
                error("Injected reload failure before publication")
            }
        }
        assertEquals("Replacement", readEntry(path))
        assertTrue(result.isSuccess, "Replacement committed but was reported as failed: ${result.exceptionOrNull()}")
        assertEquals(LibraryRestoreOutcome(null, refreshFailed = true), result.getOrThrow())
    }

    @Test
    fun failedReloadRemovesOldEntriesAndTags() = withDiskLibrary { path ->
        failedReload(path)
        assertTrue(EntriesController.entries.isEmpty(), "Old entries remained available after committed restore")
        assertTrue(TagsController.tags.isEmpty(), "Old tag catalog remained available after committed restore")
        render()
        assertVisible(LIBRARY_REFRESH_REQUIRED)
        assertHidden("Original", "No anime in your library yet.", "Manage tags", "Add anime")
    }

    @Test
    fun queuedNewEntryCannotAttachStaleTagIdsWhileRefreshIsUnavailable() = withDiskLibrary { path ->
        val draft = EntryData(title = "Unconfirmed draft", genreIds = listOf(TagsController.tags.single().id))
        val preview = replacement(path)
        runBlocking {
            model.applyLibraryRestore(preview, createRecoveryBackup = false) {
                model.upsertAnimeEntry(null, draft) // Waits for restore to release the writer lock.
                error("Injected reload failure before publication")
            }
        }
        drainWrites()
        assertEquals(listOf("Replacement"), readDisk(path) { it.getDao().getAll().map { row -> row.animeName } })
    }

    @Test
    fun bulkDeleteCannotRunWhileRefreshIsUnavailable() = withDiskLibrary { path ->
        val oldRestoreRevision = TagsController.restoreRevision
        failedReload(path)
        model.deleteAllEntries(oldRestoreRevision)
        drainWrites()
        assertEquals("Replacement", readEntry(path))
    }

    @Test
    fun rolledBackRestoreKeepsOriginalCacheAndCanStillDelete() = withDiskLibrary { path ->
        val original = EntriesController.getEntryDataById(1)
        val oldTag = TagsController.tags.single()
        val preview = replacement(path)
        readDisk(path) {
            it.useWriterConnection { writer -> writer.usePrepared(
                "CREATE TRIGGER fail_restore BEFORE INSERT ON AnimeEntryEntity " +
                    "WHEN NEW.animeName = 'Replacement' BEGIN SELECT RAISE(ABORT, 'test rollback'); END",
            ) { statement -> statement.step() } }
        }
        val result = runBlocking {
            model.applyLibraryRestore(preview, createRecoveryBackup = false) { error("Reload must not run after rollback") }
        }
        assertIs<org.anibeaver.anibeaver.db.RestoreRolledBackException>(result.exceptionOrNull())
        assertEquals("Original", readEntry(path))
        assertTrue(EntriesController.getEntryDataById(1) === original)
        assertTrue(TagsController.tags.single() === oldTag)
        openDelete().onAccept()
        drainWrites()
        assertNull(readEntry(path))
    }

    @Test
    fun oldCardDeleteActionCannotDeleteReplacementAfterReloadFailure() = withDiskLibrary { path ->
        val oldDelete = deleteAction()
        failedReload(path)
        assertTrue(oldDelete())
        // The callback is from the obsolete card, even if Compose has already dropped its node.
        (DialogState.currentDialog as? DialogConfig.Confirmation)?.onAccept?.invoke()
        drainWrites()
        assertEquals("Replacement", readEntry(path))
    }

    @Test
    fun alreadyOpenDeleteConfirmationCannotDeleteReplacementAfterReloadFailure() = withDiskLibrary { path ->
        val confirmation = openDelete()
        assertEquals("Delete \"Original\"?", confirmation.message)
        failedReload(path)
        confirmation.onAccept()
        drainWrites()
        assertEquals("Replacement", readEntry(path))
    }

    @Test
    fun staleCardDoesNotLookUpReplacementRevisionAfterSuccessfulReload() = withDiskLibrary { path ->
        val oldDelete = deleteAction()
        runBlocking { model.applyLibraryRestore(replacement(path), createRecoveryBackup = false).getOrThrow() }
        assertEquals("Replacement", EntriesController.getEntryDataById(1)?.title)
        render()
        assertTrue(oldDelete())
        val prompt = DialogState.currentDialog as? DialogConfig.Confirmation
        prompt?.onAccept?.invoke()
        drainWrites()
        assertEquals("Replacement", readEntry(path))
        assertTrue(prompt == null || prompt.message == "Delete \"Original\"?", "Stale action presented a different entry")
    }

    @Test
    fun deleteChecksPersistedRevisionEvenIfOldCardStillLooksCurrent() = withDiskLibrary { path ->
        val confirmation = openDelete()
        val preview = replacement(path, title = "Original")
        // A fresh Room writer commits an identical row under the same ID without touching the UI cache.
        readDisk(path) { it.applyLibraryRestore(preview) }
        assertEquals("Original", EntriesController.getEntryDataById(1)?.title)
        confirmation.onAccept()
        drainWrites()
        assertEquals("Original", readEntry(path))
    }

    @Test
    fun currentCardCanDeleteNormally() = withDiskLibrary { path ->
        assertEquals("Delete \"Original\"?", openDelete().apply { onAccept() }.message)
        drainWrites()
        assertNull(readEntry(path))
        assertNull(EntriesController.getEntryDataById(1))
    }

    private fun LibraryScene.failedReload(path: String) {
        val preview = replacement(path)
        runBlocking {
            model.applyLibraryRestore(preview, createRecoveryBackup = false) {
                error("Injected reload failure before publication")
            }
        }
        assertEquals("Replacement", readEntry(path))
    }

    private fun LibraryScene.deleteAction(): () -> Boolean {
        val delete = nodes(merged = true).single {
            "Delete" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                it.config.contains(SemanticsActions.OnClick)
        }
        assertTrue(!delete.boundsInRoot.isEmpty)
        return checkNotNull(delete.config[SemanticsActions.OnClick].action)
    }

    private fun LibraryScene.openDelete(): DialogConfig.Confirmation {
        assertTrue(deleteAction()())
        return assertIs<DialogConfig.Confirmation>(DialogState.currentDialog)
    }

    private fun replacement(path: String, title: String = "Replacement"): LibraryRestorePreview = readDisk(path) { db ->
        val snapshot = db.readLibrarySnapshot()
        val backup = ExportController.convertToExportData(
            snapshot.entries.map { it.copy(animeName = title) }, snapshot.references, snapshot.tags,
        )
        LibraryRestorePreview.inspect(ExportController.exportToJson(backup), true)
    }

    private fun readEntry(path: String) = readDisk(path) { it.getDao().getById(1)?.animeName }

    private fun <T> readDisk(path: String, read: suspend (AppDatabase) -> T): T = runBlocking {
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        try { read(db) } finally { db.close() }
    }

    private fun LibraryScene.drainWrites() {
        // Queue behind the UI callback on its dispatcher, then wait for it to leave the lock.
        val barrier = model.viewModelScope.launch { libraryWriteLock.withLock { } }
        runBlocking { barrier.join() }
        render()
    }

    private fun withDiskLibrary(test: LibraryScene.(String) -> Unit) {
        val directory = Files.createTempDirectory("anibeaver-restore-safety-").toFile()
        val path = directory.resolve("library.db").absolutePath
        val previousAppId = runCatching { FileKit.appId }.getOrNull()
        FileKit.init("AniBeaver-RestoreSafetyTest", directory, directory)
        startKoin { modules(module {
            single<RoomDatabase.Builder<AppDatabase>> { Room.databaseBuilder<AppDatabase>(path) }
        }) }
        try {
            EntriesController.clearAllEntries()
            TagsController.clear()
            val model = AnimeViewModel()
            val database = AnimeViewModel::class.java.getDeclaredField("database").run {
                isAccessible = true
                get(model) as AppDatabase
            }
            try {
                val tagId = TagsController.addTag("Original tag", "#AABBCC", TagType.GENRE)
                LibraryScene(720, Density(1f), model = model).use { scene ->
                    model.upsertAnimeEntry(null, EntryData(title = "Original", genreIds = listOf(tagId)))
                    scene.drainWrites()
                    scene.assertVisible("Original")
                    assertNotNull(EntriesController.getEntryDataById(1)?.trackingRevision)
                    assertEquals("Original", readEntry(path))
                    scene.test(path)
                }
            } finally {
                model.viewModelScope.cancel()
                database.close()
            }
        } finally {
            DialogState.dismiss()
            EntriesController.clearAllEntries()
            TagsController.clear()
            stopKoin()
            FileKit.init(previousAppId ?: "AniBeaver-DesktopTest")
            directory.deleteRecursively()
        }
    }
}

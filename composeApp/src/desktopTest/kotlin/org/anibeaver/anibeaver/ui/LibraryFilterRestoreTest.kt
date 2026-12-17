package org.anibeaver.anibeaver.ui

import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.LibraryRestorePreview
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.FilterData
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryFilterRestoreTest {
    private val original = TagEntity(41, "Original genre", "#446688", TagType.GENRE)
    private val draftTag = original.copy(id = 42, name = "Draft genre")
    private val animeFilter = FilterData(selectedStatus = listOf(Status.Watching), selectedTagIds = listOf(original.id))
    private val mangaFilter = FilterData(minRating = 3f, selectedTagIds = listOf(draftTag.id))

    @Test
    fun committedRestoreClearsBothAppliedTagFiltersWhenNewTagsReuseTheirIds() = withOriginalLibrary {
        type("harbor")
        model.updateMangaCollapsedStatuses(setOf(Status.Completed.id))
        restore(replacement()).getOrThrow()
        assertEquals(listOf("Replacement genre", "Replacement author"), TagsController.tags.sortedBy { it.id }.map { it.name })
        assertEquals(setOf("Harbor Replacement", "Field Notes"), runBlocking { model.animeDao.getAll().map { it.animeName }.toSet() })
        assertEquals(animeFilter.copy(selectedTagIds = emptyList()), model.animeFilterData.value)
        assertEquals(mangaFilter.copy(selectedTagIds = emptyList()), model.mangaFilterData.value)
        assertEquals(setOf(Status.Completed.id), model.mangaCollapsedStatuses.value)
        assertVisible("Harbor Replacement", "Clear search", "Status: In Progress")
        assertHidden("Field Notes", "Harbor Original")
    }

    @Test
    fun committedRestoreInvalidatesTheOpenTagDraft() = withOriginalLibrary {
        openTagDraft()
        restore(replacement()).getOrThrow()
        assertTrue(dialogNodes().isEmpty(), "A draft from the original catalog must not remain actionable")
        click("Filter entries")
        activate("Tags")
        assertDialogVisible("0 tags selected")
    }

    @Test
    fun committedRestoreInvalidatesTagFiltersEvenWhenRefreshingFails() = withOriginalLibrary {
        type("harbor")
        openTagDraft()
        val outcome = runBlocking {
            model.applyLibraryRestore(replacement(), createRecoveryBackup = false) {
                error("Fixture refresh failed after commit")
            }
        }.getOrThrow()
        render()

        assertTrue(outcome.refreshFailed)
        assertEquals(setOf("Harbor Replacement", "Field Notes"), runBlocking { model.animeDao.getAll().map { it.animeName }.toSet() })
        assertEquals(animeFilter.copy(selectedTagIds = emptyList()), model.animeFilterData.value)
        assertEquals(mangaFilter.copy(selectedTagIds = emptyList()), model.mangaFilterData.value)
        assertTrue(dialogNodes().isEmpty(), "The old draft must not be actionable after replacement")
        assertVisible(LIBRARY_REFRESH_REQUIRED)
    }

    @Test
    fun lateRestoreFailureRollsBackAndKeepsAppliedFiltersAndOpenTagDraft() = withOriginalLibrary {
        openTagDraft()
        val error = restore(replacement(failSecondEntry = true)).exceptionOrNull()
        assertContains(error?.message.orEmpty(), "fixture late restore failure")
        assertEquals(listOf("Harbor Original"), runBlocking { model.animeDao.getAll().map { it.animeName } })
        assertEquals(listOf(original.name, draftTag.name), TagsController.tags.sortedBy { it.id }.map { it.name })
        assertEquals(animeFilter, model.animeFilterData.value)
        assertEquals(mangaFilter, model.mangaFilterData.value)
        assertDialogVisible("2 tags selected")
        activate("Apply filters")
        assertEquals(setOf(original.id, draftTag.id), model.animeFilterData.value?.selectedTagIds?.toSet())
    }

    private fun LibraryScene.openTagDraft() {
        click("Filter entries")
        activate("Tags")
        selectTag("draft", draftTag.name)
        assertDialogVisible("2 tags selected")
    }

    private fun LibraryScene.restore(preview: LibraryRestorePreview) = runBlocking {
        model.applyLibraryRestore(preview, createRecoveryBackup = false)
    }.also { render() }

    private fun replacement(failSecondEntry: Boolean = false) = preview(
        listOf(
            AnimeEntryEntity(id = 10, animeName = "Harbor Replacement", genreTagIds = listOf(original.id)),
            AnimeEntryEntity(id = 11, animeName = if (failSecondEntry) "Reject this row" else "Field Notes"),
        ),
        listOf(original.copy(name = "Replacement genre"), draftTag.copy(name = "Replacement author", type = TagType.AUTHOR)),
    )

    private fun preview(entries: List<AnimeEntryEntity>, tags: List<TagEntity>) = LibraryRestorePreview.inspect(
        ExportController.exportToJson(ExportController.convertToExportData(entries, emptyMap(), tags)),
        portableArtworkSupported = true,
    )

    private fun withOriginalLibrary(test: LibraryScene.() -> Unit) {
        val root = Files.createTempDirectory("anibeaver-filter-restore-")
        val previousAppId = runCatching { FileKit.appId }.getOrNull()
        FileKit.init("AniBeaver-FilterRestoreTest", root.toFile(), root.toFile())
        startKoin {
            modules(module {
                single<RoomDatabase.Builder<AppDatabase>> {
                    Room.inMemoryDatabaseBuilder<AppDatabase>().addCallback(object : RoomDatabase.Callback() {
                        override fun onCreate(connection: SQLiteConnection) {
                            connection.execSQL("""
                                CREATE TRIGGER fail_second_restore_entry BEFORE INSERT ON AnimeEntryEntity
                                WHEN NEW.id = 11 AND NEW.animeName = 'Reject this row'
                                AND EXISTS (SELECT 1 FROM AnimeEntryEntity WHERE id = 10 AND animeName = 'Harbor Replacement')
                                BEGIN SELECT RAISE(ABORT, 'fixture late restore failure'); END
                            """.trimIndent())
                        }
                    })
                }
            })
        }
        try {
            LibraryScene(720, Density(1f)).use {
                it.restore(preview(
                    listOf(AnimeEntryEntity(id = 10, animeName = "Harbor Original", genreTagIds = listOf(original.id))),
                    listOf(original, draftTag),
                )).getOrThrow()
                it.model.updateAnimeFilterData(animeFilter)
                it.model.updateMangaFilterData(mangaFilter)
                it.render()
                it.test()
            }
        } finally {
            EntriesController.clearAllEntries()
            TagsController.clear()
            stopKoin()
            FileKit.init(previousAppId ?: "AniBeaver-DesktopTest")
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { it.deleteIfExists() } }
        }
    }
}

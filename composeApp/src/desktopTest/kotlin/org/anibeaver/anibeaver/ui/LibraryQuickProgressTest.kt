package org.anibeaver.anibeaver.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.ui.components.DialogConfig
import org.anibeaver.anibeaver.ui.components.DialogState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryQuickProgressTest {
    @Test
    fun staleEditorSaveKeepsDraftWithoutOverwritingQuickProgress() = withLibrary {
        createStandaloneCard()
        click(nodes(merged = true).single {
            "Edit" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                it.config.contains(SemanticsActions.OnClick)
        })
        assertVisible("Save changes")
        val title = nodes(merged = true).single { it.hasText("Anime Name") && it.config.contains(SemanticsActions.SetText) }
        assertTrue(title.config[SemanticsActions.RequestFocus].action!!.invoke())
        assertTrue(title.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Uncommitted title")))
        click("+1 entry episode")
        awaitText("Undo")
        click("Save changes")
        awaitState("save resolves") {
            nodes().any { it.hasText("This entry changed while you were editing. Your draft is still open.") } ||
                nodes().none { it.hasText("Edit anime entry") }
        }
        assertEquals(1, runBlocking { model.animeDao.getById(1)?.episodesProgress })
        assertEquals("Night Sky", runBlocking { model.animeDao.getById(1)?.animeName })
        assertVisible("This entry changed while you were editing. Your draft is still open.", "Save changes")
        assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Uncommitted title" })
    }

    @Test
    fun standaloneAnimeOffersExplicitEntryProgress() = withLibrary(EntryData(title = "Night Sky"), width = 400) {
        assertSingleLine("+1 entry episode")
        assertHidden("+1 episode…", "Undo")
    }

    @Test
    fun entryProgressButtonPersistsAndUndoUpdatesTheCard() = withLibrary(width = 400) {
        createStandaloneCard()
        click("+1 entry episode")
        awaitText("Undo")
        assertEquals(1, EntriesController.getEntryDataById(1)?.episodesProgress)
        assertEquals(1, runBlocking { model.animeDao.getById(1)?.episodesProgress })
        click("Undo")
        awaitText("Undo", visible = false)
        assertEquals(0, EntriesController.getEntryDataById(1)?.episodesProgress)
        assertEquals(0, runBlocking { model.animeDao.getById(1)?.episodesProgress })
    }

    @Test
    fun editorSaveReordersExistingPartsWithoutReplacingTheirIds() = withLibrary {
        model.upsertAnimeEntry(null, EntryData(title = "Night Sky", references = listOf(
            Reference(note = "Opening", alId = "", progress = 3),
            Reference(note = "Finale", alId = "123", progress = 5),
        )))
        awaitText("Night Sky")
        val before = runBlocking { model.animeDao.progressParts(1) }
        val draft = checkNotNull(EntriesController.getEntryDataById(1))
        assertEquals(before.map { it.id }, draft.references.map { it.persistedId })

        model.upsertAnimeEntry(1, draft.copy(references = draft.references.reversed().map {
            if (it.note == "Finale") it.copy(progress = 6) else it
        }))
        awaitState("reordered parts saved") { EntriesController.getEntryDataById(1)?.references?.firstOrNull()?.progress == 6 }
        val after = runBlocking { model.animeDao.progressParts(1) }
        assertEquals(before.map { it.id }.reversed(), after.map { it.id })
        assertEquals(listOf(6, 3), after.map { it.progress })
    }

    @Test
    fun staleStandaloneCardCannotIncrementAnIdenticalReplacement() = withLibrary(width = 400) {
        try {
            model.upsertAnimeEntry(null, EntryData(title = "Night Sky", episodesProgress = 4))
            awaitState("original persisted card") { EntriesController.getEntryDataById(1)?.episodesProgress == 4 }
            runBlocking {
                val original = checkNotNull(model.animeDao.getById(1))
                model.animeDao.deleteById(1)
                model.animeDao.upsert(original)
            }
            // Room committed a replacement, but the card still represents the deleted row.
            render()
            click("+1 entry episode")
            awaitState("stale quick action") {
                DialogState.currentDialog is DialogConfig.Alert ||
                    EntriesController.getEntryDataById(1)?.episodesProgress != 4
            }
            assertEquals(4, runBlocking { model.animeDao.getById(1)?.episodesProgress })
            assertHidden("Undo")
        } finally {
            DialogState.dismiss()
        }
    }

    @Test
    fun undoButtonDoesNotOverwriteAnInterveningEditorSave() = withLibrary(width = 400) {
        try {
            createStandaloneCard()
            click("+1 entry episode")
            awaitText("Undo")
            val newer = checkNotNull(EntriesController.getEntryDataById(1)).copy(episodesProgress = 9)
            model.upsertAnimeEntry(1, newer)
            awaitState("editor save") { EntriesController.getEntryDataById(1)?.episodesProgress == 9 }
            click("Undo")
            awaitText("Undo", visible = false)
            assertEquals(9, runBlocking { model.animeDao.getById(1)?.episodesProgress })
            assertEquals(9, EntriesController.getEntryDataById(1)?.episodesProgress)
            assertTrue((DialogState.currentDialog as? DialogConfig.Alert)?.message.orEmpty().startsWith("Can't undo:"))
        } finally {
            DialogState.dismiss()
        }
    }

    @Test
    fun mangaWithPartsRequiresASelection() = withLibrary(width = 400) {
        forManga = true
        model.upsertAnimeEntry(null, EntryData(title = "Field Notes", type = EntryType.Manga, references = listOf(
            Reference(note = "Opening", alId = "", progress = 3),
            Reference(note = "Finale", alId = "123", progress = 5, total = 5),
        )))
        awaitState("persisted parts") { EntriesController.getEntryDataById(1)?.trackingRevision != null }
        render()
        assertSingleLine("+1 chapter…")
        assertHidden("+1 entry chapter", "Part 1 · Opening", "Undo")
        click("+1 chapter…")
        assertVisible("Part 1 · Opening", "Part 2 · Finale")
        press(Key.Escape)
        awaitText("Part 1 · Opening", visible = false)
        assertHidden("Part 2 · Finale", "Undo")
        assertEquals(listOf(3, 5), runBlocking { model.animeDao.progressParts(1).map { it.progress } })

        click("+1 chapter…")
        awaitText("3 / ? chapters")
        awaitEnabled("Part 1 · Opening")
        assertEquals(true, nodes(merged = true).single { it.hasText("Part 2 · Finale") }.config.contains(SemanticsProperties.Disabled))
        click("Part 1 · Opening")
        awaitText("Undo")
        val entry = EntriesController.getEntryDataById(1)
        assertEquals(0, entry?.episodesProgress)
        assertEquals(listOf(4, 5), entry?.references?.map { it.progress })
        assertEquals(listOf(4, 5), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
        click("Undo")
        awaitText("Undo", visible = false)
        assertEquals(listOf(3, 5), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
    }

    private fun LibraryScene.createStandaloneCard() {
        model.upsertAnimeEntry(null, EntryData(title = "Night Sky"))
        awaitText("+1 entry episode")
    }

    private fun androidx.compose.ui.semantics.SemanticsNode.hasText(label: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun LibraryScene.awaitText(label: String, visible: Boolean = true) = awaitState(label) {
        nodes().any { it.hasText(label) && !it.boundsInRoot.isEmpty } == visible
    }

    private fun LibraryScene.awaitEnabled(label: String) = awaitState(label) {
        nodes(merged = true).any { it.hasText(label) && !it.config.contains(SemanticsProperties.Disabled) }
    }

    private fun LibraryScene.awaitState(label: String, done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            render()
            if (done()) return
            Thread.sleep(10) // Pump scene frames until the real Room/EDT coroutine publishes.
        } while (System.nanoTime() < deadline)
        error("Timed out waiting for $label")
    }
}

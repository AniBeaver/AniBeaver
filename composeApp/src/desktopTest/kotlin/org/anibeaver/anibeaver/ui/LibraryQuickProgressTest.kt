package org.anibeaver.anibeaver.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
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
    fun noEligiblePartDisablesProgressWithoutOpeningAMenu() = withLibrary {
        model.upsertAnimeEntry(null, EntryData(title = "Night Sky", references = listOf(
            Reference(note = "Opening", alId = "", progress = 3, total = 3),
            Reference(note = "Finale", alId = "123", progress = 5, total = 5),
        )))
        awaitText("Night Sky")
        assertTrue(nodes(merged = true).single { it.hasText("+1") }.config.contains(SemanticsProperties.Disabled))
        assertHidden("Season 1 · Opening", "Undo")
        assertEquals(listOf(3, 5), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
    }

    @Test
    fun rapidRepeatDoesNotStackWritesWhileTheFirstClickIsBusy() = withLibrary {
        createStandaloneCard()
        val click = nodes(merged = true).single { it.hasText("+1") }.config[SemanticsActions.OnClick].action!!
        // Reuse the rendered callback before a new frame or revision can be published.
        repeat(4) { click() }
        awaitText("Undo")
        assertEquals(1, runBlocking { model.animeDao.getById(1)?.episodesProgress })
        click("+1")
        awaitState("next revision") { EntriesController.getEntryDataById(1)?.episodesProgress == 2 }
        awaitText("Entry progress: 2")
        click("Undo")
        awaitState("latest write undone") { EntriesController.getEntryDataById(1)?.episodesProgress == 1 }
        assertEquals(1, runBlocking { model.animeDao.getById(1)?.episodesProgress })
    }

    @Test
    fun undoRemainsReachableWhenTheChangedCardIsCollapsed() = withLibrary {
        createStandaloneCard()
        click("+1")
        awaitText("Undo")
        click("Collapse All")
        assertHidden("Night Sky")
        click("Undo")
        awaitState("undo after collapse") { EntriesController.getEntryDataById(1)?.episodesProgress == 0 }
        assertEquals(0, runBlocking { model.animeDao.getById(1)?.episodesProgress })
    }

    @Test
    fun changingLibraryDismissesItsUndoWithoutChangingProgress() = withLibrary {
        createStandaloneCard()
        click("+1")
        awaitText("Undo")
        forManga = true
        render()
        assertVisible("No manga in your library yet.")
        assertHidden("Undo")
        forManga = false
        render()
        assertVisible("Night Sky")
        assertHidden("Undo")
        assertEquals(1, runBlocking { model.animeDao.getById(1)?.episodesProgress })
    }

    @Test
    fun singleEligibleSeasonIncrementsDirectlyWithoutOfferingAChoice() = withLibrary {
        model.upsertAnimeEntry(null, EntryData(title = "Night Sky", references = listOf(
            Reference(note = "Opening", alId = "", progress = 3),
            Reference(note = "Complete", alId = "456", progress = 7, total = 7),
        )))
        awaitText("Night Sky")
        click("+1")
        awaitText("Undo")
        assertHidden("Season 1 · Opening")
        assertEquals(0, runBlocking { model.animeDao.getById(1)?.episodesProgress })
        assertEquals(listOf(4, 7), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
        click("Undo")
        awaitState("season restored") { EntriesController.getEntryDataById(1)?.references?.first()?.progress == 3 }
        assertEquals(listOf(3, 7), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
    }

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
        click("+1")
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
    fun standaloneAnimeOffersCompactProgress() = withLibrary(EntryData(title = "Night Sky"), width = 400) {
        assertSingleLine("+1")
        assertHidden("+1 entry episode", "Undo")
    }

    @Test
    fun entryProgressButtonPersistsAndUndoUpdatesTheCard() = withLibrary(width = 400) {
        createStandaloneCard()
        val increment = nodes(merged = true).single { it.hasText("+1") }
        assertTrue(increment.config[SemanticsActions.RequestFocus].action!!.invoke())
        press(Key.Enter)
        awaitText("Undo")
        assertEquals(1, EntriesController.getEntryDataById(1)?.episodesProgress)
        assertEquals(1, runBlocking { model.animeDao.getById(1)?.episodesProgress })
        click("Undo")
        // The snackbar dismisses before the asynchronous Room write publishes the restored card.
        awaitState("entry progress restored") { EntriesController.getEntryDataById(1)?.episodesProgress == 0 }
        awaitText("Undo", visible = false)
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
            click("+1")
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
            click("+1")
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
    fun mangaWithMixedEligiblePartsRequiresASelection() = withLibrary(width = 540, density = Density(1.5f)) {
        forManga = true
        model.upsertAnimeEntry(null, EntryData(title = "Field Notes", type = EntryType.Manga, references = listOf(
            Reference(note = "Opening", alId = "", progress = 3),
            Reference(note = "Linked finale with a long title that should wrap without hiding progress", alId = "123", progress = 5, total = 8),
            Reference(note = "Complete", alId = "456", progress = 7, total = 7),
        )))
        awaitState("persisted parts") { EntriesController.getEntryDataById(1)?.trackingRevision != null }
        render()
        assertSingleLine("+1")
        val linked = "Part 2 · Linked finale with a long title that should wrap without hiding progress"
        assertHidden("+1 entry chapter", "Part 1 · Opening", "Undo")
        click("+1")
        assertVisible("Part 1 · Opening", linked, "Part 3 · Complete")
        press(Key.Escape)
        awaitText("Part 1 · Opening", visible = false)
        assertHidden(linked, "Undo")
        assertEquals(listOf(3, 5, 7), runBlocking { model.animeDao.progressParts(1).map { it.progress } })

        click("+1")
        awaitText("3 / ? chapters")
        awaitEnabled(linked)
        assertVisible("5 / 8 chapters")
        assertEquals(true, nodes(merged = true).single { it.hasText("Part 3 · Complete") }.config.contains(SemanticsProperties.Disabled))
        click(linked)
        awaitText("Undo")
        val entry = EntriesController.getEntryDataById(1)
        assertEquals(0, entry?.episodesProgress)
        assertEquals(listOf(3, 6, 7), entry?.references?.map { it.progress })
        assertEquals(listOf(3, 6, 7), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
        click("Undo")
        // Dismissing the snackbar does not finish the Room write or re-enable +1.
        awaitState("manga part progress restored") {
            EntriesController.getEntryDataById(1)?.references?.map { it.progress } == listOf(3, 5, 7)
        }
        awaitText("Undo", visible = false)
        assertEquals(listOf(3, 5, 7), runBlocking { model.animeDao.progressParts(1).map { it.progress } })

        awaitEnabled("+1")
        click("+1")
        awaitEnabled("Part 1 · Opening")
        click("Part 1 · Opening")
        awaitText("Part progress: 4")
        assertEquals(listOf(4, 5, 7), runBlocking { model.animeDao.progressParts(1).map { it.progress } })
    }

    private fun LibraryScene.createStandaloneCard() {
        model.upsertAnimeEntry(null, EntryData(title = "Night Sky"))
        awaitText("+1")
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
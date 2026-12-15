package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.db.QuickProgressChange
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.ui.components.showAlert

/** Uses the existing library view model's database and coroutine lifetime, without a second Room instance. */
internal class QuickProgressActions(private val viewModel: AnimeViewModel) {
    private val dao get() = viewModel.animeDao
    var busy by mutableStateOf(false)
        private set
    var lastChange by mutableStateOf<QuickProgressChange?>(null)
        private set

    suspend fun parts(entryId: Int, expected: EntryData): List<ReferenceEntity> =
        dao.progressParts(entryId).takeIf(expected::matchesParts).orEmpty()

    fun increment(entryId: Int, before: EntryData, selected: ReferenceEntity?) = run("Could not save progress.") {
        val parts = if (selected == null) emptyList() else dao.progressParts(entryId)
        val index = parts.indexOfFirst { it.id == selected?.id }
        val revision = before.trackingRevision
        if (revision == null || EntriesController.getEntryDataById(entryId) !== before ||
            (selected != null && (index < 0 || parts[index] != selected || !before.matchesParts(parts)))
        ) {
            showAlert("This entry changed. Open quick progress again to select the current part.")
            return@run
        }
        val change = dao.incrementProgress(entryId, selected?.id, revision)
        if (change == null) {
            showAlert("Progress was already at its limit, or the entry has changed.")
        } else {
            publish(before, change, index, change.progress)
            lastChange = change
        }
    }

    fun undo() = run("Could not undo progress.") {
        val change = lastChange ?: return@run
        val before = EntriesController.getEntryDataById(change.entryId)
        val parts = if (change.partId == null) emptyList() else dao.progressParts(change.entryId)
        val index = parts.indexOfFirst { it.id == change.partId }
        if (dao.undoProgress(change)) {
            if (before != null && (change.partId == null || before.matchesParts(parts))) {
                publish(before, change, index, change.previous)
            }
        } else {
            showAlert("Can't undo: this progress has changed since the +1.")
        }
        lastChange = null
    }

    private suspend fun publish(before: EntryData, change: QuickProgressChange, index: Int, progress: Int?) {
        val updated = if (change.partId == null) before.copy(episodesProgress = checkNotNull(progress)) else {
            if (index !in before.references.indices) return
            before.copy(references = before.references.mapIndexed { i, ref ->
                if (i == index) ref.copy(progress = progress) else ref
            })
        }
        EntriesController.updateEntry(change.entryId, updated.copy(trackingRevision = viewModel.entryTrackingRevision(change.entryId)))
    }

    private fun run(errorMessage: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModel.viewModelScope.launch {
            try {
                viewModel.withLibraryWrite(block)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showAlert(errorMessage)
            } finally {
                busy = false
            }
        }
    }
}

private fun EntryData.matchesParts(parts: List<ReferenceEntity>): Boolean =
    references.size == parts.size && references.zip(parts).all { (reference, row) ->
        reference.persistedId == row.id && reference.note == row.note &&
            reference.alId == row.anilistId && reference.name == row.name &&
            reference.isPriority == row.isPriority && reference.progress == row.progress &&
            reference.total == row.total && reference.status?.id == row.status
    }

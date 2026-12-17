package org.anibeaver.anibeaver.ui.modals

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.ui.AnimeViewModel
import org.anibeaver.anibeaver.ui.EditorSaveResult
import org.anibeaver.anibeaver.ui.components.anilist_searchbar.SearchSuggestion

// Identity belongs to one opening of the editor, even when the entry ID is reused.
internal class EntryEditorSession(
    val forManga: Boolean,
    val entryId: Int?,
    val initial: EntryData?,
    val quickAdd: SearchSuggestion? = null,
) {
    var saving by mutableStateOf(false)
    var result by mutableStateOf<EditorSaveResult?>(null)
}

@Composable
internal fun EditEntrySessionPopup(
    editor: EntryEditorSession,
    viewModel: AnimeViewModel,
    isCurrent: () -> Boolean,
    onClose: () -> Unit,
) = key(editor) {
    fun isActive() = isCurrent() && viewModel.libraryCacheAvailable
    fun canInteract() = isActive() && !editor.saving

    EditEntryPopup(
        show = true,
        onDismiss = { if (canInteract()) onClose() },
        onConfirm = confirm@{ draft ->
            if (!canInteract() || editor.result == EditorSaveResult.Conflict) return@confirm
            // Publish synchronously: pointer Save and Escape can arrive before the next frame.
            editor.saving = true
            editor.result = null
            viewModel.upsertAnimeEntry(editor.entryId, draft.copy(trackingRevision = editor.initial?.trackingRevision)) { result ->
                editor.saving = false
                if (isActive()) {
                    editor.result = result
                    if (result == EditorSaveResult.Saved) onClose()
                }
            }
        },
        forceShowAutofillPopup = editor.quickAdd != null,
        alIdToBePassed = editor.quickAdd?.id.orEmpty(),
        aniListSearchTitle = editor.quickAdd?.title,
        initialValues = editor.initial,
        forManga = editor.forManga,
        saving = editor.saving,
        saveConflict = editor.result == EditorSaveResult.Conflict,
        saveFailed = editor.result == EditorSaveResult.Failed,
        canInteract = ::canInteract,
    )
}

package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.db.MalImportPreview
import org.anibeaver.anibeaver.db.MalImportResult

@Composable
internal fun MalImportDialog(
    preview: MalImportPreview,
    onDismiss: () -> Unit,
    apply: suspend (MalImportPreview) -> MalImportResult,
) {
    val scope = rememberCoroutineScope()
    var applying by remember(preview) { mutableStateOf(false) }
    var failed by remember(preview) { mutableStateOf(false) }
    var result by remember(preview) { mutableStateOf<MalImportResult?>(null) }
    val count = preview.additions.size
    val anime = remember(preview) { preview.additions.count { it.category == EntryType.Anime } }
    val completed = result

    Dialog(
        onDismissRequest = { if (!applying) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !applying, dismissOnClickOutside = !applying),
    ) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("MyAnimeList import preview", style = MaterialTheme.typography.headlineSmall)
                    }
                    if (completed == null) {
                        item {
                            Text("This adds standalone local entries only. Existing entries are not edited or linked. Nothing leaves this device.")
                            Text("$count ready to add ($anime anime, ${count - anime} manga)")
                            val ambiguous = preview.ambiguous + preview.source.ambiguous
                            Text("${preview.source.rowCount} rows read · Skipped: ${preview.existing} existing, ${preview.source.duplicates} duplicate, $ambiguous ambiguous, ${preview.source.invalid} invalid or unsupported")
                            if (count == 0) Text("No new entries to add.")
                        }
                        if (failed) item { Text("Could not add entries. You can retry or cancel.", color = MaterialTheme.colorScheme.error) }
                        items(preview.additions, key = { "${it.category.id}:${it.malId}" }) { row ->
                            Column {
                                Text(row.title, style = MaterialTheme.typography.titleSmall)
                                val unit = if (row.category == EntryType.Anime) "episodes" else "chapters"
                                val total = if (row.total > 0) " / ${row.total}" else ""
                                Text("${row.category} · ${row.status} · ${row.progress}$total $unit")
                            }
                        }
                    } else {
                        item {
                            Text("Added ${completed.added.size} ${entryWord(completed.added.size)}. Existing entries were not changed.")
                            if (completed.noLongerMissing > 0) Text("${completed.noLongerMissing} skipped because the local library changed after preview.")
                        }
                    }
                }
                if (applying) LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !applying, onClick = onDismiss) {
                        Text(if (completed != null || count == 0) "Close" else "Cancel")
                    }
                    if (completed == null && count > 0) {
                        Button(enabled = !applying, onClick = {
                            if (applying || result != null) return@Button
                            applying = true
                            failed = false
                            scope.launch {
                                try {
                                    result = apply(preview)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    failed = true
                                } finally {
                                    applying = false
                                }
                            }
                        }) { Text("Add $count ${entryWord(count)}") }
                    }
                }
            }
        }
    }
}

private fun entryWord(count: Int) = if (count == 1) "entry" else "entries"

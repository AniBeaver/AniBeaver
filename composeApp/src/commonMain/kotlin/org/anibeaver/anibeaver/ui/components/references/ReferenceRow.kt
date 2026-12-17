package org.anibeaver.anibeaver.ui.components.references

import ReorderButtons
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.AutofillController.idIsValid
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.ui.components.basic.DarkTooltipBox

@Composable
internal fun ReferenceRow(
    reference: Reference,
    isArtworkSource: Boolean,
    forManga: Boolean,
    enabled: Boolean,
    canEdit: () -> Boolean,
    onNoteChange: (String) -> Unit,
    onSearch: () -> Unit,
    onUnlink: () -> Unit,
    onPreferArtwork: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    trackingFields: @Composable () -> Unit,
) {
    var showLinkMenu by remember(enabled) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val linked = reference.alId.isNotBlank()
    val valid = idIsValid(reference.alId)
    val linkAction = if (linked) "Manage AniList link" else "Link to AniList"
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = reference.note,
                    onValueChange = onNoteChange,
                    enabled = enabled,
                    singleLine = true,
                    label = { Text(if (forManga) "Reference note" else "Season name") },
                    modifier = Modifier.widthIn(min = 112.dp).weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onMoveUp != null || onMoveDown != null) {
                        ReorderButtons(onMoveUp.takeIf { enabled }, onMoveDown.takeIf { enabled }, Modifier.width(36.dp).height(48.dp))
                    }
                    Box {
                        DarkTooltipBox(linkAction) {
                            IconButton(onClick = {
                                if (canEdit()) {
                                    if (linked) showLinkMenu = true else onSearch()
                                }
                            }, enabled = enabled) {
                                Icon(Icons.Default.Link, contentDescription = linkAction)
                            }
                        }
                        DropdownMenu(expanded = showLinkMenu, onDismissRequest = { showLinkMenu = false }) {
                            DropdownMenuItem(text = { Text("Replace link") }, onClick = {
                                showLinkMenu = false
                                onSearch()
                            })
                            if (valid) {
                                DropdownMenuItem(text = { Text("Open on AniList") }, onClick = {
                                    showLinkMenu = false
                                    val type = if (forManga) "manga" else "anime"
                                    if (canEdit()) uriHandler.openUri("https://anilist.co/$type/${reference.alId}")
                                })
                                if (!reference.isPriority) {
                                    DropdownMenuItem(text = { Text("Prefer for artwork") }, onClick = {
                                        showLinkMenu = false
                                        onPreferArtwork()
                                    })
                                }
                            }
                            DropdownMenuItem(text = { Text("Unlink") }, onClick = {
                                showLinkMenu = false
                                onUnlink()
                            })
                        }
                    }
                    val removeLabel = "Remove ${reference.note.ifBlank { if (forManga) "reference" else "season" }}"
                    DarkTooltipBox(removeLabel) {
                        IconButton(onClick = onDelete, enabled = enabled) {
                            Icon(Icons.Default.Delete, contentDescription = removeLabel, tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (linked) {
                Text(
                    text = if (valid) {
                        val title = reference.name.ifBlank { "#${reference.alId}" }
                        "AniList: $title" + when {
                            !isArtworkSource -> ""
                            reference.isPriority -> " · preferred for artwork"
                            else -> " · default artwork source"
                        }
                    } else "Invalid AniList link",
                    color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            trackingFields()
        }
    }
}
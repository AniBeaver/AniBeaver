package org.anibeaver.anibeaver.ui.components.references

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.AutofillController.idIsValid
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.ui.components.anilist_searchbar.SearchCatalogOverlay
import org.anibeaver.anibeaver.ui.components.basic.DarkTooltipBox
import org.anibeaver.anibeaver.ui.components.showAlert

private sealed interface LinkTarget {
    data object New : LinkTarget
    data class Existing(val key: String) : LinkTarget
}

@Composable
internal fun EntryReferences(
    references: List<Reference>,
    forManga: Boolean,
    enabled: Boolean,
    canEdit: () -> Boolean,
    metadataEnabled: Boolean,
    onChooseMetadata: () -> Unit,
    onChange: ((List<Reference>) -> List<Reference>) -> Unit,
) {
    var showAddMenu by remember(enabled) { mutableStateOf(false) }
    var linkTarget by remember(enabled) { mutableStateOf<LinkTarget?>(null) }
    val addLabel = if (forManga) "Add reference" else "Add season"
    val defaultNote = if (forManga) "Reference" else "Season"
    val preferred = references.firstOrNull { it.isPriority && idIsValid(it.alId) }
        ?: references.firstOrNull { idIsValid(it.alId) }
    val hasInvalidLink = references.any { it.alId.isNotBlank() && !idIsValid(it.alId) }

    linkTarget?.let { target ->
        SearchCatalogOverlay(
            type = if (forManga) "MANGA" else "ANIME",
            onDismiss = { linkTarget = null },
            onSelect = selectLink@{ (id, title, episodeCount) ->
                if (!canEdit() || linkTarget != target) return@selectLink
                linkTarget = null
                val targetKey = (target as? LinkTarget.Existing)?.key
                val mediaId = id.toIntOrNull()?.takeIf { it > 0 } ?: return@selectLink
                if (references.any { it.editorKey != targetKey && it.alId.toIntOrNull() == mediaId }) {
                    showAlert("This AniList title is already linked to the entry.")
                } else {
                    onChange { current ->
                        when (target) {
                            LinkTarget.New -> current + Reference(
                                note = if (forManga) defaultNote else title,
                                alId = id,
                                name = title,
                                total = episodeCount,
                            )
                            is LinkTarget.Existing -> current.map { ref ->
                                if (ref.editorKey == target.key) ref.copy(alId = id, name = title, linkRevision = ref.linkRevision + 1) else ref
                            }
                        }
                    }
                }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (forManga) "AniList references" else "Seasons", style = MaterialTheme.typography.titleMedium)
                Box {
                    DarkTooltipBox(addLabel) {
                        IconButton(onClick = { if (canEdit()) showAddMenu = true }, enabled = enabled) {
                            Icon(Icons.Default.Add, contentDescription = addLabel)
                        }
                    }
                    DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (forManga) "Manual reference" else "Manual season") },
                            onClick = {
                                showAddMenu = false
                                if (canEdit()) onChange { it + Reference(note = defaultNote, alId = "") }
                            },
                        )
                        DropdownMenuItem(text = { Text("From AniList…") }, onClick = {
                            showAddMenu = false
                            if (canEdit()) linkTarget = LinkTarget.New
                        })
                    }
                }
            }
            if (preferred != null && !hasInvalidLink) {
                OutlinedButton(onClick = onChooseMetadata, enabled = metadataEnabled) {
                    Text("AniList metadata")
                }
            }
        }
        val metadataHint = when {
            hasInvalidLink -> "Replace or remove invalid AniList links to choose metadata."
            preferred != null -> null
            forManga -> "Use + to add an AniList reference, or link an existing one, to choose metadata."
            else -> "Use + to add a season from AniList, or link an existing season, to choose metadata."
        }
        if (metadataHint != null) {
            Text(metadataHint, style = MaterialTheme.typography.bodySmall)
        }
        references.forEachIndexed { index, ref ->
            key(ref.editorKey) {
                fun update(transform: (Reference) -> Reference) = onChange { rows ->
                    rows.map { if (it.editorKey == ref.editorKey) transform(it) else it }
                }
                fun move(by: Int) = onChange { rows ->
                    val from = rows.indexOfFirst { it.editorKey == ref.editorKey }
                    val to = from + by
                    if (from >= 0 && to in rows.indices) rows.toMutableList().apply { add(to, removeAt(from)) }
                    else rows
                }
                ReferenceRow(
                    reference = ref,
                    isArtworkSource = ref.editorKey == preferred?.editorKey,
                    forManga = forManga,
                    enabled = enabled,
                    canEdit = canEdit,
                    onNoteChange = { note -> update { it.copy(note = note) } },
                    onSearch = { if (canEdit()) linkTarget = LinkTarget.Existing(ref.editorKey) },
                    onUnlink = { update { it.copy(alId = "", name = "", isPriority = false, linkRevision = it.linkRevision + 1) } },
                    onPreferArtwork = { onChange { rows -> rows.map { it.copy(isPriority = it.editorKey == ref.editorKey) } } },
                    onDelete = { onChange { rows -> rows.filterNot { it.editorKey == ref.editorKey } } },
                    onMoveUp = if (index > 0) ({ move(-1) }) else null,
                    onMoveDown = if (index < references.lastIndex) ({ move(1) }) else null,
                ) {
                    SeasonTrackingFields(ref, forManga, enabled, canEdit, ::update)
                }
            }
        }
    }
}
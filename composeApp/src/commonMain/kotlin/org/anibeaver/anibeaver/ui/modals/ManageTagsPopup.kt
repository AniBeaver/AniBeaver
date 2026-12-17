package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.ui.AnimeViewModel
import org.anibeaver.anibeaver.ui.ManagedTagChange
import org.anibeaver.anibeaver.ui.ManagedTagTarget
import org.anibeaver.anibeaver.ui.ManagedTagWriteResult
import org.anibeaver.anibeaver.ui.components.tag_chips.TagRow
import org.anibeaver.anibeaver.ui.components.tag_chips.categoryLabel
import org.anibeaver.anibeaver.ui.components.tag_chips.usageLabel
import org.anibeaver.anibeaver.ui.managedTagUsages

private enum class TagSort(val label: String, val option: String) {
    Name("Name", "Name (A–Z)"), Usage("Usage", "Most used"),
}

private val tagNameOrder = compareBy<Tag>({ it.name.lowercase() }, { it.id })

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManageTagsModal(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onCreateTag: (TagType) -> Unit,
    viewModel: AnimeViewModel,
    createdTag: Tag? = null,
) {
    if (!show) return

    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<TagType?>(null) }
    var sort by remember { mutableStateOf(TagSort.Name) }
    var unusedOnly by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var pendingReveal by remember { mutableStateOf<Tag?>(null) }
    var editing by remember { mutableStateOf<ManagedTagTarget?>(null) }
    var deleting by remember { mutableStateOf<ManagedTagChange.Delete?>(null) }
    val searchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val tags = TagsController.tags.toList()
    val restoreRevision = TagsController.restoreRevision

    val entries = EntriesController.entries.toList()
    val usage = remember(entries) { managedTagUsages(entries) }
    fun matchingTags(nameQuery: String, category: TagType?) = tags.filter {
        (category == null || it.type == category) && it.name.contains(nameQuery, ignoreCase = true) &&
            (!unusedOnly || it.id !in usage)
    }.sortedWith(if (sort == TagSort.Usage) {
        compareByDescending<Tag> { usage[it.id].orEmpty().size }.then(tagNameOrder)
    } else tagNameOrder)
    val nameQuery = query.trim()
    val visibleTags = remember(tags, usage, nameQuery, category, sort, unusedOnly) { matchingTags(nameQuery, category) }

    LaunchedEffect(createdTag) {
        if (createdTag == null || TagsController.tags.none { it === createdTag }) return@LaunchedEffect
        pendingReveal = createdTag
        query = ""
        if (category != null) category = createdTag.type
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 680.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Manage Tags", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(onClick = { onCreateTag(category ?: TagType.GENRE) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Create new tag", softWrap = false)
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; listState.requestScrollToItem(0) },
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                    label = { Text("Search tags", softWrap = false) },
                    trailingIcon = if (query.isNotEmpty()) {{
                        IconButton(onClick = {
                            query = ""
                            listState.requestScrollToItem(0)
                            searchFocus.requestFocus()
                        }) { Icon(Icons.Default.Close, contentDescription = "Clear search") }
                    }} else null,
                    singleLine = true,
                )
                LaunchedEffect(Unit) { searchFocus.requestFocus() }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(null) + TagType.entries).forEach { type ->
                        FilterChip(
                            selected = type == category,
                            onClick = { category = type; listState.requestScrollToItem(0) },
                            label = { Text(type?.categoryLabel ?: "All", softWrap = false) },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        OutlinedButton(onClick = { sortMenu = true }) {
                            Text("Sort: ${sort.label}", softWrap = false)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            TagSort.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.option) }, onClick = {
                                    sort = option
                                    sortMenu = false
                                    listState.requestScrollToItem(0)
                                })
                            }
                        }
                    }
                    FilterChip(
                        selected = unusedOnly,
                        onClick = { unusedOnly = !unusedOnly; listState.requestScrollToItem(0) },
                        label = { Text("Unused only", softWrap = false) },
                    )
                    TextButton(onClick = onConfirm, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("Close", softWrap = false)
                    }
                }
                HorizontalDivider()
                Text(
                    "${visibleTags.size} of ${tags.size} tags",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).weight(1f, fill = false),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (visibleTags.isEmpty()) item {
                        Text(
                            if (tags.isEmpty()) "No tags yet. Use Create new tag to add one." else "No tags match your search or filters.",
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(visibleTags, key = { it.id }) { tag ->
                        // The projection may retain equal values after a restore; bind new actions
                        // to the current object only if it still matches what the row displayed.
                        fun target(): ManagedTagTarget? {
                            if (TagsController.restoreRevision != restoreRevision) return null
                            return TagsController.tags.firstOrNull { it == tag }?.let { ManagedTagTarget(it, restoreRevision) }
                        }
                        key(restoreRevision) {
                            TagRow(
                                tag, usage[tag.id].orEmpty().size,
                                onEdit = { editing = target() },
                                onDelete = {
                                    target()?.let { deleting = ManagedTagChange.Delete(it, usage[tag.id].orEmpty()) }
                                },
                            )
                        }
                    }
                }
                // Wait for the dialog's lazy content to receive the post-save projection. A
                // request made while the old filtered list is still laid out can be clamped.
                val reveal = pendingReveal
                val savedIndex = reveal?.let { saved -> visibleTags.indexOfFirst { it.id == saved.id } } ?: -1
                LaunchedEffect(reveal, savedIndex) {
                    if (savedIndex >= 0) {
                        if (TagsController.tags.any { it === reveal }) listState.scrollToItem(savedIndex)
                        pendingReveal = null
                    }
                }
            }
        }
    }

    editing?.let { target ->
        val original = target.tag
        TagEditDialog(
            original = original,
            tagChanged = !target.isCurrent(),
            usageCount = usage[original.id].orEmpty().size,
            onDismiss = { editing = null },
            save = { updated, complete ->
                viewModel.writeManagedTag(ManagedTagChange.Edit(target, updated), complete)
            },
        )
    }
    deleting?.let { confirmation ->
        val original = confirmation.original
        var pending by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<ManagedTagWriteResult?>(null) }
        var usageInvalidated by remember { mutableStateOf(false) }
        val affected = confirmation.confirmedEntries
        val changed = !confirmation.target.isCurrent() || failure == ManagedTagWriteResult.TagChanged
        val usageChanged = usageInvalidated || usage[original.id].orEmpty() != affected
        SideEffect { if (usageChanged) usageInvalidated = true }
        val cancel = { if (!pending) deleting = null }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("Delete tag?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when {
                        changed -> "This tag changed. Close this prompt and review it again."
                        usageChanged -> "Tag usage changed. Close this prompt and review it again before deleting."
                        affected.isNotEmpty() -> "This will remove “${original.name}” from ${usageLabel(affected.size)}. The entries themselves won’t be deleted."
                        else -> "Delete the unused tag “${original.name}”?"
                    })
                    if (!changed && !usageChanged && failure == ManagedTagWriteResult.Failed) {
                        Text("The tag wasn’t deleted. Try again.")
                    }
                }
            },
            dismissButton = { TextButton(onClick = cancel, enabled = !pending) { Text("Cancel") } },
            confirmButton = {
                Button(
                    enabled = !changed && !usageChanged && !pending,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    onClick = {
                        if (!changed && !usageChanged && !pending) {
                            pending = true
                            failure = null
                            viewModel.writeManagedTag(confirmation) { result ->
                                if (result == ManagedTagWriteResult.Applied) deleting = null
                                else {
                                    if (result == ManagedTagWriteResult.UsageChanged) usageInvalidated = true
                                    failure = result
                                    pending = false
                                }
                            }
                        }
                    },
                ) { Text(if (pending) "Deleting…" else "Delete tag") }
            },
        )
    }
}

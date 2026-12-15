package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.anibeaver.anibeaver.Screens
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryType

internal sealed interface PaletteAction {
    data class Navigate(val screen: Screens) : PaletteAction
    data class Add(val forManga: Boolean) : PaletteAction
    data class Edit(val id: Int) : PaletteAction
}

private data class PaletteItem(
    val action: PaletteAction,
    val label: String,
    val detail: String,
    val keywords: String = "",
)

private val paletteWordSeparator = Regex("\\s+")

private val commands = Screens.entries.map { screen ->
    PaletteItem(PaletteAction.Navigate(screen), "Go to ${screen.title}", "Navigation", "open ${screen.title}")
} + listOf(
    PaletteItem(PaletteAction.Add(false), "Add anime", "Manual entry", "create new anime"),
    PaletteItem(PaletteAction.Add(true), "Add manga", "Manual entry", "create new manga"),
)

private fun KeyEvent.isCommandPaletteShortcut(): Boolean =
    key == Key.K && (isCtrlPressed xor isMetaPressed) && !isShiftPressed && !isAltPressed

// A focus target on the root lets the preview handler see shortcuts before any control has focus.
@Composable
internal fun commandPaletteShortcutModifier(enabled: Boolean, onOpen: () -> Unit): Modifier {
    val rootFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { rootFocus.requestFocus() }
    return Modifier.onPreviewKeyEvent { event ->
        if (enabled && event.isCommandPaletteShortcut()) {
            if (event.type == KeyEventType.KeyDown) onOpen()
            true
        } else false
    }.focusRequester(rootFocus).focusable()
}

@Composable
internal fun CommandPalette(onDismiss: () -> Unit, onAction: (PaletteAction) -> Unit) {
    var query by remember { mutableStateOf("") }
    var selection by remember { mutableIntStateOf(0) }
    val searchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val results by remember {
        derivedStateOf {
            val text = query.trim()
            if (text.isEmpty()) commands else {
                val words = text.split(paletteWordSeparator)
                val titles = EntriesController.entries.mapNotNull { entry ->
                    val title = entry.entryData.title?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    if (!words.all { title.contains(it, ignoreCase = true) }) return@mapNotNull null
                    PaletteItem(
                        PaletteAction.Edit(entry.id), title,
                        if (entry.entryData.type == EntryType.Manga) "Edit local manga" else "Edit local anime",
                    )
                }.sortedWith(compareBy<PaletteItem> { !it.label.startsWith(text, ignoreCase = true) }
                    .thenBy { it.label.lowercase() })
                commands.filter { item ->
                    val search = "${item.label} ${item.detail} ${item.keywords}"
                    words.all { search.contains(it, ignoreCase = true) }
                } + titles
            }
        }
    }

    val selectedIndex = selection.coerceAtMost(results.lastIndex)
    LaunchedEffect(selectedIndex, results) {
        if (selectedIndex >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
            listState.scrollToItem(selectedIndex)
        }
    }

    // Dialog key events stay in their own focus layer; the app shortcut cannot run in editors.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(16.dp).onPreviewKeyEvent { event ->
                    if (event.isCommandPaletteShortcut()) return@onPreviewKeyEvent true
                    if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed || event.isShiftPressed) {
                        return@onPreviewKeyEvent false
                    }
                    when (event.key) {
                        Key.DirectionDown, Key.DirectionUp -> {
                            if (event.type == KeyEventType.KeyDown && results.isNotEmpty()) {
                                val delta = if (event.key == Key.DirectionDown) 1 else -1
                                selection = (selectedIndex + delta).coerceIn(0, results.lastIndex)
                            }
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            if (event.type == KeyEventType.KeyUp) results.getOrNull(selectedIndex)?.let { onAction(it.action) }
                            true
                        }
                        else -> false // The modal handles Escape and normal text-editing keys.
                    }
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Command palette", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        selection = 0
                        listState.requestScrollToItem(0)
                    },
                    label = { Text("Search commands and titles") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                )
                LaunchedEffect(Unit) { searchFocus.requestFocus() }
                if (results.isEmpty()) {
                    Text("No matching commands or titles.", modifier = Modifier.padding(12.dp))
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp).weight(1f, fill = false), state = listState) {
                        itemsIndexed(results, key = { _, item ->
                            when (val action = item.action) {
                                is PaletteAction.Navigate -> "route-${action.screen.name}"
                                is PaletteAction.Add -> "add-${action.forManga}"
                                is PaletteAction.Edit -> "edit-${action.id}"
                            }
                        }) { index, item ->
                            val selected = index == selectedIndex
                            Surface(
                                onClick = { onAction(item.action) },
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                                    .focusProperties { canFocus = false }
                                    .semantics { this.selected = selected },
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                    Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(item.detail, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
                Text("↑/↓ Select   ·   Enter Open   ·   Esc Close", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

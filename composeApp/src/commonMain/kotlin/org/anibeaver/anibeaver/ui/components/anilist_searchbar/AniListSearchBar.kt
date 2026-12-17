package org.anibeaver.anibeaver.ui.components.anilist_searchbar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.RequestType
import org.anibeaver.anibeaver.api.ValueSetter
import org.anibeaver.anibeaver.api.jsonStructures.PageQuery
import org.anibeaver.anibeaver.ui.components.basic.DarkTooltipBox
import org.koin.core.context.GlobalContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickSearchAddButton(
    alId: String,
    selectedName: String,
    onSelectionChange: (String, String) -> Unit,
    type: String = "ANIME"
) {
    var showSearchOverlay by remember { mutableStateOf(false) }

    val displayText = when {
        selectedName.isNotEmpty() -> selectedName
        alId.isNotEmpty() -> "✓ $alId"
        else -> "Link AniList"
    }

    val hasCheckmark = selectedName.isNotEmpty()

    val buttonText = formatButtonText(displayText, hasCheckmark, maxChars = 30)
    val fullText = (if (hasCheckmark) "✓ " else "") + displayText

    DarkTooltipBox(tooltip = fullText) {
        Button(
            onClick = { showSearchOverlay = true },
            modifier = Modifier.width(120.dp).heightIn(min = 40.dp),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                text = buttonText,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showSearchOverlay) {
        SearchOverlay(
            type = type,
            onDismiss = { showSearchOverlay = false },
            onSelect = { id, name ->
                onSelectionChange(id, name)
                showSearchOverlay = false
            }
        )
    }
}

private fun formatButtonText(text: String, hasCheckmark: Boolean, maxChars: Int): String {
    val prefix = if (hasCheckmark) "✓ " else ""
    val prefixLength = prefix.length

    return if (text.length + prefixLength <= maxChars) prefix + text
    else prefix + text.take(maxChars - prefixLength - 1) + "…"
}

@Composable
fun SearchOverlay(
    type: String,
    onDismiss: () -> Unit,
    onSelect: (String, String) -> Unit
) = SearchCatalogOverlay(type, onDismiss) { result -> onSelect(result.id, result.title) }

@Composable
internal fun SearchCatalogOverlay(
    type: String,
    onDismiss: () -> Unit,
    onSelect: (SearchSuggestion) -> Unit,
) {
    val apiHandler: ApiHandler = GlobalContext.get().get()
    CatalogSearchDialog(type, onDismiss, onSelect) { query ->
        var suggestions = emptyList<SearchSuggestion>()
        apiHandler.makeRequest(
            variables = mapOf("page" to "1", "perPage" to "10", "search" to query, "type" to type),
            valueSetter = ValueSetter { page: PageQuery ->
                suggestions = page.data.page.media.map { media ->
                    SearchSuggestion(
                        media.id.toString(),
                        media.title.english ?: media.title.native ?: "Unknown",
                        episodeCount = media.episodes?.takeIf { type == "ANIME" && it > 0 },
                    )
                }
            },
            requestType = RequestType.PAGE
        )
        suggestions
    }
}

private sealed interface SearchStatus {
    data object Idle : SearchStatus
    data object Loading : SearchStatus
    data object Failed : SearchStatus
    data class Results(val suggestions: List<SearchSuggestion>) : SearchStatus
}

@Composable
private fun CatalogSearchDialog(
    type: String,
    onDismiss: () -> Unit,
    onSelect: (SearchSuggestion) -> Unit,
    search: suspend (String) -> List<SearchSuggestion>
) {
    var searchText by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    val query = searchText.trim()
    var status: SearchStatus by remember(type, query, retry) {
        mutableStateOf(if (query.isEmpty()) SearchStatus.Idle else SearchStatus.Loading)
    }
    val focusRequester = remember { FocusRequester() }
    val latestSearch by rememberUpdatedState(search)
    val media = if (type == "MANGA") "manga" else "anime"
    val article = if (type == "MANGA") "a" else "an"

    LaunchedEffect(type, query, retry) {
        if (query.isEmpty()) return@LaunchedEffect
        delay(300)
        try {
            val results = latestSearch(query)
            ensureActive()
            status = SearchStatus.Results(results)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ensureActive()
            status = SearchStatus.Failed
        }
    }

    val suggestions = (status as? SearchStatus.Results)?.suggestions.orEmpty()
    var highlighted by remember(type, query, retry) { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    LaunchedEffect(highlighted, suggestions) {
        if (highlighted in suggestions.indices && listState.layoutInfo.visibleItemsInfo.none { it.index == highlighted }) {
            listState.scrollToItem(highlighted)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(
            modifier = Modifier.padding(16.dp).widthIn(max = 600.dp).fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Search AniList for $media", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown || suggestions.isEmpty() || searchText.trim() != query) {
                                false
                            } else when (event.key) {
                                Key.DirectionDown -> {
                                    highlighted = (highlighted + 1).coerceAtMost(suggestions.lastIndex)
                                    true
                                }
                                Key.DirectionUp -> {
                                    highlighted = (highlighted - 1).coerceAtLeast(0)
                                    true
                                }
                                Key.Enter, Key.NumPadEnter -> {
                                    suggestions.getOrNull(highlighted)?.let(onSelect)
                                    true
                                }
                                else -> false
                            }
                        }
                )
                LaunchedEffect(Unit) { focusRequester.requestFocus() }

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    when (status) {
                        SearchStatus.Idle -> Text("Enter $article $media title to search.")
                        SearchStatus.Loading -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Searching AniList…")
                        }
                        SearchStatus.Failed -> {
                            Text("Couldn’t search AniList. Check your connection and try again.", color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { retry++; focusRequester.requestFocus() }) { Text("Retry") }
                        }
                        is SearchStatus.Results -> if (suggestions.isEmpty()) {
                            Text("No results for “$query”. Try a different title.")
                        } else {
                            Text("↑/↓ to move · Enter to select", style = MaterialTheme.typography.bodySmall)
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                itemsIndexed(suggestions, key = { _, suggestion -> suggestion.id }) { index, suggestion ->
                                    Card(
                                        onClick = { onSelect(suggestion) },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = if (index == highlighted) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text(suggestion.title, style = MaterialTheme.typography.bodyLarge)
                                            Text("AniList ID: ${suggestion.id}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal data class SearchSuggestion(val id: String, val title: String, val episodeCount: Int? = null)

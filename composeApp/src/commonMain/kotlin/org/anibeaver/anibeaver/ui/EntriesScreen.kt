package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.db.canIncrementProgress
import org.anibeaver.anibeaver.ui.components.CardGroup
import org.anibeaver.anibeaver.ui.components.EntryCard
import org.anibeaver.anibeaver.ui.components.basic.SimpleDropdown
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.components.showConfirmation
import org.anibeaver.anibeaver.ui.modals.*
import org.anibeaver.anibeaver.ui.theme.Typography
import kotlin.math.max

@Composable
fun EntriesScreen(
    forManga: Boolean,
    viewModel: AnimeViewModel,
    onAddManual: () -> Unit,
    onAddFromAniList: () -> Unit,
    showAddActions: Boolean = true,
) {
    if (!viewModel.libraryCacheAvailable) {
        Text(LIBRARY_REFRESH_REQUIRED, Modifier.padding(16.dp))
        return
    }
    val quickProgress = remember(viewModel, forManga) { QuickProgressActions(viewModel) }
    val snackbar = remember(quickProgress) { SnackbarHostState() }
    val change = quickProgress.lastChange
    LaunchedEffect(change, snackbar) {
        if (change != null) {
            val target = when {
                change.partId == null -> "Entry"
                forManga -> "Part"
                else -> "Season"
            }
            if (snackbar.showSnackbar("$target progress: ${change.progress}", "Undo", duration = SnackbarDuration.Long)
                == SnackbarResult.ActionPerformed
            ) {
                quickProgress.undo(change)
            }
        }
    }
    var showEditEntryPopup by remember { mutableStateOf(false) }
    var showAutofillPopup by remember { mutableStateOf(false) }
    var currentEditedEntryId by remember { mutableStateOf<Int?>(null) }
    var editorBase by remember { mutableStateOf<EntryData?>(null) }
    var editorSaving by remember { mutableStateOf(false) }
    var editorSaveResult by remember { mutableStateOf<EditorSaveResult?>(null) }
    var showManageTags by remember { mutableStateOf(false) }
    var filterDraftRevision by remember(viewModel, forManga) { mutableStateOf<Long?>(null) }
    val draftRevision = filterDraftRevision
    val tagFilterRevision by viewModel.tagFilterRevision.collectAsState()
    var showNewTagPopupFromManage by remember { mutableStateOf(false) }
    var newTagTypeFromManage by remember { mutableStateOf(TagType.GENRE) }
    var creatingTag by remember { mutableStateOf(false) }
    var createTagFailed by remember { mutableStateOf(false) }
    var createdTag by remember { mutableStateOf<Tag?>(null) }
    var sortBy by remember { mutableStateOf(SortingBy.Rating) }
    var sortOrder by remember { mutableStateOf(SortingType.Descending) }
    var groupByStatus by remember { mutableStateOf(true) }
    var titleSearch by rememberSaveable(forManga) { mutableStateOf("") }

    val filterData by if (forManga) viewModel.mangaFilterData.collectAsState() else viewModel.animeFilterData.collectAsState()
    val collapsedStatuses by if (forManga) viewModel.mangaCollapsedStatuses.collectAsState() else viewModel.animeCollapsedStatuses.collectAsState()

    val filterState = AnimeFilterState(
        filterData = filterData,
        onFilterChange = { if (forManga) viewModel.updateMangaFilterData(it) else viewModel.updateAnimeFilterData(it) },
        collapsedStatuses = collapsedStatuses,
        onCollapsedStatusesChange = {
            if (forManga) viewModel.updateMangaCollapsedStatuses(it) else viewModel.updateAnimeCollapsedStatuses(
                it
            )
        })

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cardSpacing = 8.dp
        val gridWidth = (maxWidth - cardSpacing * 2).coerceAtLeast(0.dp)
        val columns = max(1, ((gridWidth + cardSpacing) / (340.dp + cardSpacing)).toInt())
        val cardWidth = ((gridWidth - cardSpacing * (columns - 1)) / columns).coerceAtMost(440.dp)

        fun showEntryPopup(entry: Entry, alsoShowAutofillPopup: Boolean = false) {
            if (showEditEntryPopup || !viewModel.libraryCacheAvailable) return
            if (EntriesController.getEntryDataById(entry.id) !== entry.entryData) return
            currentEditedEntryId = entry.id
            editorBase = entry.entryData
            editorSaveResult = null
            showAutofillPopup = alsoShowAutofillPopup
            showEditEntryPopup = true
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        ) {
            EntriesController.entriesVersion // trigger recomposition on version change
            val currentEntryType = if (forManga) EntryType.Manga else EntryType.Anime
            val entriesOfCurrentType = EntriesController.entries.filter { it.entryData.type == currentEntryType }
            val applied = filterState.filterData ?: defaultFilterData
            val catalog = if (applied.selectedTagIds.isEmpty()) emptyList() else TagsController.tags.toList()
            val tagTypes = remember(catalog) { catalog.associate { it.id to it.type } }
            val criteria = remember(applied, tagTypes, currentEntryType) { applied.activeCriteria(tagTypes, currentEntryType) }
            val matchesFilters = remember(applied, tagTypes, currentEntryType) { applied.entryPredicate(tagTypes, currentEntryType) }
            val query = titleSearch.trim()
            val searchedEntries = entriesOfCurrentType.filter {
                query.isEmpty() || it.entryData.title?.contains(query, ignoreCase = true) == true
            }
            val matchingEntries = searchedEntries.filter { matchesFilters(it.entryData) }

            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (forManga) "Manga" else "Anime",
                        style = Typography.headlineLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (showAddActions) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onAddManual) { Text(if (forManga) "Add manga" else "Add anime") }
                            OutlinedButton(onClick = onAddFromAniList) { Text("Add from AniList") }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = titleSearch,
                            onValueChange = { titleSearch = it },
                            label = { Text("Search titles") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        if (titleSearch.isNotEmpty()) {
                            TextButton(onClick = { titleSearch = "" }) { Text("Clear search") }
                        }
                    }
                    TextButton(onClick = { filterDraftRevision = viewModel.tagFilterRevision.value }) { Text("Filter entries") }
                    TextButton(onClick = { showManageTags = true }) { Text("Manage tags") }
                }
                FilterInfo(criteria, matchingEntries.size, entriesOfCurrentType.size, filterState::clear)

                Card {
                    FlowRow(
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        SimpleDropdown(
                            options = SortingBy.entries,
                            selectedOption = sortBy,
                            onOptionSelected = { sortBy = it },
                            label = "Sort by",
                            modifier = Modifier.width(152.dp)
                        )
                        SimpleDropdown(
                            options = SortingType.entries,
                            selectedOption = sortOrder,
                            onOptionSelected = { sortOrder = it },
                            label = "Sort order",
                            modifier = Modifier.width(180.dp)
                        )
                        Row(
                            modifier = Modifier.heightIn(min = 48.dp).toggleable(
                                value = groupByStatus,
                                role = Role.Checkbox,
                                onValueChange = { groupByStatus = it },
                            ).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Group by status:")
                            Checkbox(checked = groupByStatus, onCheckedChange = null)
                        }
                        if (groupByStatus && query.isEmpty()) {
                            TextButton(onClick = filterState::collapseAll) { Text("Collapse All") }
                            TextButton(onClick = filterState::expandAll) { Text("Expand All") }
                        }
                    }
                }
            }

            if (showEditEntryPopup) {
                EditEntryPopup(
                    show = showEditEntryPopup,
                    onDismiss = { showEditEntryPopup = false },
                    onConfirm = { entryData ->
                        if (!editorSaving && editorSaveResult != EditorSaveResult.Conflict) {
                            editorSaving = true
                            editorSaveResult = null
                            viewModel.upsertAnimeEntry(currentEditedEntryId, entryData.copy(
                                trackingRevision = editorBase?.trackingRevision,
                            )) { result ->
                                editorSaving = false
                                editorSaveResult = result
                                if (result == EditorSaveResult.Saved) showEditEntryPopup = false
                            }
                        }
                    },
                    forceShowAutofillPopup = showAutofillPopup,
                    alIdToBePassed = "",
                    initialValues = editorBase,
                    forManga = forManga,
                    saving = editorSaving,
                    saveConflict = editorSaveResult == EditorSaveResult.Conflict,
                    saveFailed = editorSaveResult == EditorSaveResult.Failed,
                )
            }
            ManageTagsModal(
                show = showManageTags,
                onDismiss = { showManageTags = false; createdTag = null },
                onConfirm = { showManageTags = false; createdTag = null },
                onCreateTag = { tagType ->
                    createTagFailed = false
                    createdTag = null
                    newTagTypeFromManage = tagType
                    showNewTagPopupFromManage = true
                },
                viewModel = viewModel,
                createdTag = createdTag,
            )

            if (draftRevision != null && draftRevision == tagFilterRevision) key(draftRevision) {
                FilterPopup(
                    show = true,
                    onDismiss = { filterDraftRevision = null },
                    onConfirm = { data ->
                        if (draftRevision == viewModel.tagFilterRevision.value) {
                            filterState.onFilterChange(data)
                            filterDraftRevision = null
                        }
                    },
                    previewEntries = searchedEntries.map { it.entryData },
                    hasTitleSearch = query.isNotEmpty(),
                    initialFilter = filterState.filterData,
                    forManga = forManga,
                )
            }
            NewTagPopup(
                show = showNewTagPopupFromManage,
                onDismiss = { if (!creatingTag) showNewTagPopupFromManage = false },
                onConfirm = { name, color, type ->
                    if (!creatingTag) {
                        creatingTag = true
                        createTagFailed = false
                        viewModel.addStandaloneTag(name, color, type) { saved ->
                            creatingTag = false
                            createTagFailed = saved == null
                            if (saved != null) {
                                createdTag = saved
                                showNewTagPopupFromManage = false
                            }
                        }
                    }
                },
                initialType = newTagTypeFromManage,
                excludedTypes = if (forManga) listOf(TagType.STUDIO) else listOf(TagType.AUTHOR),
                saving = creatingTag,
                saveFailed = createTagFailed,
            )

            Spacer(Modifier.height(8.dp))

            when {
                entriesOfCurrentType.isEmpty() -> Text(
                    if (forManga) "No manga in your library yet." else "No anime in your library yet."
                )
                matchingEntries.isEmpty() -> Text("No entries match your search or filters.")
                else -> EntryGrid(
                    entriesToShow = sortEntries(matchingEntries, sortBy, sortOrder),
                    columns = columns,
                    cardWidth = cardWidth,
                    cardSpacing = cardSpacing,
                    onEdit = { entry -> showEntryPopup(entry) },
                    onDelete = { entry ->
                        val rendered = entry.entryData
                        val revision = rendered.trackingRevision
                        when {
                            !viewModel.libraryCacheAvailable -> showAlert(LIBRARY_REFRESH_REQUIRED)
                            revision == null || EntriesController.getEntryDataById(entry.id) !== rendered ->
                                showAlert(ENTRY_DELETE_CHANGED)
                            else -> showConfirmation(
                                message = "Delete \"${rendered.title ?: "this entry"}\"?",
                                onAccept = { viewModel.deleteAnimeEntry(entry.id, revision) },
                            )
                        }
                    },
                    groupByStatus = groupByStatus,
                    searching = query.isNotEmpty(),
                    quickProgress = quickProgress,
                    filterState = filterState,
                    forManga = forManga
                )
            }
        }
        key(snackbar) {
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).widthIn(max = 440.dp).padding(8.dp)) { data ->
                Snackbar(action = {
                    TextButton(onClick = data::performAction, enabled = !quickProgress.busy) { Text("Undo") }
                }) { Text(data.visuals.message) }
            }
        }
    }
}


data class AnimeFilterState(
    var filterData: FilterData? = null,
    val onFilterChange: (FilterData?) -> Unit,
    var collapsedStatuses: Set<Int> = emptySet(),
    val onCollapsedStatusesChange: (Set<Int>) -> Unit = {}
) {
    private val allStatusIds: Set<Int>
        get() = Status.entries.map { it.id }.toSet()

    fun clear() = onFilterChange(defaultFilterData)

    fun toggleStatusExpanded(statusId: Int) {
        collapsedStatuses = if (statusId in collapsedStatuses) {
            collapsedStatuses - statusId
        } else {
            collapsedStatuses + statusId
        }
        onCollapsedStatusesChange(collapsedStatuses)
    }

    fun isStatusExpanded(statusId: Int): Boolean = statusId !in collapsedStatuses

    fun collapseAll() {
        collapsedStatuses = allStatusIds
        onCollapsedStatusesChange(collapsedStatuses)
    }

    fun expandAll() {
        collapsedStatuses = emptySet()
        onCollapsedStatusesChange(collapsedStatuses)
    }
}


private fun sortEntries(entries: List<Entry>, primarySortBy: SortingBy, sortType: SortingType): List<Entry> {
    fun ascending(by: SortingBy): Comparator<Entry> = when (by) {
        SortingBy.Rating -> compareBy { it.entryData.rating }
        SortingBy.Title -> compareBy { it.entryData.title?.lowercase() }
        SortingBy.Rewatches -> compareBy { it.entryData.rewatches }
        SortingBy.Year -> compareBy { it.entryData.releaseYear.toIntOrNull() ?: Int.MIN_VALUE }
        SortingBy.Length -> compareBy { it.entryData.episodesTotal }
    }

    val primary = ascending(primarySortBy).let {
        if (sortType == SortingType.Descending) it.reversed() else it
    }
    val tiebreakerPriorities = listOf(
        SortingBy.Rating, SortingBy.Title, SortingBy.Rewatches, SortingBy.Year, SortingBy.Length
    )
    val comparator = tiebreakerPriorities.filterNot { it == primarySortBy }.fold(primary) { order, by ->
        val next = ascending(by)
        order.then(if (by == SortingBy.Rating) next.reversed() else next)
    }
    return entries.sortedWith(comparator)
}

@Composable
private fun EntryQuickProgress(entry: Entry, forManga: Boolean, actions: QuickProgressActions) {
    val data = entry.entryData
    val unit = if (forManga) "chapter" else "episode"
    val partKind = if (forManga) "Part" else "Season"
    val eligible = remember(data) {
        data.references.filter { it.persistedId > 0 && canIncrementProgress(it.progress, it.total) }
    }
    val standalone = data.references.isEmpty()
    val needsChoice = eligible.size > 1
    var expanded by remember(data) { mutableStateOf(false) }
    Box {
        Button(
            onClick = {
                when {
                    standalone -> actions.increment(entry.id, data, null)
                    needsChoice -> expanded = true
                    else -> eligible.singleOrNull()?.let { actions.increment(entry.id, data, it.persistedId) }
                }
            },
            enabled = !actions.busy && if (standalone) canIncrementProgress(data.episodesProgress, data.episodesTotal) else eligible.isNotEmpty(),
            modifier = Modifier.size(32.dp).semantics {
                contentDescription = if (needsChoice) "Choose a ${partKind.lowercase()} to add one $unit" else "Add one $unit"
            },
            contentPadding = PaddingValues(0.dp),
        ) { Text("+1", maxLines = 1, softWrap = false) }
        if (needsChoice) DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.widthIn(max = 300.dp)) {
            data.references.forEachIndexed { index, reference ->
                val name = reference.note.trim().ifEmpty { reference.name.trim() }
                val label = "$partKind ${index + 1}" + if (name.isNotEmpty()) " · $name" else ""
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val total = reference.total?.takeIf { it > 0 }?.toString() ?: "?"
                            Text("${reference.progress ?: 0} / $total ${unit}s")
                        }
                    },
                    onClick = {
                        expanded = false
                        actions.increment(entry.id, data, reference.persistedId)
                    },
                    enabled = !actions.busy && reference in eligible,
                )
            }
        }
    }
}

@Composable
private fun FilterInfo(
    criteria: List<String>,
    matchingCount: Int,
    totalCount: Int,
    onClearFilters: () -> Unit
) {
    if (criteria.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val count = "${criteria.size} active ${if (criteria.size == 1) "criterion" else "criteria"}"
        Text("$count · Results: $matchingCount of $totalCount", style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = onClearFilters) { Text("Clear filters") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        criteria.forEach { label ->
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EntryGrid(
    entriesToShow: List<Entry>,
    columns: Int,
    cardWidth: Dp,
    cardSpacing: Dp,
    groupByStatus: Boolean,
    searching: Boolean,
    onEdit: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    quickProgress: QuickProgressActions,
    filterState: AnimeFilterState,
    forManga: Boolean
) {
    val UNGROUPED_STATUS_ID = -1

    val groupedEntries = entriesToShow.groupBy { entry ->
        if (groupByStatus) entry.entryData.status.id else UNGROUPED_STATUS_ID
    }

    val statusesToDisplay = if (groupByStatus) {
        Status.entries.map { it.id }
    } else {
        listOf(UNGROUPED_STATUS_ID)
    }


    statusesToDisplay.forEach { statusId ->
        val entriesForThisStatus = groupedEntries[statusId] ?: emptyList()
        val isStatusExpanded = searching || filterState.isStatusExpanded(statusId)
        val hasFilteredEntries = entriesForThisStatus.isNotEmpty()

        if (hasFilteredEntries) {
            CardGroup(
                statusId = statusId, onCollapseClicked = if (searching) null else {
                    { filterState.toggleStatusExpanded(statusId) }
                }, cardSpacing = cardSpacing, invisible = !groupByStatus, isExpanded = isStatusExpanded
            )

            if (isStatusExpanded) {
                entriesForThisStatus.chunked(columns).forEach { rowEntries ->
                    Row(
                        Modifier.padding(horizontal = cardSpacing, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(cardSpacing),
                    ) {
                        rowEntries.forEach { entry ->
                            key(entry.id, entry.entryData.trackingRevision) {
                                EntryCard(
                                    entry = entry,
                                    onEdit = { onEdit(entry) },
                                    onDelete = { onDelete(entry) },
                                    forManga = forManga,
                                    cardWidth = cardWidth,
                                    progressActions = {
                                        EntryQuickProgress(entry, forManga, quickProgress)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

}
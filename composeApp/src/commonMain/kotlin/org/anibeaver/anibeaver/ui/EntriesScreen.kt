package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.ui.components.CardGroup
import org.anibeaver.anibeaver.ui.components.EntryCard
import org.anibeaver.anibeaver.ui.components.basic.SimpleDropdown
import org.anibeaver.anibeaver.ui.components.showConfirmation
import org.anibeaver.anibeaver.ui.modals.*
import org.anibeaver.anibeaver.ui.theme.Typography
import org.jetbrains.compose.ui.tooling.preview.Preview
import kotlin.math.max

@Composable
@Preview
fun EntriesScreen(
    navController: NavHostController = rememberNavController(),
    forManga: Boolean,
    viewModel: AnimeViewModel = AnimeViewModel()
) {
    var showEditEntryPopup by remember { mutableStateOf(false) }
    var showAutofillPopup by remember { mutableStateOf(false) }
    var currentEditedEntryId by remember { mutableStateOf<Int?>(null) }
    var showManageTags by remember { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }
    var showNewTagPopupFromManage by remember { mutableStateOf(false) }
    var newTagTypeFromManage by remember { mutableStateOf(TagType.GENRE) }
    var sortBy by remember { mutableStateOf(SortingBy.Rating) }
    var sortOrder by remember { mutableStateOf(SortingType.Ascending) }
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
        val cardWidth = 360.dp
        val cardSpacing = 6.dp
        val totalWidth = maxWidth
        val columns = max(1, ((totalWidth + cardSpacing) / (cardWidth + cardSpacing)).toInt())

        fun showEntryPopup(id: Int?, alsoShowAutofillPopup: Boolean = false) { //id = null for empty
            currentEditedEntryId = id
            showAutofillPopup = alsoShowAutofillPopup
            showEditEntryPopup = true
        }

        Column(
            Modifier.fillMaxSize()
        ) {
            Text(if (forManga) "Manga" else "Anime", style = Typography.headlineLarge)

            Row(
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = titleSearch,
                    onValueChange = { titleSearch = it },
                    label = { Text("Search titles") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (titleSearch.isNotEmpty()) {
                    TextButton(onClick = { titleSearch = "" }) { Text("Clear search") }
                }
            }

            EntriesController.entriesVersion // trigger recomposition on version change
            val currentEntryType = if (forManga) EntryType.Manga else EntryType.Anime
            val entriesOfCurrentType = EntriesController.entries.filter { it.entryData.type == currentEntryType }
            val filteredEntries = entriesOfCurrentType.filter { it.matchesFilter(filterState.filterData) }
            val query = titleSearch.trim()
            val matchingEntries = if (query.isEmpty()) filteredEntries else filteredEntries.filter {
                it.entryData.title?.contains(query, ignoreCase = true) == true
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = { showManageTags = true }, modifier = Modifier.height(48.dp)) {
                        Text("Manage tags")
                    }
                    Button(onClick = { showFilter = true }, modifier = Modifier.height(48.dp)) {
                        Text("Filter entries")
                    }

                    FilterInfo(
                        filteredCount = filteredEntries.size,
                        hiddenCount = entriesOfCurrentType.size - filteredEntries.size,
                        onClearFilters = { filterState.clear() }
                    )
                }

                Card {
                    FlowRow(
                        Modifier.heightIn(min = 72.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        SimpleDropdown(
                            options = SortingBy.entries,
                            selectedOption = sortBy,
                            onOptionSelected = { sortBy = it },
                            label = "Sort by",
                            modifier = Modifier.width(160.dp)
                        )
                        SimpleDropdown(
                            options = SortingType.entries,
                            selectedOption = sortOrder,
                            onOptionSelected = { sortOrder = it },
                            label = "Sort order",
                            modifier = Modifier.width(160.dp)
                        )
                    }
                }
                Card {
                    Row(
                        Modifier.heightIn(min = 72.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Group by status:")
                        Checkbox(
                            checked = groupByStatus,
                            onCheckedChange = { checked -> groupByStatus = checked }
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = { filterState.collapseAll() }, modifier = Modifier.height(48.dp)) {
                        Text("Collapse All")
                    }
                    Button(onClick = { filterState.expandAll() }, modifier = Modifier.height(48.dp)) {
                        Text("Expand All")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (showEditEntryPopup) {
                EditEntryPopup(
                    show = showEditEntryPopup,
                    onDismiss = { showEditEntryPopup = false },
                    onConfirm = { entryData ->
                        viewModel.upsertAnimeEntry(currentEditedEntryId, entryData)
                        showEditEntryPopup = false
                    },
                    forceShowAutofillPopup = showAutofillPopup,
                    alIdToBePassed = "",
                    initialValues = EntriesController.getEntryDataById(currentEditedEntryId),
                    forManga = forManga
                )
            }
            ManageTagsModal(
                show = showManageTags,
                onDismiss = { showManageTags = false },
                onConfirm = { showManageTags = false },
                onCreateTag = { tagType ->
                    newTagTypeFromManage = tagType
                    showNewTagPopupFromManage = true
                },
                viewModel = viewModel
            )

            FilterPopup(
                show = showFilter,
                onDismiss = { showFilter = false },
                onConfirm = { data ->
                    filterState.onFilterChange(data)
                    showFilter = false
                },
                initialFilter = filterState.filterData,
                forManga = forManga
            )
            NewTagPopup(
                show = showNewTagPopupFromManage,
                onDismiss = { showNewTagPopupFromManage = false },
                onConfirm = { name, color, type ->
                    viewModel.addStandaloneTag(name, color, type)
                    showNewTagPopupFromManage = false
                },
                initialType = newTagTypeFromManage,
                excludedTypes = if (forManga) listOf(TagType.STUDIO) else listOf(TagType.AUTHOR)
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
                    onEdit = { entryId -> showEntryPopup(entryId) },
                    onDelete = { entryId ->
                        val entryName = EntriesController.getEntryDataById(entryId)?.title ?: "this entry"
                        showConfirmation(
                            message = "Delete \"$entryName\"?", onAccept = {
                                viewModel.deleteAnimeEntry(entryId)
                            })
                    },
                    groupByStatus = groupByStatus,
                    filterState = filterState,
                    forManga = forManga
                )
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

    fun statusWeight(s: Status) = when (s) {
        Status.Watching -> 10
        Status.Paused -> 1
        Status.Planning -> 3
        Status.Completed -> 5
        Status.Dropped -> 0
    }

    val comparators: Map<SortingBy, Comparator<Entry>> =
        mapOf(
            SortingBy.Rating to compareBy<Entry> { it.entryData.rating }.reversed(), //TODO: sorting by title is the only one where the default makes sense to be descending... Not sure if this is the best solution though
            SortingBy.Title to compareBy<Entry> { it.entryData.title?.lowercase() },
            SortingBy.Rewatches to compareBy<Entry> { it.entryData.rewatches },
            SortingBy.Year to compareBy({ it.entryData.releaseYear.toIntOrNull() ?: Int.MIN_VALUE }),
            SortingBy.Length to compareBy { it.entryData.episodesTotal })

    val defaultTiebreakerPriorities = listOf( // tiebreaker priority
        SortingBy.Rating, SortingBy.Title, SortingBy.Rewatches, SortingBy.Year, SortingBy.Length
    )

    val secondarySortBys = listOf(primarySortBy) + defaultTiebreakerPriorities.filterNot { it == primarySortBy }

    val statusComparator = compareBy<Entry> { statusWeight(it.entryData.status) }.reversed()

    val chainedComparator: Comparator<Entry> =
        secondarySortBys.mapNotNull { comparators[it] }.fold(comparators[primarySortBy]) { acc, next ->
            acc!!.thenComparing(next)
        }!!

    val finalComparator = if (sortType == SortingType.Ascending) chainedComparator
    else chainedComparator.reversed()

    return entries.sortedWith(finalComparator).sortedWith(statusComparator)
}

@Composable
private fun FilterInfo(
    filteredCount: Int,
    hiddenCount: Int,
    onClearFilters: () -> Unit
) {
    if (hiddenCount > 0) {
        val entryWord = if (filteredCount == 1) "entry" else "entries"
        val hiddenWord = if (hiddenCount == 1) "entry" else "entries"
        Text(
            "Filters match $filteredCount $entryWord. $hiddenCount $hiddenWord hidden.",
            color = Color.Gray
        )
        Button(
            onClick = onClearFilters,
            modifier = Modifier.height(48.dp)
        ) {
            Text("Clear filters")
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
    onEdit: (Int) -> Unit,
    onDelete: (Int) -> Unit,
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
        val isStatusExpanded = filterState.isStatusExpanded(statusId)
        val hasFilteredEntries = entriesForThisStatus.isNotEmpty()

        if (hasFilteredEntries) {
            CardGroup(
                statusId = statusId, onCollapseClicked = {
                    filterState.toggleStatusExpanded(statusId)
                }, cardSpacing = cardSpacing, invisible = !groupByStatus, isExpanded = isStatusExpanded
            )

            if (isStatusExpanded) {
                entriesForThisStatus.chunked(columns).forEach { rowEntries ->
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(cardSpacing)) {
                        Spacer(Modifier.width(cardSpacing))
                        rowEntries.forEach { entry ->
                            EntryCard(
                                entry = entry,
                                onEdit = { onEdit(entry.id) },
                                onDelete = { onDelete(entry.id) },
                                forManga = forManga,
                                cardWidth = cardWidth
                            )
                            Spacer(Modifier.width(cardSpacing))
                        }
                        repeat(columns - rowEntries.size) { Spacer(Modifier.width(cardWidth + cardSpacing)) }
                    }
                }
            }
        }
    }

}
package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.ui.components.parseHexColor
import kotlin.math.roundToInt

val defaultFilterData = FilterData()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterPopup(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (FilterData) -> Unit,
    previewEntries: List<EntryData>,
    hasTitleSearch: Boolean,
    initialFilter: FilterData? = null,
    forManga: Boolean = false,
) {
    if (!show) return

    val entryType = if (forManga) EntryType.Manga else EntryType.Anime
    val catalog = TagsController.tags.toList()
    val tagTypes = remember(catalog) { catalog.associate { it.id to it.type } }
    val tags = remember(catalog, entryType) {
        catalog.filter { it.type.appliesTo(entryType) }.sortedBy { it.name.lowercase() }
    }
    val initial = initialFilter ?: defaultFilterData
    var filter by remember { mutableStateOf(initial) }
    var years by remember { mutableStateOf(FilterBounds(initial.minYear.orEmpty(), initial.maxYear.orEmpty())) }
    var ratings by remember {
        mutableStateOf(FilterBounds(initial.minRating?.toString().orEmpty(), initial.maxRating?.toString().orEmpty()))
    }
    var tagsTab by remember { mutableStateOf(false) }
    var tagQuery by remember { mutableStateOf("") }
    var selectedTagsOnly by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val generalScroll = rememberScrollState()
    val general = remember(scope, generalScroll) { GeneralFilterNavigation(scope, generalScroll) }
    val yearsResult = years.validate("year", "Enter a year from 1 to 9999.", ::parseFilterYear)
    val ratingsResult = ratings.validate("rating", "Enter a finite, non-negative rating.", ::parseFilterRating)
    val invalidBounds = yearsResult.error != null || ratingsResult.error != null
    val selectedTagIds = filter.applicableTagIds(tagTypes, entryType)
    val unavailableTags = filter.hasUnavailableTags(tagTypes, entryType)
    val draft = if (invalidBounds || unavailableTags) null else filter.copy(
        minYear = yearsResult.minimum?.toString(), maxYear = yearsResult.maximum?.toString(),
        minRating = ratingsResult.minimum, maxRating = ratingsResult.maximum,
        selectedTagIds = selectedTagIds,
    )
    val previewCount = remember(draft, tagTypes, entryType, previewEntries) {
        draft?.let { previewEntries.count(it.entryPredicate(tagTypes, entryType)) }
    }
    val preview: @Composable () -> Unit = {
        FilterResultPreview(previewCount, previewEntries.size, hasTitleSearch)
    }

    val dismiss = {
        general.cancel()
        onDismiss()
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(8.dp).widthIn(max = 660.dp).heightIn(max = 640.dp).fillMaxSize()
                .semantics { paneTitle = "Filter Entries" },
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val fontScale = LocalDensity.current.fontScale
                // Narrow footers can wrap. Budget another action row before pinning the
                // title, preview and search outside the scrollable tab body.
                val minimumHeightWithFixedControls = if (maxWidth < 360.dp * fontScale) 360.dp else 320.dp
                val compact = maxHeight < minimumHeightWithFixedControls * fontScale
                val buttonPadding = if (compact) PaddingValues(horizontal = 12.dp) else ButtonDefaults.ContentPadding
                Column(Modifier.fillMaxSize()) {
                    if (!compact) Text(
                        "Filter Entries",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                    )
                    SecondaryTabRow(
                        selectedTabIndex = if (tagsTab) 1 else 0,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Tab(
                            selected = !tagsTab,
                            onClick = {
                                tagsTab = false
                                if (invalidBounds) general.returnToErrors()
                            },
                            text = { FilterTabLabel("General", invalidBounds) },
                        )
                        Tab(
                            selected = tagsTab,
                            onClick = {
                                general.cancel()
                                tagsTab = true
                            },
                            text = { FilterTabLabel("Tags", unavailableTags) },
                        )
                    }
                    if (tagsTab) {
                        TagFilters(
                            modifier = Modifier.weight(1f),
                            tags = tags,
                            query = tagQuery,
                            onQuery = { tagQuery = it },
                            scrollSearch = compact,
                            selectedOnly = selectedTagsOnly,
                            onSelectedOnly = { selectedTagsOnly = it },
                            selectedIds = selectedTagIds,
                            unavailableTags = unavailableTags,
                            onClearUnavailable = { filter = filter.copy(selectedTagIds = selectedTagIds) },
                            onClearSelection = { filter = filter.copy(selectedTagIds = emptyList()) },
                            onToggleTag = { id ->
                                val ids = filter.selectedTagIds
                                filter = filter.copy(selectedTagIds = if (id in ids) ids - id else ids + id)
                            },
                            mode = filter.tagMatchMode,
                            onMode = { filter = filter.copy(tagMatchMode = it) },
                            inlinePreview = if (compact) preview else null,
                        )
                    } else {
                        val ratingFocus = remember { BoundsFocus() }
                        val yearFocus = remember { BoundsFocus() }
                        Column(
                            Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { general.viewport = it }
                                .verticalScroll(generalScroll).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (invalidBounds) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (ratingsResult.error != null) TextButton(onClick = {
                                    general.correct(ratingFocus.invalidField(ratingsResult))
                                }) { Text("Fix rating") }
                                if (yearsResult.error != null) TextButton(onClick = {
                                    general.correct(yearFocus.invalidField(yearsResult))
                                }) { Text("Fix year") }
                            }
                            if (compact) preview()
                            MultiChoiceFilters("Status", Status.entries, filter.selectedStatus) { filter = filter.copy(selectedStatus = it) }
                            BoundsFields(
                                "Rating", ratings, ratingsResult, ratingFocus, KeyboardType.Decimal,
                                "Leave either bound blank for no limit. A bound excludes unrated titles.",
                            ) { ratings = it }
                            BoundsFields(
                                "Year", years, yearsResult, yearFocus, KeyboardType.Number,
                                "Leave either bound blank for no limit. Grouped years match if they overlap; a bound excludes unknown years.",
                            ) { years = it }
                            MultiChoiceFilters("Schedule", ReleaseSchedule.entries, filter.selectedSchedule) {
                                filter = filter.copy(selectedSchedule = it)
                            }
                            FilterSection("AniList link", "Linked titles have at least one valid AniList reference.") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AniListLinkFilter.entries.forEach { option ->
                                        FilterChip(
                                            selected = filter.linkFilter == option,
                                            onClick = { filter = filter.copy(linkFilter = option) },
                                            label = { Text(option.name) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    if (!compact) Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { preview() }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(contentPadding = buttonPadding, onClick = {
                            general.cancel()
                            filter = defaultFilterData
                            ratings = FilterBounds()
                            years = FilterBounds()
                            tagQuery = ""
                            selectedTagsOnly = false
                        }) { Text("Reset") }
                        OutlinedButton(onClick = dismiss, contentPadding = buttonPadding) { Text("Cancel") }
                        Button(
                            enabled = draft != null,
                            contentPadding = buttonPadding,
                            onClick = {
                                if (draft != null) {
                                    general.cancel()
                                    onConfirm(draft)
                                }
                            },
                        ) { Text("Apply filters") }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterResultPreview(matches: Int?, titles: Int, hasTitleSearch: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (matches == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    ) {
        Text(
            when {
                matches == null -> "Fix invalid filters to see matches"
                hasTitleSearch -> "$matches of $titles search results match"
                else -> "$matches of $titles titles match"
            },
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterTabLabel(label: String, needsAttention: Boolean) {
    BadgedBox(
        modifier = Modifier.semantics { if (needsAttention) stateDescription = "Needs attention" },
        badge = { if (needsAttention) Badge { Text("!", Modifier.clearAndSetSemantics { }) } },
    ) { Text(label) }
}

@Composable
private fun FilterSection(title: String, help: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (help != null) Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun <T> MultiChoiceFilters(label: String, options: List<T>, selected: List<T>, onChange: (List<T>) -> Unit) {
    FilterSection(label, "Choose any; none selected means no restriction.") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = option in selected,
                    onClick = { onChange(if (option in selected) selected - option else selected + option) },
                    label = { Text(option.toString()) },
                )
            }
        }
    }
}

private data class FilterBounds(val minimum: String = "", val maximum: String = "") {
    fun <T : Comparable<T>> validate(label: String, invalidMessage: String, parse: (String) -> T?): BoundsResult<T> {
        val min = minimum.trim().let(parse)
        val max = maximum.trim().let(parse)
        val minInvalid = min == null && minimum.isNotBlank()
        val maxInvalid = max == null && maximum.isNotBlank()
        val inverted = min != null && max != null && min > max
        val error = when {
            minInvalid || maxInvalid -> invalidMessage
            inverted -> "Minimum $label must not exceed maximum $label."
            else -> null
        }
        return BoundsResult(min, max, minInvalid || inverted, maxInvalid || inverted, error)
    }
}

private data class BoundsResult<T>(
    val minimum: T?, val maximum: T?, val minimumInvalid: Boolean, val maximumInvalid: Boolean, val error: String?,
)

private class BoundsFocus {
    val minimum = BoundFieldTarget()
    val maximum = BoundFieldTarget()

    fun invalidField(validation: BoundsResult<*>) = if (validation.minimumInvalid) minimum else maximum
}

private class GeneralFilterNavigation(private val scope: CoroutineScope, val scroll: ScrollState) {
    var viewport: LayoutCoordinates? = null
    private var job: Job? = null

    fun returnToErrors() = launchLatest { scroll.scrollTo(0) }
    fun correct(target: BoundFieldTarget) = launchLatest { target.focusAndReveal(this) }

    fun cancel() {
        job?.cancel()
        job = null
    }

    private fun launchLatest(action: suspend () -> Unit) {
        cancel()
        job = scope.launch { action() }
    }
}

private data class BoundPlacement(val top: Float, val contentTop: Float, val height: Int, val viewportHeight: Int) {
    val placedScroll get() = (contentTop - top).roundToInt()
    val visible get() = viewportHeight > 0 &&
        minOf(top + height, viewportHeight.toFloat()) - maxOf(top, 0f) >= minOf(height, viewportHeight)

    fun centeredScroll(maxScroll: Int): Int {
        val inset = (viewportHeight - height) / 2f
        return (contentTop - inset).roundToInt().coerceIn(0, maxScroll)
    }
}

private class BoundFieldTarget {
    private val focus = FocusRequester()
    private var coordinates: LayoutCoordinates? = null
    private val placements = Channel<Unit>(Channel.CONFLATED)

    fun attach(modifier: Modifier): Modifier =
        modifier.focusRequester(focus).onGloballyPositioned {
            coordinates = it
            placements.trySend(Unit)
        }

    private fun placementIn(viewport: LayoutCoordinates?): BoundPlacement? {
        val field = coordinates?.takeIf { it.isAttached } ?: return null
        if (viewport?.isAttached != true) return null
        val top = viewport.localPositionOf(field, Offset.Zero).y
        val contentTop = viewport.localPositionOf(field, Offset.Zero, includeMotionFrameOfReference = false).y
        return BoundPlacement(top, contentTop, field.size.height, viewport.size.height)
    }

    suspend fun focusAndReveal(general: GeneralFilterNavigation) {
        val scroll = general.scroll
        val before = placementIn(general.viewport) ?: return
        if (before.viewportHeight == 0) return
        var destination = before.centeredScroll(scroll.maxValue)
        while (true) {
            scroll.scrollTo(destination)
            // ScrollState can change before placement, and a resize can clamp its target.
            val placed = awaitPlacement(general, destination) ?: return
            currentCoroutineContext().ensureActive()
            if (placed.visible) {
                focus.requestFocus()
                return
            }
            // Layout may have changed since Fix was clicked. Recalculate from the placed
            // viewport, but never spin if the current layout cannot expose more of the field.
            if (placed.viewportHeight == 0) return
            destination = placed.centeredScroll(scroll.maxValue)
            if (destination == placed.placedScroll) return
        }
    }

    private suspend fun awaitPlacement(general: GeneralFilterNavigation, destination: Int): BoundPlacement? {
        val scroll = general.scroll
        while (true) {
            val target = destination.coerceAtMost(scroll.maxValue)
            if (scroll.value != target) return null // Another scroll displaced this correction.
            val placed = placementIn(general.viewport) ?: return null
            if (placed.placedScroll == target) return placed
            placements.receive()
        }
    }
}

@Composable
private fun BoundsFields(
    label: String,
    bounds: FilterBounds,
    validation: BoundsResult<*>,
    focus: BoundsFocus,
    keyboardType: KeyboardType,
    help: String,
    onChange: (FilterBounds) -> Unit,
) {
    FilterSection(if (label == "Year") "Release year" else label, help) {
        validation.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        BoxWithConstraints {
            val stackFields = maxWidth < 340.dp * LocalDensity.current.fontScale
            val fieldWidth = if (stackFields) maxWidth else (maxWidth - 8.dp) / 2
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = bounds.minimum,
                    onValueChange = { onChange(bounds.copy(minimum = it)) },
                    modifier = focus.minimum.attach(Modifier.width(fieldWidth)),
                    label = { Text("Minimum ${label.lowercase()}") },
                    singleLine = true,
                    isError = validation.minimumInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                )
                OutlinedTextField(
                    value = bounds.maximum,
                    onValueChange = { onChange(bounds.copy(maximum = it)) },
                    modifier = focus.maximum.attach(Modifier.width(fieldWidth)),
                    label = { Text("Maximum ${label.lowercase()}") },
                    singleLine = true,
                    isError = validation.maximumInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                )
            }
        }
    }
}

@Composable
private fun TagFilters(
    modifier: Modifier,
    tags: List<Tag>,
    query: String,
    onQuery: (String) -> Unit,
    scrollSearch: Boolean,
    selectedOnly: Boolean,
    onSelectedOnly: (Boolean) -> Unit,
    selectedIds: List<Int>,
    unavailableTags: Boolean,
    onClearUnavailable: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleTag: (Int) -> Unit,
    mode: TagMatchMode,
    onMode: (TagMatchMode) -> Unit,
    inlinePreview: (@Composable () -> Unit)?,
) {
    // The same list keys have different offsets when search moves into the list.
    val listState = key(scrollSearch) { rememberLazyListState() }
    val selection = remember(selectedIds) { selectedIds.toSet() }
    val groups = remember(tags, query, selectedOnly, selection) {
        tags.filter { if (selectedOnly) it.id in selection else it.name.contains(query.trim(), ignoreCase = true) }
            .groupBy { it.type }
    }
    val search: @Composable () -> Unit = {
        OutlinedTextField(
            value = query,
            onValueChange = {
                onQuery(it)
                listState.requestScrollToItem(0)
            },
            label = { Text("Search tags") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val selectionCount: @Composable () -> Unit = {
        Text(
            "${selectedIds.size} ${if (selectedIds.size == 1) "tag" else "tags"} selected",
            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp)) {
        if (!scrollSearch) {
            if (!selectedOnly) search()
            selectionCount()
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (scrollSearch) {
                if (!selectedOnly) item("search") { search() }
                item("selectionCount") { selectionCount() }
            }
            item("selectionActions") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedOnly,
                        onClick = {
                            onSelectedOnly(!selectedOnly)
                            listState.requestScrollToItem(0)
                        },
                        label = { Text("Show selected tags") },
                    )
                    if (selectedOnly && selectedIds.isNotEmpty()) TextButton(onClick = onClearSelection) {
                        Text("Clear selected tags")
                    }
                }
            }
            if (inlinePreview != null) item("preview") { inlinePreview() }
            if (unavailableTags) item("unavailable") {
                TextButton(onClick = onClearUnavailable) { Text("Clear unavailable tags") }
            }
            if (groups.isEmpty()) item("empty") {
                Text(
                    when {
                        selectedOnly -> "No tags selected."
                        tags.isEmpty() -> "No tags in this library yet."
                        else -> "No tags match your search."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            item("mode") {
                FilterSection(
                    "Tag matching",
                    "Match any or all within each category. Every category with a selection must match.",
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TagMatchMode.entries.forEach { option ->
                            FilterChip(
                                selected = mode == option,
                                onClick = { onMode(option) },
                                label = { Text("Match ${option.name.lowercase()}") },
                            )
                        }
                    }
                }
            }
            TagType.entries.forEach { type ->
                val group = groups[type] ?: return@forEach
                item(type.name) {
                    val title = when (type) {
                        TagType.GENRE -> "Genres"
                        TagType.STUDIO -> "Studios"
                        TagType.AUTHOR -> "Authors"
                    }
                    Text(
                        title, style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                }
                items(group, key = { it.id }) { tag ->
                    val checked = tag.id in selection
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(checked, role = Role.Checkbox, onValueChange = { onToggleTag(tag.id) })
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Box(Modifier.size(10.dp).background(parseHexColor(tag.color), CircleShape))
                        Text(tag.name)
                    }
                }
            }
        }
    }
}

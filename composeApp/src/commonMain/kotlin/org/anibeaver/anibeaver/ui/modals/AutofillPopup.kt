package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.AutofillController
import org.anibeaver.anibeaver.core.ParsedAutofillData
import org.anibeaver.anibeaver.core.datastructures.AutofillResultSelection
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.ui.components.anilist_searchbar.SearchOverlay
import org.anibeaver.anibeaver.ui.components.references.ReferenceRow
import org.anibeaver.anibeaver.ui.components.references.SeasonTrackingFields
import org.anibeaver.anibeaver.ui.components.showConfirmation
import org.anibeaver.anibeaver.ui.components.showAlert

private fun List<Reference>.linkedIds() = map { it.alId }.filter(AutofillController::idIsValid).distinct()
private fun List<Reference>.priorityInLinkedIds(): Int =
    firstOrNull { it.isPriority && AutofillController.idIsValid(it.alId) }?.let { linkedIds().indexOf(it.alId) } ?: 0

@Composable
fun AutofillPopup(
    show: Boolean,
    references: List<Reference>,
    onAddReference: (Reference) -> Unit,
    onDeleteReference: (Reference) -> Unit,
    onUpdateReference: (Reference, Reference) -> Unit,
    onResolveTitle: (Reference, String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (AutofillResultSelection?) -> Unit,
    onConfirmReorder: (List<Reference>) -> Unit,
    onPullFromAniList: (Int, (ParsedAutofillData) -> Unit, (String) -> Unit) -> Unit,
    forManga: Boolean,
    currentSchedule: ReleaseSchedule = ReleaseSchedule.Monday
) {

    val links = references.linkedIds() to references.priorityInLinkedIds()
    val canPull = links.first.isNotEmpty() && references.all {
        it.alId.isBlank() || AutofillController.idIsValid(it.alId)
    }
    val priorityMediaId = links.first.getOrNull(links.second)
    val priorityIndex = references.indexOfFirst { it.alId == priorityMediaId && it.isPriority }
        .takeIf { it >= 0 } ?: references.indexOfFirst { it.alId == priorityMediaId }
    var autofillData by remember { mutableStateOf<ParsedAutofillData?>(null) }
    var selectedNameIdx by remember { mutableStateOf(0) }
    var yearRadioIdx by remember { mutableStateOf(0) }

    var selectedStudios by remember { mutableStateOf(emptySet<String>()) }
    var selectedAuthor by remember { mutableStateOf(emptySet<String>()) }
    var selectedGenres by remember { mutableStateOf(emptySet<String>()) }
    var selectedTags by remember { mutableStateOf(emptySet<String>()) }
    var coverChecked by remember { mutableStateOf(true) }
    var bannerChecked by remember { mutableStateOf(true) }
    var airingChecked by remember { mutableStateOf(true) }
    var epsChecked by remember { mutableStateOf(true) }
    var nameChecked by remember { mutableStateOf(true) }
    var yearChecked by remember { mutableStateOf(true) }

    var showLinkSearch by remember { mutableStateOf(false) }
    var hasEverPulled by remember { mutableStateOf(false) }
    // A fresh marker also invalidates a request if links change away and back before it completes.
    val requestMarker = remember(links) { Any() }
    val latestMarker by rememberUpdatedState(requestMarker)
    val visible by rememberUpdatedState(show)
    var active by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { active = false } }
    var pullSerial by remember { mutableIntStateOf(0) }
    var isPulling by remember(requestMarker) { mutableStateOf(false) }
    var pullFailed by remember(requestMarker) { mutableStateOf(false) }
    var previewMarker by remember { mutableStateOf<Any?>(null) }
    val isOutdated = autofillData != null && previewMarker !== requestMarker

    if (!show) return

    if (showLinkSearch) {
        SearchOverlay(
            type = if (forManga) "MANGA" else "ANIME",
            onDismiss = { showLinkSearch = false },
            onSelect = { id, title ->
                showLinkSearch = false
                if (references.any { it.alId == id }) {
                    showAlert("This AniList title is already linked to the entry.")
                } else {
                    onAddReference(Reference(note = if (forManga) "Reference" else title, alId = id, name = title))
                }
            }
        )
    }

    val totalEpisodes = autofillData?.eps_total ?: 0

    fun onPull(data: ParsedAutofillData) {
        autofillData = data
        selectedNameIdx = 0
        selectedGenres = selectedGenres.intersect(data.genres.toSet())
        selectedTags = selectedTags.intersect(data.tags.toSet())

        if (!hasEverPulled) {
            hasEverPulled = true
            selectedStudios = data.studios.filter { it.isNotBlank() }.toSet()
            selectedAuthor = data.author.filter { it.isNotBlank() }.toSet()
        } else {
            selectedStudios = selectedStudios.intersect(data.studios.toSet())
            selectedAuthor = selectedAuthor.intersect(data.author.toSet())
        }
    }

    fun pullCurrentReferences() {
        val ticket = ++pullSerial
        isPulling = true
        pullFailed = false
        fun isCurrent() = active && ticket == pullSerial && requestMarker === latestMarker
        onPullFromAniList(links.second, { data ->
            if (isCurrent()) {
                isPulling = false
                previewMarker = requestMarker
                onPull(data)
            }
        }, {
            if (isCurrent()) {
                isPulling = false
                pullFailed = true
            }
        })
    }

    LaunchedEffect(show) {
        if (canPull && autofillData == null && !isPulling && !pullFailed) pullCurrentReferences()
    }

    val nameOptions =
        autofillData?.let { listOf(it.name_en, it.name_rm, it.name_jp).filter { name -> name.isNotBlank() }.distinct() }
            ?: emptyList()

    AutofillDialog(
        onDismissRequest = onDismiss,
        confirmButton = {

            if (autofillData != null) {
                Button(
                    onClick = {
                        val year = if (yearRadioIdx == 0) autofillData!!.startYear else autofillData!!.endYear
                        val name = nameOptions.getOrNull(selectedNameIdx)
                        val selection = AutofillResultSelection(
                            year = year.takeIf { yearChecked && it > 0 },
                            name = name.takeIf { nameChecked },
                            studios = selectedStudios.toList(),
                            author = selectedAuthor.toList(),
                            genres = (selectedGenres.toList() + selectedTags.toList()).distinct(),
                            cover = if (coverChecked) autofillData!!.cover_link else null,
                            banner = if (bannerChecked) autofillData!!.banner_link else null,
                            airingSchedule = if (airingChecked) autofillData!!.airingScheduleWeekday else currentSchedule,
                            episodes = totalEpisodes.takeIf { epsChecked && it > 0 }
                        )
                        showConfirmation(
                            message = "Apply the selected AniList fields? This can replace values in your draft.",
                            onAccept = {
                                if (active && visible && requestMarker === latestMarker) onConfirm(selection)
                            }
                        )
                    },
                    enabled = !isOutdated && !isPulling && !pullFailed
                ) {
                    Text("Apply selected fields")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Back to entry") }
        },
        title = { Text(if (forManga) "AniList references & autofill" else "Seasons & AniList") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Text(if (forManga) "Link an AniList title to look up metadata. Use the radio button to choose the preferred artwork source." else
                    "Track seasons separately from entry totals. Add a manual season or link an AniList title to look up metadata.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        onAddReference(Reference(note = if (forManga) "Reference" else "Season", alId = ""))
                    }) { Text(if (forManga) "Add reference" else "Add manual season") }
                    OutlinedButton(onClick = { showLinkSearch = true }) {
                        Text(if (forManga) "Link AniList title" else "Link AniList season")
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    when {
                        isPulling -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Loading AniList metadata…")
                        }
                        pullFailed -> Text(
                            "Couldn’t load AniList metadata. Check your connection and linked titles.",
                            color = MaterialTheme.colorScheme.error
                        )
                        isOutdated -> Text("Links changed. Look up metadata again before applying it.")
                        references.any { it.alId.isNotBlank() && !AutofillController.idIsValid(it.alId) } ->
                            Text("Replace or remove invalid AniList links before looking up metadata.", color = MaterialTheme.colorScheme.error)
                        !canPull -> Text("Link an AniList title to enable metadata autofill.")
                    }
                    OutlinedButton(onClick = ::pullCurrentReferences, enabled = canPull && !isPulling) {
                        Text(if (pullFailed) "Retry metadata lookup" else "Look up metadata")
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    references.forEachIndexed { idx, ref ->
                        key(ref.editorKey) {
                            ReferenceRow(
                                alId = ref.alId,
                                refNote = ref.note,
                                cachedName = ref.name,
                                onAlIdChange = { newAlIdStr ->
                                    val newList = references.toMutableList()
                                    val current = newList[idx]
                                    newList[idx] = current.copy(alId = newAlIdStr, name = if (current.alId == newAlIdStr) current.name else "")
                                    onConfirmReorder(newList)
                                },
                                onRefNoteChange = { newNote ->
                                    val newList = references.toMutableList()
                                    val current = newList[idx]
                                    newList[idx] = current.copy(note = newNote)
                                    onConfirmReorder(newList)
                                },
                                onNameChange = { newName -> onResolveTitle(ref, newName) },
                                onAlIdAndNameChange = { newAlId, newName ->
                                    val newList = references.toMutableList()
                                    val current = newList[idx]
                                    newList[idx] = current.copy(alId = newAlId, name = newName)
                                    onConfirmReorder(newList)
                                },
                                onDelete = {
                                    val newList = references.toMutableList()
                                    newList.removeAt(idx)
                                    onConfirmReorder(newList)
                                },
                                onMoveUp = if (idx > 0) {
                                    {
                                        val newList = references.toMutableList()
                                        val item = newList.removeAt(idx)
                                        newList.add(idx - 1, item)
                                        onConfirmReorder(newList)
                                    }
                                } else null,
                                onMoveDown = if (idx < references.lastIndex) {
                                    {
                                        val newList = references.toMutableList()
                                        val item = newList.removeAt(idx)
                                        newList.add(idx + 1, item)
                                        onConfirmReorder(newList)
                                    }
                                } else null,
                                isPriority = idx == priorityIndex,
                                onPrioritySelected = {
                                    val updatedList = references.mapIndexed { i, ref ->
                                        ref.copy(isPriority = i == idx)
                                    }
                                    onConfirmReorder(updatedList)
                                },
                                forManga = forManga
                            )
                            if (!forManga) {
                                SeasonTrackingFields(ref) { updated ->
                                    onConfirmReorder(references.toMutableList().also { it[idx] = updated })
                                }
                            }
                        }
                    }
                }
                if (autofillData != null) {
                    AutofillSelectorUI(
                        autofillData!!,
                        selectedNameIdx,
                        onSelectedNameIdxChange = { selectedNameIdx = it },
                        yearRadioIdx = yearRadioIdx,
                        onYearRadioIdxChange = { yearRadioIdx = it },
                        nameOptions = nameOptions,
                        selectedStudios = selectedStudios,
                        onSelectedStudiosChange = { selectedStudios = it },
                        selectedAuthor = selectedAuthor,
                        onSelectedAuthorChange = { selectedAuthor = it },
                        selectedGenres = selectedGenres,
                        onSelectedGenresChange = { selectedGenres = it },
                        selectedTags = selectedTags,
                        onSelectedTagsChange = { selectedTags = it },
                        coverChecked = coverChecked,
                        onCoverCheckedChange = { coverChecked = it },
                        bannerChecked = bannerChecked,
                        onBannerCheckedChange = { bannerChecked = it },
                        airingChecked = airingChecked,
                        onAiringCheckedChange = { airingChecked = it },
                        epsChecked = epsChecked,
                        onEpsCheckedChange = { epsChecked = it },
                        totalEpisodes = totalEpisodes,
                        nameChecked = nameChecked,
                        onNameCheckedChange = { nameChecked = it },
                        yearChecked = yearChecked,
                        onYearCheckedChange = { yearChecked = it },
                        forManga = forManga,
                        isOutdated = isOutdated
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutofillDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismissRequest, modifier = Modifier.width(600.dp)) {
        BoxWithConstraints {
            val short = maxHeight < 240.dp
            val horizontalPadding = if (short) 12.dp else 24.dp
            val verticalPadding = if (short) 8.dp else 24.dp
            val heading: @Composable () -> Unit = {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                }
            }
            Surface(
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
            ) {
                Column(Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding)) {
                    if (!short) {
                        heading()
                        Spacer(Modifier.height(16.dp))
                    }
                    // Keep the footer visible. On short windows, let the heading scroll too
                    // so a wrapped footer does not squeeze the body to a sliver.
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        if (short) {
                            heading()
                            Spacer(Modifier.height(4.dp))
                        }
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                        }
                    }
                    Spacer(Modifier.height(if (short) 4.dp else 24.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(if (short) 0.dp else 12.dp),
                    ) {
                        dismissButton()
                        confirmButton()
                    }
                }
            }
        }
    }
}

@Composable
private fun AutofillSelectorUI(
    autofill: ParsedAutofillData,
    selectedNameIdx: Int,
    onSelectedNameIdxChange: (Int) -> Unit,
    yearRadioIdx: Int,
    onYearRadioIdxChange: (Int) -> Unit,
    nameOptions: List<String>,
    selectedStudios: Set<String>,
    onSelectedStudiosChange: (Set<String>) -> Unit,
    selectedAuthor: Set<String>,
    onSelectedAuthorChange: (Set<String>) -> Unit,
    selectedGenres: Set<String>,
    onSelectedGenresChange: (Set<String>) -> Unit,
    selectedTags: Set<String>,
    onSelectedTagsChange: (Set<String>) -> Unit,
    coverChecked: Boolean,
    onCoverCheckedChange: (Boolean) -> Unit,
    bannerChecked: Boolean,
    onBannerCheckedChange: (Boolean) -> Unit,
    airingChecked: Boolean,
    onAiringCheckedChange: (Boolean) -> Unit,
    epsChecked: Boolean,
    onEpsCheckedChange: (Boolean) -> Unit,
    totalEpisodes: Int,
    nameChecked: Boolean,
    onNameCheckedChange: (Boolean) -> Unit,
    yearChecked: Boolean,
    onYearCheckedChange: (Boolean) -> Unit,
    forManga: Boolean,
    isOutdated: Boolean
) {

    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .alpha(if (isOutdated) 0.5f else 1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Preview AniList metadata",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-10).dp)) {
                Checkbox(checked = nameChecked, onCheckedChange = { checked -> onNameCheckedChange(checked) })
                Text("Use title:", style = MaterialTheme.typography.titleMedium)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                nameOptions.forEachIndexed { idx, value ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selectedNameIdx == idx,
                            onClick = { onSelectedNameIdxChange(idx) },
                            enabled = nameChecked
                        )
                        Text(value)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-10).dp)) {
                Checkbox(checked = yearChecked, onCheckedChange = { checked -> onYearCheckedChange(checked) })
                Text("Use year:", style = MaterialTheme.typography.titleMedium)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = yearRadioIdx == 0,
                        onClick = { onYearRadioIdxChange(0) },
                        enabled = yearChecked
                    )
                    Text("Start: ${autofill.startYear}")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = yearRadioIdx == 1,
                        onClick = { onYearRadioIdxChange(1) },
                        enabled = yearChecked
                    )
                    Text("Latest: ${autofill.endYear}")
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text("General:", style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = {
                        onAiringCheckedChange(false)
                        onCoverCheckedChange(false)
                        onBannerCheckedChange(false)
                        onEpsCheckedChange(false)
                    },
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Uncheck all")
                }
                Button(
                    onClick = {
                        onAiringCheckedChange(true)
                        onCoverCheckedChange(true)
                        onBannerCheckedChange(true)
                        onEpsCheckedChange(true)
                    },
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Check all")
                }
            }
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = coverChecked, onCheckedChange = { checked -> onCoverCheckedChange(checked) })
                    Text("Cover")
                    Spacer(modifier = Modifier.width(8.dp))
                    Checkbox(checked = bannerChecked, onCheckedChange = { checked -> onBannerCheckedChange(checked) })
                    Text("Banner")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = epsChecked && totalEpisodes > 0, onCheckedChange = onEpsCheckedChange, enabled = totalEpisodes > 0)
                    Text((if (forManga) "Ch. Total:" else "Eps. Total:") + " ${totalEpisodes.takeIf { it > 0 } ?: "Unknown"}")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = airingChecked, onCheckedChange = { checked -> onAiringCheckedChange(checked) })
                    Text("Releasing ${autofill.airingScheduleWeekday}")
                }
            }
            if (!forManga) {
                SectionWithCheckAll(
                    label = "Studios",
                    labelBold = true,
                    allItems = autofill.studios,
                    selectedItems = selectedStudios,
                    onSelectionChange = onSelectedStudiosChange
                )
            } else {
                SectionWithCheckAll(
                    label = "Authors",
                    labelBold = true,
                    allItems = autofill.author,
                    selectedItems = selectedAuthor,
                    onSelectionChange = onSelectedAuthorChange
                )
            }
            SectionWithCheckAll(
                label = "Genres",
                labelBold = true,
                allItems = autofill.genres,
                selectedItems = selectedGenres,
                onSelectionChange = onSelectedGenresChange
            )
            SectionWithCheckAll(
                label = "Community Tags",
                labelBold = true,
                allItems = autofill.tags,
                selectedItems = selectedTags,
                onSelectionChange = onSelectedTagsChange
            )
            Text(
                "Note: the community score is: ${formatOneDecimal(autofill.avg_score)}%. The " + if (forManga) "manga has a total of ${autofill.runtime} volumes." else "anime has a total runtime of ~${
                    formatMinutes(
                        autofill.runtime
                    )
                }h."
            )
        }
    }
}

fun formatMinutes(minutes: Int): String {
    val hours = minutes / 60
    var minutes = (minutes % 60).toString()
    if (minutes.length < 2) {
        minutes = "0$minutes"
    }

    return ("$hours:$minutes")
}

fun formatOneDecimal(value: Float): String {
    val rounded = (value * 10).toInt() / 10.0
    return if (rounded % 1.0 == 0.0) {
        "${rounded.toInt()}.0"
    } else {
        rounded.toString()
    }
}

@Composable
private fun SectionWithCheckAll(
    label: String,
    labelBold: Boolean = false,
    allItems: List<String>,
    selectedItems: Set<String>,
    onSelectionChange: (Set<String>) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = { onSelectionChange(emptySet()) },
                modifier = Modifier.height(32.dp)
            ) { Text("Uncheck all") }
            Button(
                onClick = { onSelectionChange(allItems.toSet()) },
                modifier = Modifier.height(32.dp)
            ) { Text("Check all") }
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        allItems.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = selectedItems.contains(item),
                    onCheckedChange = { checked ->
                        onSelectionChange(
                            if (checked) selectedItems + item else selectedItems - item
                        )
                    }
                )
                Text(item)
            }
        }
    }
}
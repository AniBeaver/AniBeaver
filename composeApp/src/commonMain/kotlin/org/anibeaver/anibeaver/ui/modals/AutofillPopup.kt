package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.AutofillController
import org.anibeaver.anibeaver.core.ParsedAutofillData
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.ui.components.showConfirmation

private fun ParsedAutofillData.titleOptions(preferredTitle: String?) =
    listOfNotNull(preferredTitle, name_en, name_rm, name_jp).filter(String::isNotBlank).distinct()

@Composable
internal fun AutofillPopup(
    show: Boolean,
    references: List<Reference>,
    onDismiss: () -> Unit,
    onConfirm: (AutofillResultSelection) -> Unit,
    onPullFromAniList: (List<String>, Int, (ParsedAutofillData) -> Unit, (String) -> Unit) -> Unit,
    forManga: Boolean,
    preselectFields: Boolean = false,
    preferredTitle: String? = null,
    entryProgress: Int = 0,
    canEdit: () -> Boolean = { true },
) {
    val ids = references.map { it.alId }.filter(AutofillController::idIsValid).distinct()
    val priority = references.firstOrNull { it.isPriority && it.alId in ids }?.alId
    val priorityIndex = ids.indexOf(priority).coerceAtLeast(0)
    val invalidLink = references.any { it.alId.isNotBlank() && !AutofillController.idIsValid(it.alId) }
    val canPull = ids.isNotEmpty() && !invalidLink
    var autofillData by remember { mutableStateOf<ParsedAutofillData?>(null) }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var yearRadioIdx by remember { mutableStateOf(0) }

    var selectedStudios by remember { mutableStateOf(emptySet<String>()) }
    var selectedAuthor by remember { mutableStateOf(emptySet<String>()) }
    var selectedGenres by remember { mutableStateOf(emptySet<String>()) }
    var selectedTags by remember { mutableStateOf(emptySet<String>()) }
    var coverChecked by remember { mutableStateOf(preselectFields) }
    var bannerChecked by remember { mutableStateOf(preselectFields) }
    var airingChecked by remember { mutableStateOf(false) }
    var epsChecked by remember { mutableStateOf(preselectFields) }
    var nameChecked by remember { mutableStateOf(preselectFields) }
    var yearChecked by remember { mutableStateOf(preselectFields) }

    // Include every linked row (not just deduplicated media IDs). Replacing a part or
    // adding a duplicate can invalidate a choice without changing the provider queries.
    val links = references.filter { it.alId.isNotBlank() }.map { it.partLink }
    val sourceMarker = remember(links, priorityIndex, forManga, preferredTitle) { Any() }
    val latestMarker by rememberUpdatedState(sourceMarker)
    val latestReferences by rememberUpdatedState(references)
    val visible by rememberUpdatedState(show)
    val latestCanEdit by rememberUpdatedState(canEdit)
    var active by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { active = false } }
    fun canChangePreview() = active && visible && sourceMarker === latestMarker && latestCanEdit()
    fun <T> select(change: (T) -> Unit): (T) -> Unit = { value ->
        if (canChangePreview()) change(value)
    }
    var pullSerial by remember { mutableIntStateOf(0) }
    var isPulling by remember(sourceMarker) { mutableStateOf(false) }
    var pullFailed by remember(sourceMarker) { mutableStateOf(false) }
    var selectedPartTotals by remember(sourceMarker) { mutableStateOf(emptySet<LinkedPartTotal>()) }
    var previewMarker by remember { mutableStateOf<Any?>(null) }
    val preview = autofillData.takeIf { previewMarker === sourceMarker }
    if (!show) return

    val totalEpisodes = preview?.eps_total ?: 0
    val canApplyEntryTotal = totalEpisodes > 0 && totalEpisodes >= entryProgress
    val uniqueLinks = references.uniquePartLinks()
    val partOptions = preview?.partOptions(references, uniqueLinks).orEmpty()

    fun close() {
        if (!canChangePreview()) return
        ++pullSerial
        if (isPulling || pullFailed) previewMarker = null
        isPulling = false
        pullFailed = false
        selectedPartTotals = emptySet()
        onDismiss()
    }

    fun pullCurrentReferences() {
        if (!canChangePreview()) return
        val ticket = ++pullSerial
        isPulling = true
        pullFailed = false
        fun isCurrent() = ticket == pullSerial && canChangePreview()
        onPullFromAniList(ids, priorityIndex, { data ->
            if (isCurrent()) {
                isPulling = false
                val firstLookup = autofillData == null
                autofillData = data
                previewMarker = sourceMarker
                // A changed (or no longer known) count needs fresh, explicit opt-in.
                selectedPartTotals = selectedPartTotals.intersect(data.partOptions(latestReferences).values.toSet())
                val titles = data.titleOptions(preferredTitle)
                if (selectedName != null && selectedName !in titles) nameChecked = false
                selectedName = selectedName?.takeIf { it in titles } ?: titles.firstOrNull()
                selectedGenres = selectedGenres.intersect(data.genres.toSet())
                selectedTags = selectedTags.intersect(data.tags.toSet())
                selectedStudios = if (firstLookup && preselectFields) data.studios.filter(String::isNotBlank).toSet()
                    else selectedStudios.intersect(data.studios.toSet())
                selectedAuthor = if (firstLookup && preselectFields) data.author.filter(String::isNotBlank).toSet()
                    else selectedAuthor.intersect(data.author.toSet())
            }
        }, {
            if (isCurrent()) {
                isPulling = false
                pullFailed = true
            }
        })
    }

    LaunchedEffect(sourceMarker) {
        if (canPull && preview == null) pullCurrentReferences()
    }

    val nameOptions = preview?.titleOptions(preferredTitle).orEmpty()
    val airingWeekday = preview?.airingScheduleWeekday?.takeUnless { forManga || it == ReleaseSchedule.Irregular }

    AutofillDialog(
        onDismissRequest = ::close,
        confirmButton = {

            if (preview != null) {
                val chosenYear = if (yearRadioIdx == 0) preview.startYear else preview.endYear
                val selection = AutofillResultSelection(
                    year = chosenYear.takeIf { yearChecked && it > 0 },
                    name = selectedName.takeIf { nameChecked && it in nameOptions },
                    studios = selectedStudios.toList(),
                    author = selectedAuthor.toList(),
                    genres = (selectedGenres + selectedTags).toList(),
                    cover = preview.cover_link.takeIf { coverChecked && it.isNotBlank() },
                    banner = preview.banner_link.takeIf { bannerChecked && it.isNotBlank() },
                    airingSchedule = airingWeekday.takeIf { airingChecked },
                    episodes = totalEpisodes.takeIf { epsChecked && canApplyEntryTotal },
                    partTotals = selectedPartTotals.intersect(partOptions.values.toSet()),
                )
                val selectedAny = selection.run {
                    name != null || year != null || studios.isNotEmpty() || author.isNotEmpty() || genres.isNotEmpty() ||
                        cover != null || banner != null || airingSchedule != null || episodes != null || partTotals.isNotEmpty()
                }
                Button(
                    onClick = {
                        if (!canChangePreview() || !selectedAny || isPulling || pullFailed) return@Button
                        val ticket = pullSerial
                        showConfirmation(
                            message = "Apply the selected AniList fields? This can replace values in your draft.",
                            onAccept = {
                                if (canChangePreview() && !isPulling && !pullFailed && ticket == pullSerial) {
                                    selectedPartTotals = emptySet()
                                    onConfirm(selection)
                                }
                            }
                        )
                    },
                    enabled = selectedAny && !isPulling && !pullFailed
                ) {
                    Text("Apply selected fields")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = ::close) { Text("Back to entry") }
        },
        title = { Text("AniList metadata") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.Start
            ) {
                if (canPull) {
                    val source = if (ids.distinctBy(String::toInt).size == 1) "one linked title" else "linked titles"
                    Text("From AniList · $source")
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
                        invalidLink -> Text("Replace or remove invalid links in the entry.", color = MaterialTheme.colorScheme.error)
                        !canPull -> Text("Link a title in the entry to preview AniList metadata.")
                    }
                    if (pullFailed) {
                        OutlinedButton(onClick = ::pullCurrentReferences) { Text("Retry AniList") }
                    } else if (preview != null) {
                        OutlinedButton(onClick = ::pullCurrentReferences, enabled = !isPulling) {
                            Text("Refresh AniList")
                        }
                    }
                }
                if (preview != null) {
                    LinkedCatalogRows(
                        references, preview, forManga, uniqueLinks, partOptions, selectedPartTotals,
                        enabled = !isPulling && !pullFailed,
                        onChecked = { option, checked ->
                            if (canChangePreview() && !isPulling && !pullFailed) {
                                selectedPartTotals = if (checked) selectedPartTotals + option else selectedPartTotals - option
                            }
                        },
                    )
                    AutofillSelectorUI(
                        preview,
                        nameOptions.indexOf(selectedName),
                        onSelectedNameIdxChange = select { selectedName = nameOptions[it] },
                        yearRadioIdx = yearRadioIdx,
                        onYearRadioIdxChange = select { yearRadioIdx = it },
                        nameOptions = nameOptions,
                        selectedStudios = selectedStudios,
                        onSelectedStudiosChange = select { selectedStudios = it },
                        selectedAuthor = selectedAuthor,
                        onSelectedAuthorChange = select { selectedAuthor = it },
                        selectedGenres = selectedGenres,
                        onSelectedGenresChange = select { selectedGenres = it },
                        selectedTags = selectedTags,
                        onSelectedTagsChange = select { selectedTags = it },
                        coverChecked = coverChecked,
                        onCoverCheckedChange = select { coverChecked = it },
                        bannerChecked = bannerChecked,
                        onBannerCheckedChange = select { bannerChecked = it },
                        airingWeekday = airingWeekday,
                        airingChecked = airingChecked,
                        onAiringCheckedChange = select { airingChecked = it },
                        epsChecked = epsChecked,
                        onEpsCheckedChange = select { epsChecked = it },
                        totalEpisodes = totalEpisodes,
                        entryProgress = entryProgress,
                        nameChecked = nameChecked,
                        onNameCheckedChange = select { nameChecked = it },
                        yearChecked = yearChecked,
                        onYearCheckedChange = select { yearChecked = it },
                        forManga = forManga
                    )
                }
            }
        }
    )
}

private fun ParsedAutofillData.partOptions(
    references: List<Reference>,
    uniqueLinks: Set<PartLink> = references.uniquePartLinks(),
): Map<PartLink, LinkedPartTotal> = references.mapNotNull { ref ->
    val link = ref.partLink
    val count = linkedMedia[link.mediaId]?.total ?: return@mapNotNull null
    if (link !in uniqueLinks || count <= 0 || count < (ref.progress ?: 0)) return@mapNotNull null
    link to LinkedPartTotal(link, ref.total, ref.progress, count)
}.toMap()

@Composable
private fun LinkedCatalogRows(
    references: List<Reference>,
    preview: ParsedAutofillData,
    forManga: Boolean,
    uniqueLinks: Set<PartLink>,
    options: Map<PartLink, LinkedPartTotal>,
    selected: Set<LinkedPartTotal>,
    enabled: Boolean,
    onChecked: (LinkedPartTotal, Boolean) -> Unit,
) {
    if (preview.linkedMedia.isEmpty()) return
    val unit = if (forManga) "chapter" else "episode"
    Text(if (forManga) "Linked parts" else "Linked seasons", style = MaterialTheme.typography.titleMedium)
    references.forEachIndexed { index, ref ->
        val link = ref.partLink
        val media = preview.linkedMedia[link.mediaId] ?: return@forEachIndexed
        val part = "${if (forManga) "Part" else "Season"} ${index + 1}"
        val name = ref.note.trim().ifEmpty { ref.name.trim() }
        val option = options[link]
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (name.isEmpty()) part else "$part · $name", style = MaterialTheme.typography.titleSmall)
            Text(listOfNotNull("AniList #${link.exactLink}", media.title).joinToString(" · "))
            val details = listOfNotNull(
                media.format?.let(::catalogFormat),
                media.runtimeMinutes?.let { "Approx. runtime: ${it / 60}h ${it % 60}m" },
                media.volumes?.let { "Volumes: $it" },
                media.communityScore?.let { "AniList community score: $it%" },
            )
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            val count = media.total
            if (count == null) {
                Text("${unit.replaceFirstChar(Char::uppercaseChar)} total unknown on AniList.")
            } else {
                val countLabel = "$count $unit" + if (count == 1) "" else "s"
                when {
                    link !in uniqueLinks -> Text("Total not offered: this link or part is duplicated.")
                    option == null -> Text("$countLabel is below your progress (${ref.progress}).")
                    else -> {
                        MetadataOption("$part: $countLabel", option in selected, enabled) { onChecked(option, it) }
                        Text(ref.total?.let { "Current total: $it" } ?: "Current total not set.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun catalogFormat(format: String): String = when (format) {
    "TV", "OVA", "ONA" -> format
    "TV_SHORT" -> "TV short"
    "ONE_SHOT" -> "One-shot"
    else -> format.replace('_', ' ').lowercase().replaceFirstChar(Char::uppercaseChar)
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
    airingWeekday: ReleaseSchedule?,
    airingChecked: Boolean,
    onAiringCheckedChange: (Boolean) -> Unit,
    epsChecked: Boolean,
    onEpsCheckedChange: (Boolean) -> Unit,
    totalEpisodes: Int,
    entryProgress: Int,
    nameChecked: Boolean,
    onNameCheckedChange: (Boolean) -> Unit,
    yearChecked: Boolean,
    onYearCheckedChange: (Boolean) -> Unit,
    forManga: Boolean,
) {

    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Choose fields to apply",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            MetadataOption("Use title:", nameChecked, nameOptions.isNotEmpty(), onNameCheckedChange)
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
            MetadataOption("Use year:", yearChecked, autofill.startYear > 0 || autofill.endYear > 0, onYearCheckedChange)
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
                        onAiringCheckedChange(airingWeekday != null)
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

                MetadataOption("Cover", coverChecked, autofill.cover_link.isNotBlank(), onCoverCheckedChange)
                MetadataOption("Banner", bannerChecked, autofill.banner_link.isNotBlank(), onBannerCheckedChange)
                if (totalEpisodes > 0 && totalEpisodes >= entryProgress) {
                    MetadataOption(
                        "Linked ${if (forManga) "chapters" else "episodes"}: $totalEpisodes",
                        epsChecked, true, onEpsCheckedChange,
                    )
                }
                if (!forManga) MetadataOption(
                    "Airing: ${airingWeekday ?: "Unknown"}", airingChecked, airingWeekday != null, onAiringCheckedChange,
                )
            }
            val unit = if (forManga) "chapter" else "episode"
            Text(when {
                totalEpisodes <= 0 -> "Linked $unit total is unknown."
                totalEpisodes < entryProgress -> "Linked $unit total ($totalEpisodes) is below your entry progress ($entryProgress)."
                else -> "The linked $unit total replaces the entry total if selected. It does not include manual rows."
            }, style = MaterialTheme.typography.bodySmall)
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

            val catalogNotes = listOfNotNull(
                autofill.avg_score.takeIf { it > 0f }?.let { "Community score across linked titles: ${(it * 10).toInt() / 10.0}%." },
                autofill.runtime.takeIf { it > 0 }?.let {
                    if (forManga) "Linked titles: $it volumes in total."
                    else "Total linked runtime: about ${it / 60}h ${it % 60}m."
                },
            )
            if (catalogNotes.isNotEmpty()) Text("Note: ${catalogNotes.joinToString(" ")}")
        }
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
            MetadataOption(item, item in selectedItems, true) { checked ->
                onSelectionChange(if (checked) selectedItems + item else selectedItems - item)
            }
        }
    }
}

@Composable
private fun MetadataOption(label: String, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.heightIn(min = 48.dp)
            .toggleable(value = checked && enabled, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked && enabled, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.padding(start = 8.dp))
    }
}
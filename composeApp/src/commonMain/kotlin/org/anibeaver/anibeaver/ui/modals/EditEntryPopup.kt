package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.*
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.ui.ImageInput
import org.anibeaver.anibeaver.ui.components.basic.FloatPicker
import org.anibeaver.anibeaver.ui.components.basic.IntPicker
import org.anibeaver.anibeaver.ui.components.basic.SimpleDropdown
import org.anibeaver.anibeaver.ui.components.basic.YearPicker
import org.anibeaver.anibeaver.ui.components.references.EntryReferences
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.components.tag_chips.TagChipInput

private fun EntryData?.personalTagIds() = (this?.genreIds.orEmpty() + this?.tagIds.orEmpty()).distinct()

@Composable
fun EditEntryPopup(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (EntryData) -> Unit,
    forceShowAutofillPopup: Boolean,
    alIdToBePassed: String, //only if forceShowAutofillPopup
    initialValues: EntryData? = null,
    forManga: Boolean,
    saving: Boolean = false,
    saveConflict: Boolean = false,
    saveFailed: Boolean = false,
    chooseArtwork: suspend () -> Art? = ImageController::chooseAndResaveNewArt,
    aniListSearchTitle: String? = null,
    ratingSettings: Settings = SettingsController.settings,
) {

    val quickAddTitle = aniListSearchTitle?.takeIf { forceShowAutofillPopup && it.isNotBlank() }
    var animeName: String? by remember(show) { mutableStateOf(initialValues?.title ?: quickAddTitle.orEmpty()) }
    var releaseYear by remember(show) { mutableStateOf(initialValues?.releaseYear ?: "2010") }
    var studioIds by remember(show) { mutableStateOf(initialValues?.studioIds ?: emptyList()) }
    var authorIds by remember(show) { mutableStateOf(initialValues?.authorIds ?: emptyList()) }
    // Legacy personal tags share the genre membership in the current database.
    var genreIds by remember(show) { mutableStateOf(initialValues.personalTagIds()) }
    var description by remember(show) { mutableStateOf(initialValues?.description ?: "") }
    // Keep the tier editor's -1 "No rating" value intact when applying unrelated metadata.
    var rating by remember(show) { mutableStateOf<Float?>(initialValues?.rating?.takeIf { it != 0f }) }
    var status by remember(show) { mutableStateOf(initialValues?.status ?: Status.Planning) }
    var statusHasBeenChanged by remember(show) { mutableStateOf(initialValues?.status != null && initialValues.status != Status.Planning) }
    var releasingEvery by remember(show) { mutableStateOf(initialValues?.releasingEvery ?: ReleaseSchedule.Monday) }
    var references by remember(show) { mutableStateOf(initialValues?.references ?: emptyList()) }
    var personalTagInput by remember(show) { mutableStateOf("") }
    var creditTagInput by remember(show) { mutableStateOf("") }
    val creditTagType = if (forManga) TagType.AUTHOR else TagType.STUDIO
    var showNewTagPopup by remember(show) { mutableStateOf(false) }
    var newTagInitialType by remember(show) { mutableStateOf(TagType.GENRE) }
    var newTagInitialName by remember(show) { mutableStateOf("") }
    var showAutofillPopup by remember(show) { mutableStateOf(false) }
    var episodesTotal by remember(show) { mutableStateOf(initialValues?.episodesTotal ?: 1) }
    var episodesProgress by remember(show) { mutableStateOf(initialValues?.episodesProgress ?: 0) }
    var rewatches by remember(show) { mutableStateOf(initialValues?.rewatches ?: 1) }
    var bannerArt: Art by remember(show) { mutableStateOf(initialValues?.bannerArt ?: Art("empty", "")) }
    var coverArt: Art by remember(show) { mutableStateOf(initialValues?.coverArt ?: Art("empty", "")) }

    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect

        animeName = initialValues?.title ?: quickAddTitle.orEmpty()
        releaseYear = initialValues?.releaseYear ?: "2010"
        studioIds = initialValues?.studioIds ?: emptyList()
        authorIds = initialValues?.authorIds ?: emptyList()
        genreIds = initialValues.personalTagIds()
        description = initialValues?.description ?: ""
        rating = initialValues?.rating?.takeIf { it != 0f }
        status = initialValues?.status ?: Status.Planning
        statusHasBeenChanged = initialValues?.status != null && initialValues.status != Status.Planning
        releasingEvery = initialValues?.releasingEvery ?: ReleaseSchedule.Monday
        references = initialValues?.references ?: emptyList()
        episodesTotal = initialValues?.episodesTotal ?: 0
        episodesProgress = initialValues?.episodesProgress ?: 0
        rewatches = initialValues?.rewatches ?: 1
        bannerArt = initialValues?.bannerArt ?: Art("empty", "")
        coverArt = initialValues?.coverArt ?: Art("empty", "")

    }

    LaunchedEffect(show, forceShowAutofillPopup, alIdToBePassed, quickAddTitle) {
        if (show && forceShowAutofillPopup && alIdToBePassed.isNotBlank()) {
            showAutofillPopup = true
            if (references.isEmpty()) {
                references = listOf(Reference(
                    note = if (forManga) "Reference" else quickAddTitle ?: "Season",
                    alId = alIdToBePassed,
                    name = quickAddTitle.orEmpty(),
                ))
            }
        }
    }

    val titleRequester = remember { FocusRequester() }
    val personalTagsRequester = remember { FocusRequester() }
    val statusRequester = remember { FocusRequester() }
    val releasingEveryRequester = remember { FocusRequester() }

    fun openNewTag(type: TagType, name: String) {
        newTagInitialType = type
        newTagInitialName = name
        showNewTagPopup = true
    }

    fun applyTagToThisEntry(tagId: Int, tagType: TagType) {
        when (tagType) {
            TagType.GENRE -> if (tagId !in genreIds) {
                genreIds = genreIds + tagId
            }

            TagType.STUDIO -> if (tagId !in studioIds) studioIds = studioIds + tagId
            TagType.AUTHOR -> if (tagId !in authorIds) authorIds = authorIds + tagId
        }
    }

    suspend fun applyAutofillSelection(selection: AutofillResultSelection) {
        fun massCreateAndApplyTags(tagList: List<String>, newTagType: TagType) {
            for (newTagName in tagList) {
                val newTagId = TagsController.safeCreateByName(newTagName, "#ffffff", newTagType)
                applyTagToThisEntry(newTagId, newTagType)
            }
        }

        if (selection.name != null) animeName = selection.name
        if (selection.year != null) releaseYear = selection.year.toString()
        selection.airingSchedule?.let { releasingEvery = it }
        if (selection.episodes != null && selection.episodes >= episodesProgress) {
            episodesTotal = selection.episodes
        }
        references = references.applyLinkedPartTotals(selection.partTotals)

        try {
            if (selection.cover != null && selection.cover.isNotBlank()) {
                coverArt = ImageController.downloadNewArt(selection.cover)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            showAlert("Failed to download cover image: ${e.message ?: "Unknown error"}")
        }

        try {
            if (selection.banner != null && selection.banner.isNotBlank()) {
                bannerArt = ImageController.downloadNewArt(selection.banner)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            showAlert("Failed to download banner image: ${e.message ?: "Unknown error"}")
        }

        massCreateAndApplyTags(selection.genres, TagType.GENRE)
        massCreateAndApplyTags(selection.studios, TagType.STUDIO)
        massCreateAndApplyTags(selection.author, TagType.AUTHOR)

    }


    if (show) {
        val coroutineScope = rememberCoroutineScope()
        var artworkPending by remember { mutableStateOf(false) }

        // Mark pending before launching so another click (including Save) cannot race the coroutine.
        fun applyArtwork(block: suspend () -> Unit) {
            if (artworkPending || saving) return
            artworkPending = true
            coroutineScope.launch {
                try {
                    block()
                } finally {
                    artworkPending = false
                }
            }
        }

        fun chooseLocalArtwork(apply: (Art) -> Unit) = applyArtwork {
            try {
                val artwork = chooseArtwork()
                currentCoroutineContext().ensureActive()
                artwork?.let(apply)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showAlert("Could not attach artwork: ${failure.message ?: "Unknown error"}")
            }
        }

        AutofillPopup(
            show = showAutofillPopup,
            references = references,
            onDismiss = { showAutofillPopup = false },
            onConfirm = { selection ->
                showAutofillPopup = false
                applyArtwork {
                    try {
                        applyAutofillSelection(selection)
                    } catch (_: TagIdExhaustedException) {
                        showAlert("Could not add more tags: tag ID space is exhausted.")
                    }
                }
            },
            onPullFromAniList = { referenceIds, priorityIndex, onPulled, onError ->
                AutofillController.pullParsedAutofill(
                    referenceIds,
                    { result -> onPulled(result) },
                    coroutineScope,
                    priorityIndex,
                    onError = onError,
                    forManga = forManga,
                )
            },
            forManga = forManga,
            preselectFields = initialValues == null && forceShowAutofillPopup,
            entryProgress = episodesProgress,
            preferredTitle = quickAddTitle.takeIf { references.any { ref -> ref.alId == alIdToBePassed } },
        )
        EntryEditorDialog(confirmButton = {
            Button(
                onClick = {
                    if (artworkPending || saving || saveConflict || animeName.isNullOrBlank()) return@Button
                    onConfirm(
                        EntryData(
                            title = animeName,
                            releaseYear = releaseYear,
                            studioIds = studioIds,
                            authorIds = authorIds,
                            genreIds = genreIds,
                            description = description,
                            rating = rating ?: 0f,
                            status = status,
                            releasingEvery = releasingEvery,
                            tagIds = emptyList(), // Legacy IDs are already included in genreIds.
                            references = references,
                            coverArt = coverArt,
                            bannerArt = bannerArt,
                            episodesTotal = episodesTotal,
                            episodesProgress = episodesProgress,
                            rewatches = rewatches,
                            type = if (forManga) EntryType.Manga else EntryType.Anime
                        )
                    )
                },
                enabled = !animeName.isNullOrBlank() && !saving && !saveConflict && !artworkPending
            ) {
                Text(if (saving) "Saving…" else if (initialValues == null) "Create entry" else "Save changes")
            }
        }, dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }, title = {
            val media = if (forManga) "manga" else "anime"
            Text(when {
                initialValues != null -> "Edit $media entry"
                forceShowAutofillPopup -> "Add $media from AniList"
                else -> "Add $media manually"
            })
        }, text = {
            val progressPickerWidth = 144.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (artworkPending) Text("Waiting for artwork…")
            if (saveConflict || saveFailed) {
                Text(
                    if (saveConflict) "This entry changed while you were editing. Your draft is still open."
                    else "Could not save the entry. Your draft is still open.",
                    color = MaterialTheme.colorScheme.error,
                )
                if (saveConflict) Text("Copy any edits you want to keep, then reopen the entry to edit its latest version.")
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    animeName?.let { name ->
                        OutlinedTextField(
                            value = name,
                            onValueChange = { animeName = it },
                            label = { Text(if (forManga) "Manga name" else "Anime Name") },
                            modifier = Modifier.fillMaxWidth().focusRequester(titleRequester)
                                .focusProperties { next = personalTagsRequester },
                            singleLine = true,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EntryEditorHeading("Tags")
                        TagChipInput(
                            tags = genreIds,
                            onTagsChange = { genreIds = it },
                            tagType = TagType.GENRE,
                            input = personalTagInput,
                            onInputChange = { personalTagInput = it },
                            label = "Personal tags",
                            modifier = Modifier.fillMaxWidth(),
                            fieldModifier = Modifier.focusRequester(personalTagsRequester)
                                .focusProperties { previous = titleRequester },
                            onCreateTagClick = { openNewTag(TagType.GENRE, it) },
                            createLabel = "Create tag",
                        )
                        TagChipInput(
                            tags = if (forManga) authorIds else studioIds,
                            onTagsChange = {
                                if (forManga) authorIds = it else studioIds = it
                            },
                            tagType = creditTagType,
                            input = creditTagInput,
                            onInputChange = { creditTagInput = it },
                            label = if (forManga) "Author" else "Studio",
                            modifier = Modifier.fillMaxWidth(),
                            onCreateTagClick = { openNewTag(creditTagType, it) },
                        )
                    }
                    EntryEditorHeading("Tracking")
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.widthIn(min = 144.dp).weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val useTiers = ratingSettings.useTiers
                                val ratingAliases = ratingSettings.ratingAliases

                                if (useTiers) {
                                    val tierKeys = listOf(10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0, -1)
                                    val tierOptions = tierKeys.map { tier ->
                                        val customAlias = ratingAliases[tier]?.takeIf { it.isNotBlank() }
                                        if (customAlias != null) {
                                            customAlias
                                        } else {
                                            val defaultLabel = DEFAULT_TIER_LABELS[tier] ?: tier.toString()
                                            if (defaultLabel == "No rating") defaultLabel else "T$defaultLabel"
                                        }
                                    }
                                    val currentTier = rating?.takeIf { it > 0f }?.toInt()?.coerceAtMost(10) ?: -1
                                    val currentTierIndex = tierKeys.indexOf(currentTier)

                                    SimpleDropdown(
                                        options = tierOptions,
                                        selectedOption = tierOptions.getOrNull(currentTierIndex)
                                            ?: tierOptions.firstOrNull() ?: "",
                                        onOptionSelected = { selected ->
                                            val tierIndex = tierOptions.indexOf(selected)
                                            if (tierIndex >= 0) {
                                                val tier = tierKeys[tierIndex]
                                                rating = if (tier == 0) 0.1f else tier.toFloat()
                                            }
                                        },
                                        label = if (status == Status.Planning) "Priority" else "Rating",
                                        modifier = Modifier.weight(1f),
                                        highlightIfEmpty = currentTier == -1
                                    )
                                } else {
                                    FloatPicker(
                                        value = rating?.takeIf { it >= 0f },
                                        onValueChange = { rating = it },
                                        label = if (status == Status.Planning) "Priority" else "Rating",
                                        modifier = Modifier.weight(1f),
                                        highlightIfEmpty = true
                                    )
                                }
                            }
                        }
                    }
                    //TODO: add smart interactions: e.g setting to Completed should set episode progress to episode count - or maybe not, because of potential rewatches). So maybe not after all.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IntPicker(
                            value = episodesProgress,
                            onValueChange = { newProgress ->
                                episodesProgress = newProgress
                                if (episodesTotal > 0 && newProgress >= episodesTotal && status != Status.Completed) {
                                    status = Status.Completed
                                    statusHasBeenChanged = true
                                }
                            },
                            onIncrement = {
                                val newProgress = episodesProgress + 1
                                episodesProgress = newProgress
                                if (episodesTotal > 0 && newProgress >= episodesTotal && status != Status.Completed) {
                                    status = Status.Completed
                                    statusHasBeenChanged = true
                                }
                            },
                            onDecrement = { episodesProgress = (episodesProgress - 1).coerceAtLeast(0) },
                            label = if (forManga) "Ch. Progress" else "Ep. Progress",
                            modifier = Modifier.widthIn(min = progressPickerWidth).weight(1f)
                        )
                        IntPicker(
                            value = episodesTotal,
                            onValueChange = { episodesTotal = it },
                            onIncrement = { episodesTotal += 1 },
                            onDecrement = { episodesTotal = (episodesTotal - 1).coerceAtLeast(0) },
                            label = if (forManga) "Chs. Total" else "Eps Total",
                            modifier = Modifier.widthIn(min = progressPickerWidth).weight(1f)
                        )
                        IntPicker(
                            value = rewatches,
                            onValueChange = { rewatches = it },
                            onIncrement = { rewatches += 1 },
                            onDecrement = { rewatches = (rewatches - 1).coerceAtLeast(0) },
                            label = if (forManga) "Rereads" else "Rewatches",
                            modifier = Modifier.widthIn(min = progressPickerWidth).weight(1f)
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SimpleDropdown(
                            options = Status.entries.toList(),
                            selectedOption = status,
                            onOptionSelected = { newStatus ->
                                status = newStatus
                                statusHasBeenChanged = true
                                if (newStatus == Status.Completed && episodesTotal > 0 && episodesProgress < episodesTotal) {
                                    episodesProgress = episodesTotal
                                }
                            },
                            label = "Status",
                            modifier = Modifier.widthIn(min = 152.dp).weight(1f).focusRequester(statusRequester)
                                .focusProperties { next = releasingEveryRequester },
                            highlightIfEmpty = !statusHasBeenChanged
                        )
                        SimpleDropdown(
                            options = ReleaseSchedule.entries.toList(),
                            selectedOption = releasingEvery,
                            onOptionSelected = { releasingEvery = it },
                            label = if (forManga) "Releasing every" else "Airing every",
                            modifier = Modifier.widthIn(min = 160.dp).weight(1f).focusRequester(releasingEveryRequester)
                        )
                        YearPicker(
                            value = releaseYear, onValueChange = { releaseYear = it }, onIncrement = {
                                val year = releaseYear.toIntOrNull() ?: 0
                                if (year < 9999) releaseYear = (year + 1).toString()
                            }, onDecrement = {
                                val year = releaseYear.toIntOrNull() ?: 0
                                if (year > 0) releaseYear = (year - 1).toString()
                            }, modifier = Modifier.widthIn(min = 112.dp).weight(1f), label = "Year"
                        )
                    }
                    EntryReferences(
                        references, forManga,
                        metadataEnabled = !artworkPending && !saving,
                        onChooseMetadata = { showAutofillPopup = true },
                    ) { update -> references = update(references) }

                    NewTagPopup(
                        show = showNewTagPopup,
                        onDismiss = { showNewTagPopup = false },
                        onConfirm = { name, color, type ->
                            try {
                                val newId = TagsController.addTag(name, color, type)
                                applyTagToThisEntry(newId, type)
                                if (newTagInitialType == TagType.GENRE) personalTagInput = "" else creditTagInput = ""
                                showNewTagPopup = false
                            } catch (_: TagIdExhaustedException) {
                                showAlert("Could not add more tags: tag ID space is exhausted.")
                            }
                        },
                        initialTagName = newTagInitialName,
                        initialType = newTagInitialType,
                        excludedTypes = if (forManga) listOf(TagType.STUDIO) else listOf(TagType.AUTHOR)
                    )

                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description") },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        maxLines = 5
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EntryEditorHeading("Artwork")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Cover", style = MaterialTheme.typography.bodySmall)
                                ImageInput(
                                    modifier = Modifier.size(96.dp)
                                        .semantics { contentDescription = "Choose cover artwork" },
                                    imagePath = coverArt.localPath,
                                    onImagePathChange = { newPath ->
                                        coverArt = coverArt.copy(localPath = newPath)
                                    },
                                    onClick = { chooseLocalArtwork { coverArt = it } },
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Banner", style = MaterialTheme.typography.bodySmall)
                                ImageInput(
                                    modifier = Modifier.size(width = 144.dp, height = 48.dp)
                                        .semantics { contentDescription = "Choose banner artwork" },
                                    imagePath = bannerArt.localPath,
                                    onImagePathChange = { newPath ->
                                        bannerArt = bannerArt.copy(localPath = newPath)
                                    },
                                    onClick = { chooseLocalArtwork { bannerArt = it } },
                                )
                            }
                        }
                    }
                }
            }
        })
    }
}

@Composable
private fun EntryEditorHeading(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryEditorDialog(
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable ColumnScope.() -> Unit,
) {
    BasicAlertDialog(onDismissRequest = {}) {
        BoxWithConstraints {
            val horizontalPadding = if (maxWidth < 360.dp) 12.dp else 24.dp
            val short = maxHeight < 320.dp
            val verticalPadding = if (short) 8.dp else 24.dp
            val sectionGap = if (short) 4.dp else 16.dp
            Surface(
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
            ) {
                Column(Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding)) {
                    CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                    }
                    Spacer(Modifier.height(sectionGap))
                    // The footer is measured first; only the form uses the remaining height.
                    CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                    }
                    Spacer(Modifier.height(sectionGap))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        dismissButton()
                        confirmButton()
                    }
                }
            }
        }
    }
}
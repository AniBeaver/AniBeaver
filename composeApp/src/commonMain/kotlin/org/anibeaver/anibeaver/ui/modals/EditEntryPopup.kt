package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.*
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.ui.CountTracking
import org.anibeaver.anibeaver.ui.CountTrackingEdit
import org.anibeaver.anibeaver.ui.ImageInput
import org.anibeaver.anibeaver.ui.completedTrackingProgress
import org.anibeaver.anibeaver.ui.components.basic.FloatPicker
import org.anibeaver.anibeaver.ui.components.basic.IntPicker
import org.anibeaver.anibeaver.ui.components.basic.SimpleDropdown
import org.anibeaver.anibeaver.ui.components.basic.YearPicker
import org.anibeaver.anibeaver.ui.components.references.EntryReferences
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.components.tag_chips.TagChipInput
import org.anibeaver.anibeaver.ui.seasonDerivedStatus
import org.anibeaver.anibeaver.ui.seasonTrackingChanged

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
    canInteract: () -> Boolean = { !saving },
) {
    // Child callbacks may dispatch against the previous frame. The session predicate reads
    // the live saving/ownership state, unlike the enabled flags used for presentation.
    val latestCanInteract by rememberUpdatedState(canInteract)
    fun canEdit() = latestCanInteract()
    val quickAddTitle = aniListSearchTitle?.takeIf { forceShowAutofillPopup && it.isNotBlank() }
    val entryType = if (forManga) EntryType.Manga else EntryType.Anime
    val startInMetadata = forceShowAutofillPopup && alIdToBePassed.isNotBlank()
    val initialReferences = remember(show) {
        val existing = initialValues?.references.orEmpty()
        if (startInMetadata && existing.isEmpty()) listOf(Reference(
            note = if (forManga) "Reference" else quickAddTitle ?: "Season",
            alId = alIdToBePassed,
            name = quickAddTitle.orEmpty(),
        )) else existing
    }
    val initialDraft = remember(show) {
        val base = initialValues ?: EntryData(releaseYear = "", status = Status.Planning, type = entryType)
        base.copy(
            title = initialValues?.title ?: quickAddTitle.orEmpty(),
            genreIds = initialValues.personalTagIds(),
            tagIds = emptyList(), // Legacy personal tags are included in genreIds.
            references = initialReferences,
            type = entryType,
            trackingRevision = null,
        )
    }
    var animeName: String? by remember(show) { mutableStateOf(initialValues?.title ?: quickAddTitle.orEmpty()) }
    var releaseYear by remember(show) { mutableStateOf(initialDraft.releaseYear) }
    var studioIds by remember(show) { mutableStateOf(initialValues?.studioIds ?: emptyList()) }
    var authorIds by remember(show) { mutableStateOf(initialValues?.authorIds ?: emptyList()) }
    // Legacy personal tags share the genre membership in the current database.
    var genreIds by remember(show) { mutableStateOf(initialValues.personalTagIds()) }
    var description by remember(show) { mutableStateOf(initialValues?.description ?: "") }
    // Keep the tier editor's -1 "No rating" value intact when applying unrelated metadata.
    var rating by remember(show) { mutableStateOf<Float?>(initialValues?.rating?.takeIf { it != 0f }) }
    var manualStatus by remember(show) { mutableStateOf(initialValues?.status ?: Status.Planning) }
    val entryCountEdit = remember(show) { CountTrackingEdit() }
    var statusWasSelected by remember(show) { mutableStateOf(false) }
    var releasingEvery by remember(show) { mutableStateOf(initialDraft.releasingEvery) }
    var references by remember(show) { mutableStateOf(initialReferences) }
    var seasonTrackingBaseline by remember(show) { mutableStateOf(initialReferences) }
    var personalTagInput by remember(show) { mutableStateOf("") }
    var creditTagInput by remember(show) { mutableStateOf("") }
    val creditTagType = if (forManga) TagType.AUTHOR else TagType.STUDIO
    var showNewTagPopup by remember(show) { mutableStateOf(false) }
    var newTagInitialType by remember(show) { mutableStateOf(TagType.GENRE) }
    var newTagInitialName by remember(show) { mutableStateOf("") }
    var showAutofillPopup by remember(show) { mutableStateOf(false) }
    var episodesTotal by remember(show) { mutableStateOf(initialDraft.episodesTotal) }
    var episodesProgress by remember(show) { mutableStateOf(initialValues?.episodesProgress ?: 0) }
    var rewatches by remember(show) { mutableStateOf(initialDraft.rewatches) }
    var bannerArt by remember(show) { mutableStateOf(initialDraft.bannerArt) }
    var coverArt: Art by remember(show) { mutableStateOf(initialDraft.coverArt) }

    // Mount the editor's dialog first so the review owns the topmost window and keyboard focus.
    LaunchedEffect(show) {
        if (show && startInMetadata && canEdit()) showAutofillPopup = true
    }

    fun currentStatus() = seasonDerivedStatus(references, forManga)?.takeIf {
        // Derive from the live draft only while it differs in tracking, not for an untouched legacy entry.
        seasonTrackingChanged(seasonTrackingBaseline, references)
    } ?: manualStatus

    fun currentDraft() = initialDraft.copy(
        title = animeName, releaseYear = releaseYear, studioIds = studioIds, authorIds = authorIds,
        genreIds = genreIds, description = description, rating = rating ?: 0f, status = currentStatus(),
        releasingEvery = releasingEvery, references = references, coverArt = coverArt, bannerArt = bannerArt,
        episodesTotal = episodesTotal, episodesProgress = episodesProgress, rewatches = rewatches,
    )

    val derivedSeasonStatus = seasonDerivedStatus(references, forManga)
    val status = currentStatus()

    fun updateSeasonTracking(update: (List<Reference>) -> List<Reference>) {
        references = update(references)
    }

    fun editEntryCounts(progress: Int = episodesProgress, total: Int = episodesTotal) {
        if (progress == episodesProgress && total == episodesTotal) return
        val before = CountTracking(episodesProgress, episodesTotal, manualStatus)
        episodesProgress = progress
        episodesTotal = total
        if (seasonDerivedStatus(references, forManga) == null) {
            manualStatus = entryCountEdit.update(before, progress, total) ?: manualStatus
        } else {
            entryCountEdit.reset()
        }
    }

    fun stepEntryCounts(progress: Int = episodesProgress, total: Int = episodesTotal) {
        entryCountEdit.reset()
        editEntryCounts(progress, total)
        entryCountEdit.reset()
    }

    val titleRequester = remember { FocusRequester() }
    val personalTagsRequester = remember { FocusRequester() }
    val statusRequester = remember { FocusRequester() }
    val releasingEveryRequester = remember { FocusRequester() }

    fun openNewTag(type: TagType, name: String) {
        if (!canEdit()) return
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
        if (!canEdit()) return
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
        val withCatalogTotals = references.applyLinkedPartTotals(selection.partTotals)
        if (!forManga && withCatalogTotals != references) {
            val before = references.associateBy(Reference::editorKey)
            val after = withCatalogTotals.associateBy(Reference::editorKey)
            // A catalog suggestion does not turn an otherwise unchanged tracking field into a local edit.
            seasonTrackingBaseline = seasonTrackingBaseline.map { row ->
                val updated = after[row.editorKey]
                if (updated != null && before[row.editorKey]?.total == row.total) row.copy(total = updated.total) else row
            }
        }
        references = withCatalogTotals

        try {
            if (selection.cover != null && selection.cover.isNotBlank()) {
                val art = ImageController.downloadNewArt(selection.cover)
                if (canEdit()) coverArt = art
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            showAlert("Failed to download cover image: ${e.message ?: "Unknown error"}")
        }

        if (!canEdit()) return
        try {
            if (selection.banner != null && selection.banner.isNotBlank()) {
                val art = ImageController.downloadNewArt(selection.banner)
                if (canEdit()) bannerArt = art
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            showAlert("Failed to download banner image: ${e.message ?: "Unknown error"}")
        }

        if (!canEdit()) return
        massCreateAndApplyTags(selection.genres, TagType.GENRE)
        massCreateAndApplyTags(selection.studios, TagType.STUDIO)
        massCreateAndApplyTags(selection.author, TagType.AUTHOR)

    }


    if (show) {
        val coroutineScope = rememberCoroutineScope()
        val editable = !saving
        var artworkPending by remember { mutableStateOf(false) }
        var confirmingDiscard by remember { mutableStateOf(false) }

        fun requestClose() {
            if (!canEdit() || confirmingDiscard) return
            if (currentDraft() != initialDraft || personalTagInput.isNotEmpty() || creditTagInput.isNotEmpty()) {
                confirmingDiscard = true
            } else onDismiss()
        }

        // Mark pending before launching so another click (including Save) cannot race the coroutine.
        fun applyArtwork(block: suspend () -> Unit) {
            if (artworkPending || !canEdit()) return
            artworkPending = true
            coroutineScope.launch {
                try {
                    if (canEdit()) block()
                } finally {
                    artworkPending = false
                }
            }
        }

        fun chooseLocalArtwork(apply: (Art) -> Unit) = applyArtwork {
            try {
                val artwork = chooseArtwork()
                currentCoroutineContext().ensureActive()
                if (canEdit()) artwork?.let(apply)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                showAlert("Could not attach artwork: ${failure.message ?: "Unknown error"}")
            }
        }

        AutofillPopup(
            show = showAutofillPopup && editable,
            references = references,
            onDismiss = { showAutofillPopup = false },
            onConfirm = applyMetadata@{ selection ->
                if (!canEdit() || !showAutofillPopup) return@applyMetadata
                showAutofillPopup = false
                applyArtwork {
                    try {
                        applyAutofillSelection(selection)
                    } catch (_: TagIdExhaustedException) {
                        showAlert("Could not add more tags: tag ID space is exhausted.")
                    }
                }
            },
            onPullFromAniList = pullMetadata@{ referenceIds, priorityIndex, onPulled, onError ->
                if (!canEdit() || !showAutofillPopup) return@pullMetadata
                AutofillController.pullParsedAutofill(
                    referenceIds,
                    { result -> if (canEdit()) onPulled(result) },
                    coroutineScope,
                    priorityIndex,
                    onError = { error -> if (canEdit()) onError(error) },
                    forManga = forManga,
                )
            },
            forManga = forManga,
            preselectFields = initialValues == null && forceShowAutofillPopup,
            entryProgress = episodesProgress,
            preferredTitle = quickAddTitle.takeIf { references.any { ref -> ref.alId == alIdToBePassed } },
            canEdit = { canEdit() && showAutofillPopup },
        )
        EntryEditorDialog(onDismissRequest = ::requestClose, confirmButton = {
            Button(
                onClick = {
                    if (artworkPending || !canEdit() || saveConflict || confirmingDiscard || animeName.isNullOrBlank()) return@Button
                    onConfirm(currentDraft())
                },
                enabled = !animeName.isNullOrBlank() && !saving && !saveConflict && !artworkPending && !confirmingDiscard
            ) {
                Text(if (saving) "Saving…" else if (initialValues == null) "Create entry" else "Save changes")
            }
        }, dismissButton = {
            TextButton(onClick = ::requestClose, enabled = !saving) { Text("Cancel") }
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
                            onValueChange = { if (canEdit()) animeName = it },
                            enabled = editable,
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
                            enabled = editable,
                            canEdit = ::canEdit,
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
                            enabled = editable,
                            canEdit = ::canEdit,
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
                                        highlightIfEmpty = currentTier == -1,
                                        enabled = editable,
                                        canEdit = ::canEdit,
                                    )
                                } else {
                                    FloatPicker(
                                        value = rating?.takeIf { it >= 0f },
                                        onValueChange = { rating = it },
                                        label = if (status == Status.Planning) "Priority" else "Rating",
                                        modifier = Modifier.weight(1f),
                                        highlightIfEmpty = true,
                                        enabled = editable,
                                        canEdit = ::canEdit,
                                    )
                                }
                            }
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IntPicker(
                            value = episodesProgress,
                            onValueChange = { editEntryCounts(progress = it) },
                            onIncrement = { if (episodesProgress < Int.MAX_VALUE) stepEntryCounts(progress = episodesProgress + 1) },
                            onDecrement = { if (episodesProgress > 0) stepEntryCounts(progress = episodesProgress - 1) },
                            label = if (forManga) "Ch. Progress" else "Ep. Progress",
                            preserveEmptyInput = true,
                            onInputBlur = entryCountEdit::reset,
                            enabled = editable,
                            canEdit = ::canEdit,
                            modifier = Modifier.widthIn(min = progressPickerWidth).weight(1f)
                        )
                        IntPicker(
                            value = episodesTotal,
                            onValueChange = { editEntryCounts(total = it) },
                            onIncrement = { if (episodesTotal < Int.MAX_VALUE) stepEntryCounts(total = episodesTotal + 1) },
                            onDecrement = { if (episodesTotal > 0) stepEntryCounts(total = episodesTotal - 1) },
                            label = if (forManga) "Chs. Total" else "Eps Total",
                            preserveEmptyInput = true,
                            onInputBlur = entryCountEdit::reset,
                            enabled = editable,
                            canEdit = ::canEdit,
                            modifier = Modifier.widthIn(min = progressPickerWidth).weight(1f)
                        )
                        IntPicker(
                            value = rewatches,
                            onValueChange = { rewatches = it },
                            onIncrement = { rewatches += 1 },
                            onDecrement = { rewatches = (rewatches - 1).coerceAtLeast(0) },
                            label = if (forManga) "Rereads" else "Rewatches",
                            enabled = editable,
                            canEdit = ::canEdit,
                            modifier = Modifier.widthIn(min = progressPickerWidth).weight(1f)
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val statusModifier = Modifier.widthIn(min = 152.dp).weight(1f).focusRequester(statusRequester)
                            .focusProperties { next = releasingEveryRequester }
                        if (derivedSeasonStatus == null) {
                            SimpleDropdown(
                                options = Status.entries.toList(),
                                selectedOption = status,
                                onOptionSelected = { newStatus ->
                                    if (seasonDerivedStatus(references, forManga) == null) {
                                        manualStatus = newStatus
                                        entryCountEdit.reset()
                                        statusWasSelected = true
                                        if (newStatus == Status.Completed) {
                                            episodesProgress = completedTrackingProgress(episodesProgress, episodesTotal) ?: episodesProgress
                                        }
                                    }
                                },
                                label = "Status",
                                modifier = statusModifier,
                                highlightIfEmpty = !statusWasSelected && status == Status.Planning,
                                enabled = editable,
                                canEdit = ::canEdit,
                            )
                        } else {
                            Column(Modifier.widthIn(min = 152.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Status", style = MaterialTheme.typography.labelMedium)
                                Text(status.displayName, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (status == derivedSeasonStatus) "Set by season tracking" else "Updates when you edit season tracking",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        SimpleDropdown(
                            options = ReleaseSchedule.entries.toList(),
                            selectedOption = releasingEvery,
                            onOptionSelected = { releasingEvery = it },
                            enabled = editable,
                            canEdit = ::canEdit,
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
                            }, modifier = Modifier.widthIn(min = 112.dp).weight(1f), label = "Year",
                            enabled = editable, canEdit = ::canEdit,
                        )
                    }
                    EntryReferences(
                        references, forManga,
                        enabled = editable,
                        canEdit = ::canEdit,
                        metadataEnabled = !artworkPending && editable,
                        onChooseMetadata = { if (!artworkPending && canEdit()) showAutofillPopup = true },
                    ) { update -> if (canEdit()) updateSeasonTracking(update) }

                    NewTagPopup(
                        show = showNewTagPopup && editable,
                        onDismiss = { showNewTagPopup = false },
                        onConfirm = createTag@{ name, color, type ->
                            if (!canEdit() || !showNewTagPopup) return@createTag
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
                        onValueChange = { if (canEdit()) description = it },
                        enabled = editable,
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
                                        if (canEdit()) coverArt = coverArt.copy(localPath = newPath)
                                    },
                                    onClick = { chooseLocalArtwork { coverArt = it } },
                                    enabled = editable,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Banner", style = MaterialTheme.typography.bodySmall)
                                ImageInput(
                                    modifier = Modifier.size(width = 144.dp, height = 48.dp)
                                        .semantics { contentDescription = "Choose banner artwork" },
                                    imagePath = bannerArt.localPath,
                                    onImagePathChange = { newPath ->
                                        if (canEdit()) bannerArt = bannerArt.copy(localPath = newPath)
                                    },
                                    onClick = { chooseLocalArtwork { bannerArt = it } },
                                    enabled = editable,
                                )
                            }
                        }
                    }
                }
            }
        })
        if (confirmingDiscard) {
            AlertDialog(
                onDismissRequest = { confirmingDiscard = false },
                title = { Text("Discard changes?") },
                confirmButton = {
                    TextButton(onClick = { if (canEdit()) onDismiss() }, enabled = !saving) {
                        Text("Discard draft", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { confirmingDiscard = false }) { Text("Keep editing") } },
            )
        }
    }
}

@Composable
private fun EntryEditorHeading(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryEditorDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable ColumnScope.() -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = DialogProperties(dismissOnClickOutside = false)) {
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
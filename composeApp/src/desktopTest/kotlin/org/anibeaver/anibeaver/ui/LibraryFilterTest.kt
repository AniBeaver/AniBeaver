package org.anibeaver.anibeaver.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagMatchMode
import org.anibeaver.anibeaver.core.datastructures.TagType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LibraryFilterTest {
    @Test
    fun narrowTagsRemainReachableJustAboveTheHeightBreakpoint() {
        for ((width, height, scale) in listOf(Triple(300, 336, 1f), Triple(360, 432, 1.3f))) {
            withTaggedLibrary(360, 620, scale) {
                openFilters()
                activate("Tags")
                resize(width, height)
                assertDialogVisible("Search tags", "Cancel", "Apply filters")
                selectTag("adventure 090", "Adventure 090")
                findInDialog("Show selected tags", direction = -1)
                activate("Show selected tags")
                findInDialog("Adventure 090")
                assertDialogVisible("Adventure 090", "Apply filters")
                activate("Apply filters")
                assertEquals(1, model.animeFilterData.value?.selectedTagIds?.size)
                assertTrue(dialogNodes().isEmpty())
            }
        }
    }

    @Test
    fun previewCountsOnlyCurrentSearchResultsWithoutApplyingDraft() = withLibrary(
        EntryData(title = "Harbor Feature", rating = 9f),
        EntryData(title = "Harbor Solo", rating = 6f),
        EntryData(title = "Field Notes", rating = 9f),
        width = 720, height = 620, density = Density(1f),
    ) {
        type("Harbor")
        openFilters()
        assertDialogVisible("2 of 2 search results match")
        setField("Minimum rating", "8")
        assertDialogVisible("1 of 2 search results match")
        assertEquals(null, model.animeFilterData.value?.minRating)

        setField("Minimum rating", "NaN")
        assertDialogVisible("Fix invalid filters to see matches")
        assertTrue(dialogNodes().none { it.hasText("1 of 2 search results match") })
        assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))

        activate("Cancel")
        assertVisible("Harbor Feature", "Harbor Solo")
        assertHidden("Field Notes")
        openFilters()
        assertDialogVisible("2 of 2 search results match")
        setField("Minimum rating", "8")
        assertDialogVisible("1 of 2 search results match")
        activate("Apply filters")
        assertVisible("Harbor Feature")
        assertHidden("Harbor Solo", "Field Notes")
    }

    @Test
    fun selectedTagsStayReviewableAndCanBeRemovedWithoutLosingOtherChoices() = withTaggedLibrary(360, 490, 1.3f) {
        openFilters()
        setField("Minimum rating", "8")
        activate("Tags")
        findInDialog("Match all")
        activate("Match all")
        findInDialog("Search tags", direction = -1)
        selectTag("adventure 090", "Adventure 090")
        selectTag("northlight", "Northlight")
        setField("Search tags", "not present")
        findInDialog("Show selected tags")
        activate("Show selected tags")
        assertDialogVisible("2 tags selected")
        findInDialog("Adventure 090")
        activate("Adventure 090")
        assertTrue(dialogNodes().none { it.hasText("Adventure 090") })
        findInDialog("Northlight")
        assertDialogVisible("Northlight")
        findInDialog("Clear selected tags", direction = -1)
        activate("Clear selected tags")
        findInDialog("No tags selected.")
        assertDialogVisible("0 tags selected", "No tags selected.")
        activate("Apply filters")
        val applied = assertNotNull(model.animeFilterData.value)
        assertEquals(emptyList(), applied.selectedTagIds)
        assertEquals(TagMatchMode.All, applied.tagMatchMode)
        assertEquals(8f, applied.minRating)
        assertVisible("1 active criterion · Results: 1 of 4")
    }

    @Test
    fun manyTagsStaySearchableAndDraftActionsReachableAtThreeWidths() {
        for ((width, height, fontScale) in listOf(Triple(360, 490, 1.3f), Triple(720, 620, 1f), Triple(1100, 700, 1f))) {
            withTaggedLibrary(width, height, fontScale) {
                openFilters()
                assertDialogVisible("Cancel", "Apply filters", "Reset")
                activate("Tags")
                setField("Search tags", "not present")
                assertDialogVisible("No tags match your search.", "Apply filters")
                selectTag("adventure 090", "Adventure 090")
                selectTag("adventure 089", "Adventure 089")
                selectTag("northlight", "Northlight")
                assertDialogVisible("3 tags selected", "Cancel", "Apply filters")
                activate("Apply filters")
                assertHidden("Harbor Rival", "Harbor Without Tags")
                assertVisible("1 active criterion · Results: 2 of 4", "Tags: 3 selected (any per category)")

                openFilters()
                activate("Tags")
                findInDialog("Match all")
                activate("Match all")
                activate("Cancel")
                assertVisible("1 active criterion · Results: 2 of 4")
                openFilters()
                activate("Tags")
                findInDialog("Match all")
                activate("Match all")
                activate("Apply filters")
                assertVisible("1 active criterion · Results: 1 of 4", "Tags: 3 selected (all per category)")
                assertHidden("Harbor Solo", "Harbor Rival", "Harbor Without Tags")
                val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }
                scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 500f)
                render(35)
                assertVisible("Harbor Feature")
            }
        }
    }

    @Test
    fun invalidBoundsBlockApplyAndOpenBoundsMatchGroupedYears() = withLibrary(
        EntryData(title = "Harbor Feature", releaseYear = "2019–2022", rating = 8.5f),
        EntryData(title = "Harbor Archive", releaseYear = "2018 - 2019", rating = 8.5f),
        EntryData(title = "Harbor Unknown", releaseYear = "", rating = 8.5f),
        EntryData(title = "Harbor Short", releaseYear = "2021", rating = 7f),
        width = 500, height = 620, density = Density(1f),
    ) {
        openFilters()
        setField("Minimum rating", "NaN")
        assertDialogVisible("Enter a finite, non-negative rating.")
        assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
        setField("Minimum rating", "8.5")
        setField("Minimum year", "2020")
        setField("Maximum year", "2019")
        assertDialogVisible("Minimum year must not exceed maximum year.")
        assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
        setField("Maximum year", "")
        activate("Apply filters")
        assertVisible("Harbor Feature", "2 active criteria · Results: 1 of 4")
        assertHidden("Harbor Archive", "Harbor Unknown", "Harbor Short")
        val applied = assertNotNull(model.animeFilterData.value)
        assertEquals(null, applied.maxYear)
        assertEquals(null, applied.maxRating)
    }

    @Test
    fun tagsStayUsableAt240DpWhenBothBoundsAreInvalid() = verifyCompactTagsWithErrors(1f)

    @Test
    fun tagsStayUsableAt240DpWithLargeTextWhenBothBoundsAreInvalid() = verifyCompactTagsWithErrors(1.3f)

    private fun verifyCompactTagsWithErrors(fontScale: Float) {
        withTaggedLibrary(360, 620, fontScale) {
            openFilters()
            setField("Minimum rating", "NaN")
            setField("Minimum year", "10000")
            activate("Tags")
            resize(360, 240)
            assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
            assertDialogVisible("Cancel", "Search tags")
            selectTag("adventure 090", "Adventure 090")
            findInDialog("Match all", direction = -1)
            activate("Match all")
            assertDialogVisible("Cancel")
            activate("Cancel")
            assertTrue(dialogNodes().isEmpty())
            assertEquals(emptyList(), model.animeFilterData.value?.selectedTagIds)
        }
    }

    @Test
    fun invalidRatingAndYearAreReachableFromTheTagsTab() = verifyCorrectionJourney(240, 1.3f, 17_000_000L)

    @Test
    fun correctionJourneySurvivesNeighboringViewportAndFrameCadences() {
        verifyCorrectionJourney(240, 1.3f, 8_000_000L)
        verifyCorrectionJourney(240, 1.22f, 33_000_000L)
        verifyCorrectionJourney(251, 1.3f, 16_000_000L)
    }

    private fun verifyCorrectionJourney(height: Int, fontScale: Float, cadence: Long) = withTaggedLibrary(360, 620, fontScale) {
        openFilters()
        setField("Minimum rating", "NaN")
        setField("Minimum year", "10000")
        activate("Tags")
        resize(360, height)
        frameStepNanos = cadence
        assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
        activate("General")
        activate("Fix rating", frames = 0)
        replaceFocusedDialogField("Minimum rating", "NaN", "12.5")
        assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
        activate("Tags")
        activate("General")
        activate("Fix year", frames = 0)
        replaceFocusedDialogField("Minimum year", "10000", "2020")
        activate("Apply filters")
        assertTrue(dialogNodes().isEmpty())
        assertEquals(12.5f, model.animeFilterData.value?.minRating)
        assertEquals("2020", model.animeFilterData.value?.minYear)
        openFilters()
        assertEquals("12.5", dialogField("Minimum rating").config[SemanticsProperties.EditableText].text)
        assertEquals("2020", dialogField("Minimum year").config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun pendingCorrectionCannotOverrideNewerDialogActions() = withTaggedLibrary(360, 620, 1.3f) {
        openFilters()
        setField("Minimum rating", "NaN")
        setField("Minimum year", "10000")
        activate("Tags")
        resize(360, 240)
        activate("General")

        activate("Fix rating", frames = 0)
        activate("Fix year", frames = 0)
        awaitFocusedDialogField("Minimum year")
        assertFalse(dialogField("Minimum rating").config.getOrNull(SemanticsProperties.Focused) == true)

        activate("General")
        activate("Fix rating", frames = 0)
        activate("Tags", frames = 0)
        render(35)
        assertDialogVisible("Search tags", "Cancel")
        activate("General")
        assertDialogVisible("Fix rating", "Fix year")
        assertNoFocusedDialogField()

        activate("Fix year", frames = 0)
        press(Key.Escape, frames = 0)
        render(35)
        assertTrue(dialogNodes().isEmpty())
        openFilters()
        assertNoFocusedDialogField()
        assertFalse(button("Apply filters").config.contains(SemanticsProperties.Disabled))

        resize(360, 620)
        setField("Minimum rating", "NaN")
        activate("Tags")
        resize(360, 240)
        activate("General")
        activate("Fix rating", frames = 0)
        activate("Reset", frames = 0)
        render(35)
        assertNoFocusedDialogField()
        assertFalse(button("Apply filters").config.contains(SemanticsProperties.Disabled))
        assertEquals("", dialogField("Minimum rating").config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun correctionSurvivesResizeBeforeScrollPlacement() {
        for (height in listOf(200, 181)) {
            withTaggedLibrary(360, 620, 1.3f) {
                openFilters()
                setField("Minimum rating", "NaN")
                activate("Tags")
                resize(360, 240)
                activate("General")
                activate("Fix rating", frames = 0)
                resize(360, height)

                val field = awaitFocusedDialogField("Minimum rating", requireFullHeight = height == 200)
                val viewport = dialogNodes().first { it.config.contains(SemanticsActions.ScrollBy) }.boundsInRoot
                assertEquals(minOf(field.size.height.toFloat(), viewport.height), field.boundsInRoot.height)
                assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
                assertTrue(field.config[SemanticsActions.SetSelection].action!!.invoke(0, 3, false))
                render()
                typeIntoFocusedField("8")
                assertEquals("8", dialogField("Minimum rating").config[SemanticsProperties.EditableText].text)
                activate("Apply filters")
                assertEquals(8f, assertNotNull(model.animeFilterData.value).minRating)
            }
        }
    }

    @Test
    fun correctionRemainsEditableWhenViewportIsShorterThanTheField() {
        for ((height, fullHeight) in listOf(181 to false, 240 to true)) {
            withTaggedLibrary(360, 620, 1.3f) {
                openFilters()
                setField("Maximum rating", "NaN")
                activate("Tags")
                resize(360, height)
                activate("General")
                activate("Fix rating", frames = 0)
                val field = awaitFocusedDialogField("Maximum rating", requireFullHeight = fullHeight)
                val viewport = dialogNodes().first { it.config.contains(SemanticsActions.ScrollBy) }.boundsInRoot
                assertEquals(fullHeight, viewport.height >= field.size.height, "Unexpected viewport size")
                assertEquals("NaN", field.config[SemanticsProperties.EditableText].text)
                assertTrue(field.config[SemanticsActions.SetSelection].action!!.invoke(0, 3, false))
                render()
                typeIntoFocusedField("8")
                assertEquals("8", dialogField("Maximum rating").config[SemanticsProperties.EditableText].text)
                activate("Apply filters")
                val applied = assertNotNull(model.animeFilterData.value)
                assertEquals(8f, applied.maxRating)
                assertEquals(null, applied.minRating)
            }
        }
    }

    @Test
    fun fixYearCanClearTheInvertedMinimumAtDefaultSize() = withTaggedLibrary(720, 620, 1f) {
        openFilters()
        setField("Minimum year", "2022")
        setField("Maximum year", "2020")
        activate("Tags")
        activate("General")
        assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
        activate("Fix year")
        replaceFocusedDialogField("Minimum year", "2022", "")
        assertFalse(dialogNodes().any { it.hasText("Fix year") })
        activate("Apply filters")
        val applied = assertNotNull(model.animeFilterData.value)
        assertEquals(null, applied.minYear)
        assertEquals("2020", applied.maxYear)
    }

    @Test
    fun ratingBoundsAboveTenAreAcceptedAndMatchTheInclusiveRange() = withLibrary(
        EntryData(title = "Harbor Twelve", rating = 12.5f),
        EntryData(title = "Harbor Ten", rating = 10f),
        EntryData(title = "Harbor Fourteen", rating = 14f),
    ) {
        openFilters()
        setField("Minimum rating", "12.5")
        setField("Maximum rating", "13")
        activate("Apply filters")
        assertVisible("Harbor Twelve", "1 active criterion · Results: 1 of 3")
        assertHidden("Harbor Ten", "Harbor Fourteen")
    }

    @Test
    fun missingLiveTagFailsClosedAndCanBeClearedWithoutClearingSearch() {
        val id = TagsController.addTag("Retired", "#7575B3", TagType.GENRE)
        try {
            withLibrary(EntryData(title = "Harbor Original", genreIds = listOf(id)), EntryData(title = "Field Notes")) {
                type("harbor")
                openFilters()
                activate("Tags")
                selectTag("retired", "Retired")
                activate("Apply filters")
                assertVisible("Harbor Original")
                openFilters()
                assertDialogVisible("1 of 1 search results match")
                TagsController.removeTagById(id)
                render()
                assertDialogVisible("Fix invalid filters to see matches")
                assertTrue(button("Apply filters").config.contains(SemanticsProperties.Disabled))
                activate("Cancel")
                assertVisible("No entries match your search or filters.", "Clear filters", "Clear search")
                click("Clear filters")
                assertVisible("Harbor Original", "Clear search")
                assertHidden("Field Notes")
            }
        } finally {
            TagsController.removeTagById(id)
        }
    }

    @Test
    fun resettingDraftOrClearingAppliedCriteriaDoesNotClearTitleSearch() = withLibrary(
        EntryData(title = "Harbor Feature", releaseYear = "2020", releasingEvery = ReleaseSchedule.Monday,
            references = listOf(Reference(note = "Linked part", alId = "20"))),
        EntryData(title = "Harbor Archive", status = Status.Completed),
        EntryData(title = "Field Notes"),
    ) {
        type("harbor")
        openFilters()
        for (label in listOf("In Progress", "Monday", "Linked")) {
            findInDialog(label)
            activate(label)
        }
        activate("Apply filters")
        assertVisible("Harbor Feature", "3 active criteria · Results: 1 of 3", "Clear search")
        assertHidden("Harbor Archive", "Field Notes")

        openFilters()
        activate("Reset")
        press(Key.Escape)
        assertTrue(dialogNodes().isEmpty(), "Escape must dismiss without applying the reset")
        assertVisible("3 active criteria · Results: 1 of 3")

        openFilters()
        activate("Reset")
        activate("Apply filters")
        assertVisible("Harbor Archive", "Clear search")
        assertHidden("Field Notes", "Clear filters")

        openFilters()
        findInDialog("Completed")
        activate("Completed")
        activate("Apply filters")
        click("Clear filters")
        assertVisible("Harbor Archive", "Harbor Feature", "Clear search")
        assertHidden("Field Notes", "Clear filters")
    }

    @Test
    fun activeCriteriaAreVisibleEvenWhenEveryEntryMatches() = withLibrary(EntryData(title = "Harbor Feature")) {
        openFilters()
        findInDialog("In Progress")
        activate("In Progress")
        activate("Apply filters")
        assertVisible("1 active criterion · Results: 1 of 1", "Status: In Progress", "Clear filters")
    }
}

private fun withTaggedLibrary(width: Int, height: Int, fontScale: Float, test: LibraryScene.() -> Unit) {
    val genres = (1..100).map { TagsController.addTag("Adventure ${it.toString().padStart(3, '0')}", "#468D92", TagType.GENRE) }
    val studio = TagsController.addTag("Northlight", "#7575B3", TagType.STUDIO)
    val otherStudio = TagsController.addTag("Rival Studio", "#9175B3", TagType.STUDIO)
    val both = listOf(genres[88], genres[89])
    try {
        withLibrary(
            EntryData(title = "Harbor Feature", genreIds = both, studioIds = listOf(studio), rating = 10f),
            EntryData(title = "Harbor Solo", tagIds = listOf(genres[88]), studioIds = listOf(studio)),
            EntryData(title = "Harbor Rival", genreIds = both, studioIds = listOf(otherStudio)),
            EntryData(title = "Harbor Without Tags"),
            width = width, density = Density(1f, fontScale), height = height, test = test,
        )
    } finally {
        (genres + studio + otherStudio).forEach(TagsController::removeTagById)
    }
}

private fun SemanticsNode.hasText(label: String) =
    config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

private fun LibraryScene.openFilters() = click("Filter entries")

internal fun LibraryScene.assertDialogVisible(vararg labels: String) = labels.forEach { label ->
    assertTrue(dialogNodes().any { it.hasText(label) && !it.boundsInRoot.isEmpty }, "Dialog text is not visible: $label")
}

private fun LibraryScene.button(label: String) = dialogNodes(merged = true).firstOrNull {
    it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && !it.boundsInRoot.isEmpty
} ?: error("Dialog action is not visible: $label")

internal fun LibraryScene.activate(label: String, frames: Int = 5) {
    val node = button(label)
    assertFalse(node.config.contains(SemanticsProperties.Disabled), "$label is disabled")
    assertTrue(node.config[SemanticsActions.RequestFocus].action!!.invoke(), "Could not focus $label")
    press(Key.Enter, frames)
}

private fun LibraryScene.findInDialog(label: String, direction: Int = 1) {
    repeat(16) {
        if (dialogNodes().any { it.hasText(label) && !it.boundsInRoot.isEmpty }) return
        val scroll = dialogNodes().firstOrNull { it.config.contains(SemanticsActions.ScrollBy) }
            ?: error("Dialog has no scrollable area to reach $label")
        scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, direction * scroll.boundsInRoot.height / 2)
        render(35)
    }
    assertDialogVisible(label)
}

private fun LibraryScene.setField(label: String, value: String) {
    findInDialog(label)
    val field = dialogField(label)
    assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
    assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
    render()
}

private fun LibraryScene.dialogField(label: String) = dialogNodes(merged = true).firstOrNull {
    it.hasText(label) && it.config.contains(SemanticsActions.SetText)
} ?: error("Dialog field not found: $label")

private fun LibraryScene.assertNoFocusedDialogField() = assertFalse(dialogNodes().any {
    it.config.contains(SemanticsActions.SetText) && it.config.getOrNull(SemanticsProperties.Focused) == true
}, "An edit field stole focus after the correction was superseded")

private fun LibraryScene.awaitFocusedDialogField(label: String, requireFullHeight: Boolean = true): SemanticsNode {
    repeat(35) {
        val field = dialogField(label)
        if (field.config.getOrNull(SemanticsProperties.Focused) == true) {
            assertFieldVisible(label, field, requireFullHeight)
            return field
        }
        render(1)
    }
    error("$label is not focused")
}

private fun assertFieldVisible(label: String, field: SemanticsNode, requireFullHeight: Boolean) {
    val bounds = field.boundsInRoot
    if (requireFullHeight) {
        assertEquals(field.size.height.toFloat(), bounds.height, "$label is clipped: $bounds")
    } else {
        assertTrue(bounds.height > 0, "$label is not visible: $bounds")
    }
    assertEquals(field.size.width.toFloat(), field.boundsInRoot.width, "$label is clipped: ${field.boundsInRoot}")
}

private fun LibraryScene.replaceFocusedDialogField(label: String, original: String, updated: String) {
    awaitFocusedDialogField(label)
    render(35) // A background bring-into-view operation must not clip the focused field again.
    val field = dialogField(label)
    assertEquals(true, field.config.getOrNull(SemanticsProperties.Focused), "$label lost focus")
    assertFieldVisible(label, field, requireFullHeight = true)
    assertEquals(original, field.config[SemanticsProperties.EditableText].text)
    assertTrue(field.config[SemanticsActions.SetSelection].action!!.invoke(0, original.length, false))
    render()
    if (updated.isEmpty()) press(Key.Backspace) else typeIntoFocusedField(updated)
    assertEquals(updated, dialogField(label).config[SemanticsProperties.EditableText].text)
}

internal fun LibraryScene.selectTag(query: String, name: String) {
    setField("Search tags", query)
    findInDialog(name)
    activate(name)
}

package org.anibeaver.anibeaver.ui

import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.Reference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryLayoutTest {
    @Test
    fun completeToolbarFitsAtCompactWidthWithLargerText() = withLibrary(
        EntryData(title = "Sample series"), width = 300, density = Density(0.75f, 1.3f),
    ) {
        listOf(
            "Add anime", "Add from AniList", "Search titles", "Filter entries", "Manage tags",
            "Sort by", "Sort order", "Group by status:", "Collapse All", "Expand All",
        ).forEach(::assertSingleLine)
        assertVisible("Sample series")
    }

    @Test
    fun wideToolbarSharesRowsWithoutMixingBrowsingAndViewingControls() = withLibrary(
        EntryData(title = "Sample series"), width = 850,
    ) {
        val heading = textNode("Anime").boundsInRoot
        val search = textNode("Search titles").boundsInRoot
        val sort = textNode("Sort by").boundsInRoot
        for (label in listOf("Add anime", "Add from AniList")) {
            assertTrue(textNode(label).boundsInRoot.center.y in heading.top..heading.bottom, label)
        }
        for (label in listOf("Filter entries", "Manage tags")) {
            val bounds = textNode(label).boundsInRoot
            assertTrue(bounds.bottom > search.top && bounds.top < sort.top, label)
        }
        assertTrue(sort.top > search.bottom)
        assertVisible("Sample series")
    }

    @Test
    fun filterAndTagManagementRemainSeparateActions() = withLibrary(EntryData(title = "Sample series"), width = 400) {
        click("Filter entries")
        assertVisible("Filter Entries", "Reset", "Apply filters")
        click("Cancel")
        assertHidden("Filter Entries")

        click("Manage tags")
        assertVisible("Manage Tags", "Create new tag")
        click("Close")
        assertHidden("Manage Tags")
    }

    @Test
    fun longTitleAndProgressCanUseASecondLineAtOneAndAHalfScale() {
        val title = "Field notes from the wandering astronomer and a very unusual night"
        val metadata = "11/24 eps (0x rewatches) • 2000 • Irregular • [In Progress]"
        withLibrary(EntryData(title = title, episodesProgress = 11, episodesTotal = 24), width = 540, density = Density(1.5f)) {
            for (label in listOf(title, metadata)) {
                assertVisible(label)
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(textNode(label).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
                assertEquals(2, layouts.single().lineCount, label)
            }
        }
    }

    @Test
    fun progressSharesTheRightSideEditAndDeleteColumnAtBothWidths() {
        for (width in listOf(540, 1430)) {
            withLibrary(
                EntryData(title = "First series", rating = 9f),
                EntryData(title = "Second series", references = listOf(Reference(note = "First", alId = ""))),
                width = width, density = Density(1.5f),
            ) {
                val actions = nodes(merged = true).filter {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { label -> label in listOf("Edit", "Delete") } == true
                }
                val increments = nodes().filter { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "+1" } == true }
                assertEquals(2, increments.size, "Each card should show only a compact +1 label at width $width")
                assertEquals(4, actions.size)
                increments.forEach { increment ->
                    val b = increment.boundsInRoot
                    val peers = actions.filter { candidate ->
                        val peer = candidate.boundsInRoot
                        b.center.x in peer.left..peer.right && peer.bottom <= b.top && b.center.y - peer.center.y < 150
                    }
                    assertTrue(!b.isEmpty && peers.size == 2, "+1 must sit below Edit and Delete in the right-side column at width $width")
                }
                assertHidden("Undo", "+1 entry episode", "+1 episode…")
                if (width == 1430) {
                    assertEquals(textNode("First series").boundsInRoot.top, textNode("Second series").boundsInRoot.top)
                    assertEquals(increments[0].boundsInRoot.top, increments[1].boundsInRoot.top)
                }
            }
        }
    }

    @Test
    fun statusHeadingIsTheOnlyDisclosure() = withLibrary(EntryData(title = "First series")) {
        assertHidden("Collapse", "Expand")
        val heading = nodes(merged = true).single { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "In Progress" } == true
        }
        assertTrue(heading.config.contains(SemanticsProperties.Heading))
        assertEquals("Collapse", heading.config[SemanticsActions.OnClick].label)
        click(heading)
        assertHidden("First series")
        click("In Progress")
        assertVisible("First series")
    }

    @Test
    fun descendingFitsItsFieldAtNarrowAndWideWidths() {
        for (width in listOf(540, 1430)) {
            withLibrary(EntryData(title = "First series"), width = width, density = Density(1.5f)) {
                val field = nodes().single {
                    it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Descending"
                }
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(field.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
                assertEquals(1, layouts.single().lineCount, "Descending wraps at width $width")
                assertTrue(!field.boundsInRoot.isEmpty)
                assertEquals(textNode("Sort by").boundsInRoot.top, textNode("Sort order").boundsInRoot.top)
            }
        }
    }
}

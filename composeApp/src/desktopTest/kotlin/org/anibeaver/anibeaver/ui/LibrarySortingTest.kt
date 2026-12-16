package org.anibeaver.anibeaver.ui

import androidx.compose.ui.semantics.*
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.Status
import kotlin.test.Test
import kotlin.test.assertEquals

class LibrarySortingTest {
    @Test
    fun ratingDirectionChangesWithinFixedStatusGroups() = withLibrary(
        EntryData(title = "Lower watching", rating = 2f),
        EntryData(title = "Higher watching", rating = 7f),
        EntryData(title = "Lower completed", rating = 3f, status = Status.Completed),
        EntryData(title = "Higher completed", rating = 9f, status = Status.Completed),
        width = 400
    ) {
        assertOrder("In Progress", "Higher watching", "Lower watching", "Higher completed", "Lower completed")
        select("Sort order", "Ascending")
        assertOrder("In Progress", "Lower watching", "Higher watching", "Lower completed", "Higher completed")
        select("Sort order", "Descending")
        assertOrder("In Progress", "Higher watching", "Lower watching", "Higher completed", "Lower completed")
    }

    @Test
    fun ungroupedSortingOrdersAllStatusesTogether() = withLibrary(
        EntryData(title = "Bravo watching", rating = 4f),
        EntryData(title = "Alpha completed", rating = 9f, status = Status.Completed),
        width = 400
    ) {
        click("Collapse All")
        assertHidden("Alpha completed", "Bravo watching")
        val groupToggle = nodes(merged = true).single { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }
        click(groupToggle)
        assertHidden("In Progress", "Collapse All", "Expand All")
        assertOrder("Alpha completed", "Bravo watching")
        select("Sort by", "Title")
        assertOrder("Bravo watching", "Alpha completed")
        select("Sort order", "Ascending")
        assertOrder("Alpha completed", "Bravo watching")

        click(nodes(merged = true).single { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox })
        assertVisible("In Progress", "Expand All")
        assertHidden("Alpha completed", "Bravo watching")
    }

    private fun LibraryScene.select(label: String, option: String) {
        click(label)
        click(option)
    }

    private fun LibraryScene.assertOrder(vararg labels: String) {
        assertVisible(*labels)
        assertEquals(labels.toList(), labels.sortedBy { textNode(it).boundsInRoot.top })
    }
}

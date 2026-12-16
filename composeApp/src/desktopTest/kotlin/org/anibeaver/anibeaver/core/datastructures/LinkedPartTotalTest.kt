package org.anibeaver.anibeaver.core.datastructures

import kotlin.test.Test
import kotlin.test.assertEquals

class LinkedPartTotalTest {
    private val row = Reference("Local note", "0042", progress = 6, total = 14, status = Status.Paused, persistedId = 21)
    private val choice = LinkedPartTotal(row.partLink, row.total, row.progress, 12)

    @Test
    fun staleAndAmbiguousTargetsAreNotUpdated() {
        val snapshots = listOf(
            listOf(row.copy(alId = "42")), // Same numeric ID, different exact link.
            listOf(row.copy(alId = "43")),
            listOf(row.copy(linkRevision = 2)), // Unlink and relink to the same ID.
            listOf(row.copy(editorKey = "replacement")),
            listOf(row.copy(persistedId = 22)),
            listOf(row.copy(total = 17)),
            listOf(row.copy(progress = 13)),
            listOf(row, Reference("Duplicate", "42")),
            listOf(row, Reference("Duplicate draft key", "43", editorKey = row.editorKey)),
            listOf(row, Reference("Duplicate stored ID", "43", persistedId = row.persistedId)),
        )
        for (snapshot in snapshots) assertEquals(snapshot, snapshot.applyLinkedPartTotals(setOf(choice)), "$snapshot")
    }

    @Test
    fun reorderingOrEditingNotesDoesNotRetargetTheChoice() {
        val other = Reference("Other", "43")
        val renamed = row.copy(note = "My updated note")
        val reordered = listOf(other, renamed)
        assertEquals(listOf(other, renamed.copy(total = 12)), reordered.applyLinkedPartTotals(setOf(choice)))
    }
}

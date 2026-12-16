package org.anibeaver.anibeaver.core

import java.nio.file.Files
import java.nio.file.Path
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LegacyArtworkRestoreTest {
    @Test
    fun remoteArtworkFromAnotherInstallationGetsALocalDestination() {
        val directory = Files.createTempDirectory("anibeaver-legacy-art-")
        try {
            val source = "https://example.invalid/cover.png"
            val entry = AnimeEntryEntity(id = 1, coverArtSource = source, coverArtLocalPath = "foreign/cover.png")
            val backup = ExportController.convertToExportData(listOf(entry), emptyMap(), emptyList())
            val restored = backup.materializeArtwork(directory).entries.single()
            assertEquals(source, restored.coverArtSource)
            val destination = Path.of(restored.coverArtLocalPath)
            assertEquals(directory, destination.parent)
            assertFalse(Files.exists(destination))
        } finally {
            Files.deleteIfExists(directory)
        }
    }
}

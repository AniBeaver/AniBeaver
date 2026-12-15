package org.anibeaver.anibeaver.ui

import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.vinceglb.filekit.FileKit
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class ArtworkCleanupTest {
    @Test
    fun cleanupRetainsCustomArtworkReferencedOnlyByALegacyBackup() = runBlocking {
        val root = Files.createTempDirectory("anibeaver-artwork-cleanup-")
        val previousAppId = runCatching { FileKit.appId }.getOrNull()
        try {
            FileKit.init("AniBeaver-ArtworkCleanupTest", root.toFile(), root.toFile())
            val image = Files.createDirectory(root.resolve("images")).resolve("legacy.png")
            val bytes = byteArrayOf(1, 2, 3)
            Files.write(image, bytes)
            // A manual export can be stored anywhere; this one lives outside the rotating backup folder.
            val backup = ExportController.convertToExportData(
                listOf(AnimeEntryEntity(id = 1, animeName = "Archived", coverArtSource = "custom", coverArtLocalPath = image.toString())),
                emptyMap(), emptyList(),
            ).copy(version = 1)
            Files.writeString(root.resolve("archived-manual-export.json"), ExportController.exportToJson(backup))
            startKoin { modules(module { single<RoomDatabase.Builder<AppDatabase>> { Room.inMemoryDatabaseBuilder<AppDatabase>() } }) }
            try {
                val model = AnimeViewModel()
                assertTrue(model.animeDao.getAll().isEmpty())
                model.cleanUpUnusedArtwork()
                assertTrue(Files.isRegularFile(image), "A legacy export still needs the original artwork")
                assertContentEquals(bytes, Files.readAllBytes(image))
            } finally {
                stopKoin()
            }
        } finally {
            FileKit.init(previousAppId ?: "AniBeaver-DesktopTest")
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
        }
    }
}

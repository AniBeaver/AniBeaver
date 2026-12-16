package org.anibeaver.anibeaver.core

import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PeriodicBackupTest {
    @Test
    fun automaticBackupsDeduplicateAndRotateWithoutRemovingRecovery() = runBlocking {
        val root = Files.createTempDirectory("anibeaver-periodic-")
        val previousAppId = runCatching { FileKit.appId }.getOrNull()
        try {
            FileKit.init("AniBeaver-PeriodicBackupTest", root.toFile(), root.toFile())
            val backups = root.resolve("backups")
            val recovery = Files.createDirectories(backups.resolve("recovery")).resolve("recovery_old.json")
            Files.writeString(recovery, "keep")
            val limit = SettingsController.getMaxBackupsToKeep().coerceAtLeast(1)
            for (i in 0 until limit) Files.writeString(backups.resolve("backup_000$i.json"), "old")

            suspend fun backup(title: String) = ExportController.autoBackupIfNeeded(
                listOf(AnimeEntryEntity(id = 1, animeName = title)), emptyMap(), emptyList(),
            )
            fun periodicFiles(): List<Path> = Files.list(backups).use { files ->
                files.filter { it.fileName.toString().startsWith("backup_") }.sorted().toList()
            }

            backup("First")
            val firstSet = periodicFiles()
            assertEquals(limit, firstSet.size)
            assertFalse(backups.resolve("backup_0000.json") in firstSet)
            assertEquals("First", ExportController.importFromJson(firstSet.last().readText()).entries.single().title)
            backup("First")
            assertEquals(firstSet, periodicFiles())
            backup("Updated")
            val secondSet = periodicFiles()
            assertEquals(limit, secondSet.size)
            assertEquals("Updated", ExportController.importFromJson((secondSet - firstSet.toSet()).single().readText()).entries.single().title)
            assertEquals("keep", recovery.readText())
        } finally {
            FileKit.init(previousAppId ?: "AniBeaver-DesktopTest")
            Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
        }
    }
}
package org.anibeaver.anibeaver.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsPersistenceTest {
    @Test
    fun invalidLegacyBackupSettingsAreBoundedWithoutDiscardingOtherPreferences() = runBlocking {
        val root = Files.createTempDirectory("anibeaver-settings-")
        val store = SettingsStore { root.toFile() }
        try {
            Files.writeString(root.resolve("settings.json"),
                """{"backupIntervalMinutes":0,"maxBackupsToKeep":2147483647,"useTiers":true,"ratingAliases":{"10":"Perfect"}}""")
            store.loadSettings()
            assertEquals(1, store.settings.backupIntervalMinutes)
            assertEquals(100, store.settings.maxBackupsToKeep)
            assertTrue(store.settings.useTiers)
            assertEquals("Perfect", store.settings.ratingAliases[10])
        } finally {
            store.shutdown()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun acceptedEditsAreMergedInOrderAndDrainedBeforeReopen() = runBlocking {
        val root = Files.createTempDirectory("anibeaver-settings-")
        val store = SettingsStore { root.toFile() }
        var reopened: SettingsStore? = null
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CountDownLatch(1)
        try {
            store.loadSettings()
            val first = store.updateSettings {
                firstStarted.complete(Unit)
                check(releaseFirst.await(5, TimeUnit.SECONDS))
                it.copy(useTiers = true, backupIntervalMinutes = 30)
            }
            withTimeout(5_000) { firstStarted.await() }
            val second = store.updateSettings { it.copy(backupIntervalMinutes = 60) }
            val third = store.updateSettings { it.copy(ratingAliases = mapOf(10 to "Perfect")) }
            assertEquals(Settings(), store.settings)
            releaseFirst.countDown()
            store.shutdown()
            listOf(first, second, third).forEach { assertTrue(it.await().isSuccess) }
            assertTrue(store.updateSettings { it.copy(useTiers = false) }.await().isFailure)
            val loaded = SettingsStore { root.toFile() }.also { reopened = it }
            loaded.loadSettings()
            assertEquals(Settings(backupIntervalMinutes = 60, useTiers = true, ratingAliases = mapOf(10 to "Perfect")), loaded.settings)
            assertEquals(setOf("settings.json", "defaultSettings.json"), root.toFile().list()!!.toSet())
        } finally {
            releaseFirst.countDown()
            store.shutdown()
            reopened?.shutdown()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun failedResetDoesNotReplaceTheActiveSettings() = runBlocking {
        val root = Files.createTempDirectory("anibeaver-settings-")
        val store = SettingsStore { root.toFile() }
        try {
            val file = Files.writeString(root.resolve("settings.json"), """{"backupIntervalMinutes":42}""")
            store.loadSettings()
            assertEquals(42, store.settings.backupIntervalMinutes)
            val saved = Files.move(file, root.resolve("saved.json"))
            Files.createDirectory(file)
            val attempt = runCatching { store.resetToDefaults() }
            assertEquals(42, store.settings.backupIntervalMinutes)
            assertTrue(attempt.isFailure)
            assertTrue(Files.isDirectory(file), "A failed publication must not delete the destination")
            assertEquals(setOf("settings.json", "defaultSettings.json", "saved.json"), root.toFile().list()!!.toSet())
            Files.delete(file)
            Files.move(saved, file)
            store.resetToDefaults()
            store.loadSettings()
            assertEquals(Settings(), store.settings)
        } finally {
            store.shutdown()
            root.toFile().deleteRecursively()
        }
    }
}

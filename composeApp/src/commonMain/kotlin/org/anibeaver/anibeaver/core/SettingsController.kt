package org.anibeaver.anibeaver.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.atomicMove
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

internal val BACKUP_INTERVAL_MINUTES = 1..1440
internal val BACKUP_RETENTION = 1..100

// Centralized tier labels used in settings UI and as default aliases
val DEFAULT_TIER_LABELS = mapOf(
    10 to "10",
    9 to "9.0-9.9",
    8 to "8.0-8.9",
    7 to "7.0-7.9",
    6 to "6.0-6.9",
    5 to "5.0-5.9",
    4 to "4.0-4.9",
    3 to "3.0-3.9",
    2 to "2.0-2.9",
    1 to "1.0-1.9",
    0 to "0.1-0.9",
    -1 to "No rating"
)

@Serializable
data class Settings(
    val backupIntervalMinutes: Int = 8,
    val maxBackupsToKeep: Int = 6,
    val useTiers: Boolean = false,
    val ratingColors: Map<Int, String> = mapOf(
        10 to "ffff00",
        9 to "e6bb00",
        8 to "99ff33",
        7 to "3bdb3b",
        6 to "069c06",
        5 to "008B8B",
        4 to "4682B4",
        3 to "4169E1",
        2 to "1E90FF",
        1 to "87CEEB",
        0 to "660066",
        -1 to "FFFFFF"
    ),
    val ratingAliases: Map<Int, String> = emptyMap()
)

object SettingsController {
    internal val store = SettingsStore { File(FileKit.filesDir.path, "settings") }
    val settings: Settings get() = store.settings

    suspend fun loadSettings() = store.loadSettings()

    internal fun updateSettings(change: (Settings) -> Settings): Deferred<Result<Unit>> = store.updateSettings(change)

    suspend fun resetToDefaults() = store.resetToDefaults()

    suspend fun shutdown() = store.shutdown()

    fun getMaxBackupsToKeep(): Int = settings.maxBackupsToKeep
}

internal class SettingsStore(private val settingsDir: () -> File) {
    private val requests = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val writer = CoroutineScope(Dispatchers.IO).launch {
        for (request in requests) request()
    }
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private var committedSettings by mutableStateOf(Settings())
    val settings: Settings get() = committedSettings

    private fun publish(value: Settings) {
        // Notify snapshotFlow even when no active composition is observing settings.
        Snapshot.withMutableSnapshot { committedSettings = value }
    }

    // Enqueue synchronously: submission order must not depend on IO worker scheduling.
    private fun submit(operation: suspend () -> Unit): Deferred<Result<Unit>> {
        val done = CompletableDeferred<Result<Unit>>()
        val request: suspend () -> Unit = {
            try {
                operation()
                done.complete(Result.success(Unit))
            } catch (e: CancellationException) {
                done.cancel(e)
            } catch (e: Exception) {
                // The settings screen may no longer be present when a queued write fails.
                System.err.println("Settings operation failed: ${e.message}")
                done.complete(Result.failure(e))
            }
        }
        if (requests.trySend(request).isFailure) {
            done.complete(Result.failure(IllegalStateException("Settings storage is closed.")))
        }
        return done
    }

    suspend fun loadSettings() = submit {
        val directory = settingsDir()
        val file = File(directory, "settings.json")
        val defaults = Settings()
        if (file.exists()) {
            val loaded = json.decodeFromString<Settings>(file.readText())
            publish(loaded.copy(ratingColors = defaults.ratingColors + loaded.ratingColors).validated())
        } else {
            writeAtomically(file, defaults)
            publish(defaults)
        }
        val defaultFile = File(directory, "defaultSettings.json")
        if (!defaultFile.exists()) {
            try {
                writeAtomically(defaultFile, defaults)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("Could not write the reference copy of default settings: ${e.message}")
            }
        }
    }.await().getOrThrow()

    fun updateSettings(change: (Settings) -> Settings): Deferred<Result<Unit>> = submit {
        val candidate = change(settings).validated()
        writeAtomically(File(settingsDir(), "settings.json"), candidate)
        publish(candidate)
    }

    suspend fun resetToDefaults() = updateSettings { Settings() }.await().getOrThrow()

    suspend fun shutdown() {
        requests.close()
        writer.join()
    }

    private fun Settings.validated() = copy(
        backupIntervalMinutes = backupIntervalMinutes.coerceIn(BACKUP_INTERVAL_MINUTES),
        maxBackupsToKeep = maxBackupsToKeep.coerceIn(BACKUP_RETENTION),
        ratingColors = ratingColors.toMap(),
        ratingAliases = ratingAliases.toMap(),
    )

    private suspend fun writeAtomically(file: File, value: Settings) {
        val directory = checkNotNull(file.parentFile)
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) {
            "Could not create the settings directory: $directory"
        }
        val temporary = File.createTempFile(".settings-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(json.encodeToString(Settings.serializer(), value).encodeToByteArray())
                output.fd.sync()
            }
            // Both paths are app-private local files, never document-provider URIs.
            PlatformFile(temporary.path).atomicMove(PlatformFile(file.path))
        } finally {
            temporary.delete()
        }
    }
}

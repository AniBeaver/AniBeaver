package org.anibeaver.anibeaver.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.vinceglb.filekit.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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
    private val filesDir = FileKit.filesDir
    private val settingsDir = filesDir / "settings"
    private val settingsFile = settingsDir / "settings.json"
    private val defaultSettingsFile = settingsDir / "defaultSettings.json"

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    var settings by mutableStateOf(Settings())
        private set

    private fun createSettingsDir() {
        FileController.createDirectory(settingsDir)
    }

    suspend fun writeDefaultSettingsFile() {
        try {
            createSettingsDir()
            val defaultSettings = Settings()
            val jsonString = json.encodeToString(Settings.serializer(), defaultSettings)
            defaultSettingsFile.write(jsonString.toByteArray())
            println("[SettingsController] Default settings file written successfully")
        } catch (e: Exception) {
            println("[SettingsController] Failed to write default settings file: ${e.message}")
            e.printStackTrace()
        }
    }

    suspend fun loadSettings() {
        try {
            // Ensure default settings file exists
            if (!defaultSettingsFile.exists()) {
                writeDefaultSettingsFile()
            }

            if (!settingsFile.exists()) {
                // Create default settings file
                saveSettings()
                return
            }

            val jsonString = settingsFile.readBytes().decodeToString()
            val loadedSettings = json.decodeFromString(Settings.serializer(), jsonString)

            val defaultRatingColors = Settings().ratingColors
            val mergedRatingColors = defaultRatingColors + loadedSettings.ratingColors

            val defaultRatingAliases = Settings().ratingAliases
            val mergedRatingAliases = defaultRatingAliases + loadedSettings.ratingAliases

            settings = loadedSettings.copy(
                ratingColors = mergedRatingColors,
                ratingAliases = mergedRatingAliases
            )
            println("[SettingsController] Settings loaded successfully")
        } catch (e: Exception) {
            println("[SettingsController] Failed to load settings: ${e.message}")
            e.printStackTrace()
        }
    }

    suspend fun saveSettings() {
        try {
            createSettingsDir()
            val jsonString = json.encodeToString(Settings.serializer(), settings)
            settingsFile.write(jsonString.toByteArray())
            println("[SettingsController] Settings saved successfully")
        } catch (e: Exception) {
            println("[SettingsController] Failed to save settings: ${e.message}")
            e.printStackTrace()
        }
    }

    fun updateSettings(newSettings: Settings) {
        settings = newSettings
        CoroutineScope(Dispatchers.IO).launch {
            saveSettings()
        }
    }

    suspend fun resetToDefaults() {
        settings = Settings()
        saveSettings()
        println("[SettingsController] Settings reset to defaults")
    }

    fun getBackupIntervalMinutes(): Int = settings.backupIntervalMinutes
    fun getMaxBackupsToKeep(): Int = settings.maxBackupsToKeep
    fun getRatingColor(rating: Int): String? = settings.ratingColors[rating]
}


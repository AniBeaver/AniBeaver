package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.*
import org.anibeaver.anibeaver.ui.components.ColorPicker
import org.anibeaver.anibeaver.ui.components.basic.IntPicker
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.components.showConfirmation
import org.anibeaver.anibeaver.ui.modals.WatchlistPreviewDialog
import org.anibeaver.anibeaver.ui.modals.AniListLibraryDialog
import org.anibeaver.anibeaver.ui.theme.Typography

@Composable
fun SettingsScreen(
    viewModel: AnimeViewModel
) {
    val coroutineScope = rememberCoroutineScope()
    val currentSettings = SettingsController.settings
    var showWatchlistPreview by remember { mutableStateOf(false) }
    var showAniListLibrary by remember { mutableStateOf(false) }
    if (showWatchlistPreview) WatchlistPreviewDialog { showWatchlistPreview = false }
    if (showAniListLibrary) AniListLibraryDialog(viewModel) { showAniListLibrary = false }

    var backupInterval by remember { mutableStateOf(currentSettings.backupIntervalMinutes) }
    var maxBackups by remember { mutableStateOf(currentSettings.maxBackupsToKeep) }
    var useTiers by remember { mutableStateOf(currentSettings.useTiers) }
    var ratingColors by remember { mutableStateOf(currentSettings.ratingColors) }
    var ratingAliases by remember { mutableStateOf(currentSettings.ratingAliases) }

    LaunchedEffect(currentSettings) {
        backupInterval = currentSettings.backupIntervalMinutes
        maxBackups = currentSettings.maxBackupsToKeep
        useTiers = currentSettings.useTiers
        ratingColors = currentSettings.ratingColors
        ratingAliases = currentSettings.ratingAliases
    }

    fun updateSettings() {
        SettingsController.updateSettings(
            Settings(
                backupIntervalMinutes = backupInterval,
                maxBackupsToKeep = maxBackups,
                useTiers = useTiers,
                ratingColors = ratingColors,
                ratingAliases = ratingAliases
            )
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = Typography.headlineLarge)
        SettingsActions {
            if (System.getenv("ANIBEAVER_ENABLE_ANILIST_SYNC") == "1") {
                OutlinedButton(onClick = { showAniListLibrary = true }) { Text("AniList library") }
            }
            TextButton(onClick = { showWatchlistPreview = true }) { Text("Try AniList sync preview") }
        }

        SettingsSection("Library") {
            SettingsActions {
                Button(onClick = {
                    coroutineScope.launch {
                        val filePath = try {
                            viewModel.exportEntries()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            showAlert("Export failed: ${e.message ?: "Unknown error"}")
                            return@launch
                        }
                        if (filePath != null) {
                            showConfirmation(
                                message = "Entries exported successfully!\n\nFile: $filePath\n\nOpen containing folder?",
                                onAccept = {
                                    FileController.openFileInExplorer(filePath)
                                },
                                acceptText = "Open Folder",
                                cancelText = "Close"
                            )
                        } else {
                            showAlert("Export cancelled or failed.")
                        }
                    }
                }) {
                    Text("Export Entries")
                }

                Button(onClick = {
                    showConfirmation(
                        message = "Import will replace all entries and may overwrite tags with matching IDs. Continue?",
                        acceptText = "Choose Backup",
                        cancelText = "Cancel",
                        onAccept = {
                            coroutineScope.launch {
                                val result = viewModel.importEntries()
                                if (result.isSuccess) {
                                    showAlert("Entries imported successfully!")
                                } else {
                                    showAlert("Failed to import entries.\n\n${result.exceptionOrNull()?.message ?: "Unknown error"}")
                                }
                            }
                        }
                    )
                }) {
                    Text("Import Entries")
                }
            }
        }

        SettingsSection("Backups") {
            SettingsActions {
                IntPicker(
                    value = backupInterval,
                    onValueChange = {
                        backupInterval = it
                        updateSettings()
                    },
                    onIncrement = {
                        backupInterval = (backupInterval + 1).coerceAtMost(1440)
                        updateSettings()
                    },
                    onDecrement = {
                        backupInterval = (backupInterval - 1).coerceAtLeast(1)
                        updateSettings()
                    },
                    label = "Interval (minutes)",
                    min = 1,
                    max = 1440,
                    modifier = Modifier.width(200.dp)
                )

                IntPicker(
                    value = maxBackups,
                    onValueChange = {
                        maxBackups = it
                        updateSettings()
                    },
                    onIncrement = {
                        maxBackups = (maxBackups + 1).coerceAtMost(100)
                        updateSettings()
                    },
                    onDecrement = {
                        maxBackups = (maxBackups - 1).coerceAtLeast(1)
                        updateSettings()
                    },
                    label = "Backups to keep",
                    min = 1,
                    max = 100,
                    modifier = Modifier.width(200.dp)
                )

                Button(onClick = {
                    coroutineScope.launch {
                        try {
                            viewModel.createBackup()
                            showAlert("Backup created successfully!")
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            showAlert("Backup failed: ${e.message ?: "Unknown error"}")
                        }
                    }
                }) {
                    Text("Create Backup Now")
                }
            }
        }

        SettingsSection {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text("Rating Colors", style = Typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useTiers, onCheckedChange = {
                        useTiers = it
                        updateSettings()
                    })
                    Text("Use tiers")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DEFAULT_TIER_LABELS.keys.chunked(6).forEach { ratings ->
                    Column(
                        modifier = Modifier.width(if (useTiers) 336.dp else 216.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ratings.forEach { rating ->
                            RatingPreference(
                                label = DEFAULT_TIER_LABELS.getValue(rating),
                                hex = "#${ratingColors[rating] ?: "FFFFFF"}",
                                alias = ratingAliases[rating].orEmpty().takeIf { useTiers },
                                onColorChange = { hex ->
                                    ratingColors = ratingColors + (rating to hex.removePrefix("#"))
                                    updateSettings()
                                },
                                onAliasChange = { alias ->
                                    ratingAliases = ratingAliases + (rating to alias)
                                    updateSettings()
                                }
                            )
                        }
                    }
                }
            }
        }

        SettingsSection("Maintenance") {
            SettingsActions {
                Button(onClick = {
                    if (viewModel.entryController.entries.isEmpty()) {
                        showAlert("No entries to delete.")
                    } else {
                        showConfirmation(
                            message = "Delete ALL entries? Cannot be undone!",
                            onAccept = {
                                showConfirmation(
                                    message = "FINAL WARNING! All entries will be deleted!",
                                    onAccept = {
                                        viewModel.deleteAllEntries()
                                        showAlert("All entries deleted.")
                                    }
                                )
                            }
                        )
                    }
                }) {
                    Text("Delete All Entries")
                }


                Button(onClick = {
                    coroutineScope.launch {
                        viewModel.cleanUpUnusedArtwork()
                        showAlert("Cleaned up unused images!")
                    }
                }) {
                    Text("Clean Up Images")
                }


                Button(onClick = {
                    val appDataPath = FileController.getAppDataDirectory()
                    FileController.openFolderInExplorer(appDataPath)
                }) {
                    Text("Open Data Folder")
                }

                Button(onClick = {
                    showConfirmation(
                        message = "Reset all settings to default values?\n\nThis cannot be undone!",
                        onAccept = {
                            coroutineScope.launch {
                                SettingsController.resetToDefaults()
                                backupInterval = SettingsController.settings.backupIntervalMinutes
                                maxBackups = SettingsController.settings.maxBackupsToKeep
                                useTiers = SettingsController.settings.useTiers
                                ratingColors = SettingsController.settings.ratingColors
                                ratingAliases = SettingsController.settings.ratingAliases
                                showAlert("Settings reset to defaults!")
                            }
                        }
                    )
                }) {
                    Text("Reset Settings")
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, style = Typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SettingsActions(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun RatingPreference(
    label: String,
    hex: String,
    alias: String?,
    onColorChange: (String) -> Unit,
    onAliasChange: (String) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.widthIn(min = 76.dp))
            ColorPicker(hex = hex, onHexChange = onColorChange, modifier = Modifier.width(100.dp))
        }
        if (alias != null) {
            OutlinedTextField(
                value = alias,
                onValueChange = onAliasChange,
                singleLine = true,
                label = { Text("Tier: $label") },
                modifier = Modifier.width(144.dp)
            )
        }
    }
}

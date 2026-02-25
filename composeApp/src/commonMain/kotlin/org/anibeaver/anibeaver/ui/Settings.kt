package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.DEFAULT_TIER_LABELS
import org.anibeaver.anibeaver.core.FileController
import org.anibeaver.anibeaver.core.ImageController
import org.anibeaver.anibeaver.core.Settings
import org.anibeaver.anibeaver.core.SettingsController
import org.anibeaver.anibeaver.ui.components.ColorPicker
import org.anibeaver.anibeaver.ui.components.basic.IntPicker
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.components.showConfirmation
import org.anibeaver.anibeaver.ui.theme.Typography

@Composable
fun SettingsScreen(
    navController: NavHostController,
    viewModel: AnimeViewModel
) {
    val coroutineScope = rememberCoroutineScope()
    val currentSettings = SettingsController.settings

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

    Column(modifier = Modifier.fillMaxSize()) {
        Text("Settings", style = Typography.headlineLarge)

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {


            Button(onClick = {
                coroutineScope.launch {
                    val filePath = viewModel.exportEntries()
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
                if (viewModel.entryController.entries.isEmpty()) {
                    coroutineScope.launch {
                        val result = viewModel.importEntries()
                        if (result.isSuccess) {
                            showAlert("Entries imported successfully!")
                        } else {
                            showAlert("Failed to import entries.\n\n${result.exceptionOrNull()?.message ?: "Unknown error"}")
                        }
                    }
                } else {
                    showConfirmation(
                        message = "This will delete ALL entries and import new ones. Continue?",
                        onAccept = {
                            showConfirmation(
                                message = "Final warning! All entries will be deleted. Continue?",
                                onAccept = {
                                    coroutineScope.launch {
                                        viewModel.deleteAllEntries()
                                        val result = viewModel.importEntries()
                                        if (result.isSuccess) {
                                            showAlert("Entries imported!")
                                        } else {
                                            showAlert("Failed to import.\n\n${result.exceptionOrNull()?.message ?: "Unknown error"}")
                                        }
                                    }
                                }
                            )
                        }
                    )
                }
            }) {
                Text("Import Entries")
            }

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
                ImageController.cleanUpImagesDir()
                showAlert("Cleaned up unused images!")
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
        Spacer(modifier = Modifier.height(8.dp))

        Card {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                    label = "Backup Interval (minutes)",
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
                    label = "Max Backups to Keep",
                    min = 1,
                    max = 100,
                    modifier = Modifier.width(200.dp)
                )

                Button(onClick = {
                    coroutineScope.launch {
                        viewModel.createBackup()
                        showAlert("Backup created successfully!")
                    }
                }) {
                    Text("Create Backup Now")
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Rating Colors
        Card {
            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Rating Colors", style = Typography.titleMedium)
                    Spacer(Modifier.width(16.dp))
                    Checkbox(
                        checked = useTiers,
                        onCheckedChange = {
                            useTiers = it
                            updateSettings()
                        }
                    )
                    Text("Use Tiers!")
                }


                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(10, 9, 8, 7, 6, 5).forEach { rating ->
                            val label = DEFAULT_TIER_LABELS[rating] ?: rating.toString()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.width(if (useTiers) 360.dp else 170.dp)
                            ) {
                                Text(label, modifier = Modifier.width(60.dp))
                                ColorPicker(
                                    hex = "#${ratingColors[rating] ?: "FFFFFF"}",
                                    onHexChange = { newHex ->
                                        val cleanHex = newHex.removePrefix("#")
                                        ratingColors = ratingColors + (rating to cleanHex)
                                        updateSettings()
                                    },
                                    modifier = Modifier.width(100.dp)
                                )
                                if (useTiers) {
                                    val defaultLabel = DEFAULT_TIER_LABELS[rating] ?: rating.toString()
                                    val placeholder = if (defaultLabel == "No rating") defaultLabel else "T$defaultLabel"

                                    OutlinedTextField(
                                        value = ratingAliases[rating] ?: "",
                                        onValueChange = { newAlias ->
                                            ratingAliases = ratingAliases + (rating to newAlias)
                                            updateSettings()
                                        },
                                        singleLine = true,
                                        label = { Text(placeholder) },
                                        modifier = Modifier.width(180.dp)
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(4, 3, 2, 1, 0, -1).forEach { rating ->
                            val label = DEFAULT_TIER_LABELS[rating] ?: rating.toString()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.width(if (useTiers) 360.dp else 170.dp)
                            ) {
                                Text(label, modifier = Modifier.width(60.dp))
                                ColorPicker(
                                    hex = "#${ratingColors[rating] ?: "FFFFFF"}",
                                    onHexChange = { newHex ->
                                        val cleanHex = newHex.removePrefix("#")
                                        ratingColors = ratingColors + (rating to cleanHex)
                                        updateSettings()
                                    },
                                    modifier = Modifier.width(100.dp)
                                )
                                if (useTiers) {
                                    val defaultLabel = DEFAULT_TIER_LABELS[rating] ?: rating.toString()
                                    val placeholder = if (defaultLabel == "No rating") defaultLabel else "T$defaultLabel"

                                    OutlinedTextField(
                                        value = ratingAliases[rating] ?: "",
                                        onValueChange = { newAlias ->
                                            ratingAliases = ratingAliases + (rating to newAlias)
                                            updateSettings()
                                        },
                                        singleLine = true,
                                        label = { Text(placeholder) },
                                        modifier = Modifier.width(180.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}


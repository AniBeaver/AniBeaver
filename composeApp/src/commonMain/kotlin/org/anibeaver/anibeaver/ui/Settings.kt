package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.*
import org.anibeaver.anibeaver.core.imports.MalExportException
import org.anibeaver.anibeaver.core.imports.chooseMalExport
import org.anibeaver.anibeaver.db.MalImportPreview
import org.anibeaver.anibeaver.db.RecoveryBackupFailedException
import org.anibeaver.anibeaver.db.RestoreRolledBackException
import org.anibeaver.anibeaver.ui.components.ColorPicker
import org.anibeaver.anibeaver.ui.components.basic.IntPicker
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.components.showConfirmation
import org.anibeaver.anibeaver.ui.modals.WatchlistPreviewDialog
import org.anibeaver.anibeaver.ui.modals.AniListLibraryDialog
import org.anibeaver.anibeaver.ui.modals.MalImportDialog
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

    var restorePreview by remember { mutableStateOf<LibraryRestorePreview?>(null) }
    var inspectingRestore by remember { mutableStateOf(false) }
    var malPreview by remember { mutableStateOf<MalImportPreview?>(null) }
    var inspectingMal by remember { mutableStateOf(false) }
    val canChooseImport = !inspectingRestore && restorePreview == null && !inspectingMal && malPreview == null
    malPreview?.let { preview ->
        MalImportDialog(preview, onDismiss = { malPreview = null }, apply = viewModel::applyMalFile)
    }
    val recoveryUnavailableReason = ExportController.recoveryUnavailableReason
    restorePreview?.let { preview ->
        LibraryRestoreFlow(
            summary = preview.summary,
            recoveryUnavailableReason = recoveryUnavailableReason,
            onDismiss = { restorePreview = null },
            apply = { recovery -> viewModel.applyLibraryRestore(preview, recovery) },
            onRestored = { path ->
                restorePreview = null
                if (path == null) showAlert("Library restored.")
                else showConfirmation(
                    message = "Library restored.\n\nRecovery backup: $path",
                    acceptText = "Open Folder",
                    cancelText = "Close",
                    onAccept = { FileController.openFileInExplorer(path) },
                )
            },
            onRestoreError = { error ->
                restorePreview = null
                showAlert("Restore failed.\n\n${error.message ?: "Unknown error"}")
            },
        )
    }

    var backupInterval by remember { mutableStateOf(currentSettings.backupIntervalMinutes) }
    var maxBackups by remember { mutableStateOf(currentSettings.maxBackupsToKeep) }
    var useTiers by remember { mutableStateOf(currentSettings.useTiers) }
    var ratingColors by remember { mutableStateOf(currentSettings.ratingColors) }
    var ratingAliases by remember { mutableStateOf(currentSettings.ratingAliases) }
    var pendingSettingsWrites by remember { mutableIntStateOf(0) }

    LaunchedEffect(currentSettings, pendingSettingsWrites) {
        if (pendingSettingsWrites != 0) return@LaunchedEffect
        backupInterval = currentSettings.backupIntervalMinutes
        maxBackups = currentSettings.maxBackupsToKeep
        useTiers = currentSettings.useTiers
        ratingColors = currentSettings.ratingColors
        ratingAliases = currentSettings.ratingAliases
    }

    fun updateSettings(change: (Settings) -> Settings) {
        val write = SettingsController.updateSettings(change)
        pendingSettingsWrites++
        coroutineScope.launch {
            try {
                write.await().onFailure { showAlert("Settings could not be saved: ${it.message ?: "Unknown error"}") }
            } finally {
                pendingSettingsWrites--
            }
        }
    }

    fun changeBackupInterval(value: Int) {
        val minutes = value.coerceIn(BACKUP_INTERVAL_MINUTES)
        backupInterval = minutes
        updateSettings { it.copy(backupIntervalMinutes = minutes) }
    }

    fun changeBackupRetention(value: Int) {
        val count = value.coerceIn(BACKUP_RETENTION)
        maxBackups = count
        updateSettings { it.copy(maxBackupsToKeep = count) }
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

                Button(enabled = canChooseImport, onClick = {
                    inspectingRestore = true
                    coroutineScope.launch {
                        try {
                            viewModel.inspectLibraryRestore().fold(
                                onSuccess = { restorePreview = it },
                                onFailure = { showAlert("Could not inspect backup.\n\n${it.message ?: "Unknown error"}") },
                            )
                        } finally {
                            inspectingRestore = false
                        }
                    }
                }) {
                    Text("Import Entries")
                }
            }
            Text("Choose a backup to preview a full library replacement. Nothing changes until you confirm.")
            if (recoveryUnavailableReason != null) Text(recoveryUnavailableReason)
            OutlinedButton(enabled = canChooseImport, onClick = {
                if (inspectingRestore || inspectingMal) return@OutlinedButton
                inspectingMal = true
                coroutineScope.launch {
                    try {
                        malPreview = chooseMalExport()?.let { viewModel.previewMalFile(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: MalExportException) {
                        showAlert(e.message ?: "Could not read the MyAnimeList export.")
                    } catch (_: Exception) {
                        showAlert("Could not inspect the MyAnimeList XML file.")
                    } finally {
                        inspectingMal = false
                    }
                }
            }) { Text(if (inspectingMal) "Inspecting XML…" else "Import MyAnimeList XML") }
            Text("Preview anime and manga from a MyAnimeList export and add only missing entries.")
        }

        SettingsSection("Backups") {
            SettingsActions {
                IntPicker(
                    value = backupInterval,
                    onValueChange = ::changeBackupInterval,
                    onIncrement = { changeBackupInterval(backupInterval + 1) },
                    onDecrement = { changeBackupInterval(backupInterval - 1) },
                    label = "Interval (minutes)",
                    min = BACKUP_INTERVAL_MINUTES.first,
                    max = BACKUP_INTERVAL_MINUTES.last,
                    modifier = Modifier.width(200.dp)
                )

                IntPicker(
                    value = maxBackups,
                    onValueChange = ::changeBackupRetention,
                    onIncrement = { changeBackupRetention(maxBackups + 1) },
                    onDecrement = { changeBackupRetention(maxBackups - 1) },
                    label = "Backups to keep",
                    min = BACKUP_RETENTION.first,
                    max = BACKUP_RETENTION.last,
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
                        updateSettings { current -> current.copy(useTiers = it) }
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
                                    val color = rating to hex.removePrefix("#")
                                    ratingColors = ratingColors + color
                                    updateSettings { it.copy(ratingColors = it.ratingColors + color) }
                                },
                                onAliasChange = { alias ->
                                    ratingAliases = ratingAliases + (rating to alias)
                                    updateSettings { it.copy(ratingAliases = it.ratingAliases + (rating to alias)) }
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
                            pendingSettingsWrites++
                            // Enqueue the reset before the next UI event can submit another edit.
                            coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    SettingsController.resetToDefaults()
                                    showAlert("Settings reset to defaults!")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    showAlert("Settings could not be reset: ${e.message ?: "Unknown error"}")
                                } finally {
                                    pendingSettingsWrites--
                                }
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
internal fun LibraryRestoreFlow(
    summary: LibraryRestoreSummary,
    recoveryUnavailableReason: String?,
    onDismiss: () -> Unit,
    apply: suspend (Boolean) -> Result<String?>,
    onRestored: (String?) -> Unit,
    onRestoreError: (Throwable) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var applying by remember { mutableStateOf(false) }
    var safeFailure by remember { mutableStateOf<String?>(null) }
    LibraryRestoreDialog(
        summary = summary,
        applying = applying,
        recoveryUnavailableReason = recoveryUnavailableReason,
        safeFailure = safeFailure,
        onDismiss = onDismiss,
        onConfirm = confirm@{ recovery ->
            if (applying) return@confirm
            applying = true
            safeFailure = null
            scope.launch {
                try {
                    apply(recovery).fold(onRestored) { error ->
                        if (error is RecoveryBackupFailedException || error is RestoreRolledBackException) safeFailure = error.message
                        else onRestoreError(error)
                    }
                } finally {
                    applying = false
                }
            }
        },
    )
}

@Composable
internal fun LibraryRestoreDialog(
    summary: LibraryRestoreSummary,
    applying: Boolean,
    recoveryUnavailableReason: String? = null,
    safeFailure: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (createRecoveryBackup: Boolean) -> Unit,
) {
    var skipRecovery by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!applying) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !applying, dismissOnClickOutside = !applying),
        title = { Text("Restore Library") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (recoveryUnavailableReason != null) Text(recoveryUnavailableReason, color = MaterialTheme.colorScheme.error)
                if (safeFailure != null) Text(safeFailure, color = MaterialTheme.colorScheme.error)
                Text("This replaces all current entries, seasons and references, and tags, including unused tags. It does not merge libraries.")
                Text("Entries: ${summary.entries} (${summary.anime} anime, ${summary.manga} manga)")
                Text("Seasons and references: ${summary.references} · Tags: ${summary.tags}")
                Text("Bundled artwork files: ${summary.bundledArtwork}")
                if (summary.remoteArtworkSlots > 0) {
                    Text("Artwork slots with a remote source but no bundled file: ${summary.remoteArtworkSlots}")
                }
                if (summary.artworkOmittedOnThisPlatform) {
                    Text("Artwork will not be restored on this platform.")
                } else if (summary.legacyArtworkPaths) {
                    Text("This backup has legacy artwork paths. Local files may not be available on this device.")
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = skipRecovery,
                        enabled = !applying,
                        role = Role.Checkbox,
                        onValueChange = { skipRecovery = it },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(checked = skipRecovery, onCheckedChange = null, enabled = !applying)
                    Text("Skip recovery backup")
                }
                if (skipRecovery) Text("No recovery backup will be created.", color = MaterialTheme.colorScheme.error)
                else if (recoveryUnavailableReason == null) Text("A recovery backup will be created first.")
                if (applying) Text("Restoring library…")
            }
        },
        dismissButton = { TextButton(enabled = !applying, onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(
                enabled = !applying && (skipRecovery || recoveryUnavailableReason == null),
                onClick = { onConfirm(!skipRecovery) },
            ) { Text(if (skipRecovery) "Replace Without Backup" else "Replace Library") }
        },
    )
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

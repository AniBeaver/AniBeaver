package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anibeaver.anibeaver.core.FileController
import org.anibeaver.anibeaver.db.libraryDatabaseFolder
import org.anibeaver.anibeaver.ui.components.showAlert

@Composable
internal fun DataFolderAction() {
    val databaseFolder = remember { libraryDatabaseFolder() } ?: return
    val appFilesFolder = remember { FileController.getAppFilesDirectory() }
    val scope = rememberCoroutineScope()
    var showFolders by remember { mutableStateOf(false) }

    fun openFolder(path: String) {
        showFolders = false
        scope.launch {
            try {
                FileController.revealDataFolder(path)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showAlert("Could not open this folder in your file manager:\n\n$path")
            }
        }
    }

    Button(onClick = { showFolders = true }) { Text("Open Data Folder") }
    if (showFolders) {
        AlertDialog(
            onDismissRequest = { showFolders = false },
            title = { Text("AniBeaver Data Folders") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Library database\n$databaseFolder")
                    Text("App files (artwork, backups, and settings)\n$appFilesFolder")
                }
            },
            confirmButton = {
                FlowRow(horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { openFolder(databaseFolder) }) { Text("Open Database Folder") }
                    TextButton(onClick = { openFolder(appFilesFolder) }) { Text("Open App Files Folder") }
                }
            },
            dismissButton = { TextButton(onClick = { showFolders = false }) { Text("Close") } },
        )
    }
}

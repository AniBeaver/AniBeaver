package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.sync.*

@Composable
internal fun WatchlistPreviewDialog(onBack: () -> Unit, onDismiss: () -> Unit) {
    val rows = remember { examplePreview() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AniList sync preview — sample data") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Offline example only. No account is connected and nothing is written.")
                Text("Pull means AniList → AniBeaver. Push (publish) means AniBeaver → AniList.")
                rows.forEach { row ->
                    HorizontalDivider()
                    Text(row.local.label, style = MaterialTheme.typography.titleSmall)
                    if (row.skipped != null) Text("Skipped: ${row.skipped}")
                    row.progress?.let { Text("Progress: ${it.display()}") }
                    row.status?.let { Text("Status: ${it.display()}") }
                }
            }
        },
        dismissButton = { TextButton(onClick = onBack) { Text("Back") } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun FieldPreview<*>.display(): String =
    "Local ${local ?: "unset"} · AniList ${remote ?: "unset"} · ${action.name.lowercase()}"

private fun examplePreview(): List<PartPreview> {
    val first = MediaKey(MediaKind.ANIME, 1)
    val second = MediaKey(MediaKind.ANIME, 2)
    val baseline = listOf(RemotePart(first, 3, "CURRENT"), RemotePart(second, 4, "CURRENT"))
    return previewWatchlist(
        listOf(LocalPart("Linked season 1", first, 5, "CURRENT"), LocalPart("Linked season 2", second, 6, "CURRENT"),
            LocalPart("Manual season", null, 0, "PLANNING")),
        listOf(RemotePart(first, 3, "COMPLETED"), RemotePart(second, 8, "CURRENT")),
        baseline.associateBy { it.key },
    )
}

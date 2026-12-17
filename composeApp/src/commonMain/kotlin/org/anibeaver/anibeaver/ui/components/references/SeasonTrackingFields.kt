package org.anibeaver.anibeaver.ui.components.references

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.Status

@Composable
internal fun SeasonTrackingFields(
    reference: Reference,
    forManga: Boolean,
    enabled: Boolean,
    canEdit: () -> Boolean,
    onChange: ((Reference) -> Reference) -> Unit,
) {
    var choosingStatus by remember(enabled) { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        OptionalCountField(if (forManga) "Read" else "Watched", reference.progress, enabled) { value -> onChange { it.copy(progress = value) } }
        OptionalCountField(if (forManga) "Ch. Total" else "Total", reference.total, enabled) { value -> onChange { it.copy(total = value) } }
        if (!forManga) Box {
            TextButton(onClick = { if (canEdit()) choosingStatus = true }, enabled = enabled) {
                Text(reference.status?.displayName ?: "Set status")
            }
            DropdownMenu(expanded = choosingStatus, onDismissRequest = { choosingStatus = false }) {
                (listOf<Status?>(null) + Status.entries).forEach { status ->
                    DropdownMenuItem(text = { Text(status?.displayName ?: "Unset") }, onClick = {
                        choosingStatus = false
                        onChange { it.copy(status = status) }
                    })
                }
            }
        }
    }
}

@Composable
private fun OptionalCountField(label: String, value: Int?, enabled: Boolean, onChange: (Int?) -> Unit) {
    OutlinedTextField(
        value = value?.toString().orEmpty(),
        enabled = enabled,
        onValueChange = { text ->
            if (text.isEmpty()) onChange(null)
            else if (text.all { it in '0'..'9' }) text.toIntOrNull()?.let(onChange)
        },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.width(104.dp),
    )
}
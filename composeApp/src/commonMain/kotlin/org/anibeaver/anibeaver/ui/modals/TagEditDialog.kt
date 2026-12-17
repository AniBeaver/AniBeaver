package org.anibeaver.anibeaver.ui.modals

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.ui.ManagedTagWriteResult
import org.anibeaver.anibeaver.ui.components.ColorPickerPopup
import org.anibeaver.anibeaver.ui.components.tag_chips.TagColorSwatch
import org.anibeaver.anibeaver.ui.components.tag_chips.categoryLabel
import org.anibeaver.anibeaver.ui.components.tag_chips.usageLabel

private val tagHex = Regex("#?(?:[0-9A-Fa-f]{3}|[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagEditDialog(
    original: Tag,
    tagChanged: Boolean,
    usageCount: Int,
    onDismiss: () -> Unit,
    save: (updated: Tag, complete: (ManagedTagWriteResult) -> Unit) -> Unit,
) {
    // This draft lives above the filtered, virtualized list. Nothing writes until Save.
    var name by remember(original.id) { mutableStateOf(original.name) }
    var color by remember(original.id) { mutableStateOf(original.color) }
    var type by remember(original.id) { mutableStateOf(original.type) }
    var showPicker by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<ManagedTagWriteResult?>(null) }
    val nameFocus = remember { FocusRequester() }
    val proposedName = if (name == original.name) original.name else name.trim()
    val colorValid = color == original.color || tagHex.matches(color.trim())
    val proposedColor = if (color == original.color) original.color else "#${color.trim().removePrefix("#").uppercase()}"
    val proposed = original.copy(name = proposedName, color = proposedColor, type = type)
    val hasConflict = tagChanged || failure == ManagedTagWriteResult.TagChanged
    val canSave = !saving && !hasConflict && proposedName.isNotBlank() && colorValid && proposed != original
    val dismiss = { if (!saving) onDismiss() }

    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 440.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Edit tag", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(nameFocus),
                        label = { Text("Tag name") },
                        enabled = !saving,
                        singleLine = true,
                        isError = name.isBlank(),
                    )
                    LaunchedEffect(Unit) { nameFocus.requestFocus() }
                    OutlinedTextField(
                        value = color,
                        onValueChange = { color = it },
                        label = { Text("Hex color") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !saving,
                        singleLine = true,
                        isError = !colorValid,
                        supportingText = if (!colorValid) {{ Text("Enter 3, 6, or 8 hex digits.") }} else null,
                    )
                    TextButton(onClick = { showPicker = true }, enabled = !saving) {
                        TagColorSwatch(if (colorValid) color.trim() else original.color)
                        Spacer(Modifier.width(8.dp))
                        Text("Choose color")
                    }
                    Text("Category", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
                        TagType.entries.forEach { option ->
                            FilterChip(
                                selected = type == option,
                                enabled = !saving,
                                onClick = { type = option },
                                label = { Text(option.categoryLabel, softWrap = false) },
                            )
                        }
                    }
                    if (type != original.type && usageCount > 0) {
                        Text("Changing the category keeps this tag on ${usageLabel(usageCount)}.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!saving && (hasConflict || failure != null)) {
                        Text(
                            if (hasConflict) "This tag changed. Cancel and open it again before saving."
                            else "The tag wasn’t saved. Your changes are still here; try again.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = dismiss, enabled = !saving) { Text("Cancel", softWrap = false) }
                    Button(
                        enabled = canSave,
                        onClick = {
                            if (canSave && !saving) {
                                saving = true
                                failure = null
                                save(proposed) { result ->
                                    if (result == ManagedTagWriteResult.Applied) onDismiss()
                                    else { failure = result; saving = false }
                                }
                            }
                        },
                    ) { Text(if (saving) "Saving…" else "Save changes", softWrap = false) }
                }
            }
        }
    }
    if (showPicker) {
        ColorPickerPopup(
            show = true,
            initialColor = if (colorValid) color.trim() else original.color,
            onDismiss = { showPicker = false },
            onConfirm = { color = it; showPicker = false },
        )
    }
}

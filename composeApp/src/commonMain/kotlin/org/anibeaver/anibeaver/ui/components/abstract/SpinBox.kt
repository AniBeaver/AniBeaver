package org.anibeaver.anibeaver.ui.components.abstract

import UpDownButtons
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp

@Composable
fun SpinBox(
    value: String,
    onValueChange: (String) -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    modifier: Modifier = Modifier,
    filter: (String) -> String = { it },
    maxLength: Int = Int.MAX_VALUE,
    label: String = "",
    highlightIfEmpty: Boolean = false,
    onInputBlur: (() -> Unit)? = null,
    enabled: Boolean = true,
    canEdit: () -> Boolean = { enabled },
) {
    val shouldHighlight = highlightIfEmpty && value.isEmpty()

    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        OutlinedTextField(
            value = value,
            enabled = enabled,
            onValueChange = {
                if (!canEdit()) return@OutlinedTextField
                var filtered = filter(it)
                if (filtered.length > maxLength) filtered = filtered.take(maxLength)
                onValueChange(filtered)
            },
            singleLine = true,
            modifier = Modifier
                .weight(1f)
                .widthIn(min = 48.dp, max = 72.dp)
                .then(if (onInputBlur == null) Modifier else Modifier.onFocusChanged { if (!it.isFocused) onInputBlur() }),
            label = if (label.isNotEmpty()) {
                { Text(label) }
            } else null,
            colors = if (shouldHighlight) {
                OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = MaterialTheme.colorScheme.primary,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                    focusedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                )
            } else {
                OutlinedTextFieldDefaults.colors()
            }
        )
        UpDownButtons(
            onIncrement = if (enabled) ({ if (canEdit()) onIncrement() }) else null,
            onDecrement = if (enabled) ({ if (canEdit()) onDecrement() }) else null,
        )
    }
}

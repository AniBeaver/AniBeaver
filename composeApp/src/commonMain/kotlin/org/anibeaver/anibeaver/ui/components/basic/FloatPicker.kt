package org.anibeaver.anibeaver.ui.components.basic

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import org.anibeaver.anibeaver.ui.components.abstract.SpinBox

@Composable
fun FloatPicker(
    value: Float?,
    onValueChange: (Float?) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    highlightIfEmpty: Boolean = false,
    enabled: Boolean = true,
    canEdit: () -> Boolean = { enabled },
) {
    var textValue by remember { mutableStateOf(value?.toString() ?: "") }

    LaunchedEffect(value) {
        if (value != textValue.toFloatOrNull()) {
            textValue = value?.toString() ?: ""
        }
    }

    SpinBox(
        value = textValue,
        onValueChange = { filtered ->
            textValue = filtered
            onValueChange(filtered.toFloatOrNull())
        },
        onIncrement = {
            val newValue = if (value == null) 8.0f else value + 0.5f
            textValue = newValue.toString()
            onValueChange(newValue)
        },
        onDecrement = {
            val newValue = if (value == null) 8.0f else (value - 0.5f).coerceAtLeast(0f)
            textValue = newValue.toString()
            onValueChange(newValue)
        },
        modifier = modifier,
        filter = { input ->
            input.filterIndexed { idx, c ->
                c.isDigit() || (c == '.' && !input.take(idx).contains('.'))
            }
        },
        label = label,
        highlightIfEmpty = highlightIfEmpty,
        enabled = enabled,
        canEdit = canEdit,
    )
}

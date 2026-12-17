package org.anibeaver.anibeaver.ui.components.basic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.anibeaver.anibeaver.ui.components.abstract.SpinBox

@Composable
fun IntPicker(
    value: Int,
    onValueChange: (Int) -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Value",
    min: Int = 0,
    max: Int = Int.MAX_VALUE,
    preserveEmptyInput: Boolean = false,
    onInputBlur: (() -> Unit)? = null,
    enabled: Boolean = true,
    canEdit: () -> Boolean = { enabled },
) {
    var textValue by remember { mutableStateOf(value.toString()) }
    fun parse(text: String): Int? = if (text.isEmpty()) min else text.toIntOrNull()?.takeIf { it in min..max }
    if (preserveEmptyInput) {
        LaunchedEffect(value) {
            if (parse(textValue) != value) textValue = value.toString()
        }
    }
    SpinBox(
        value = if (!preserveEmptyInput || parse(textValue) != value) value.toString() else textValue,
        onValueChange = { filtered ->
            if (preserveEmptyInput) {
                // Keep the draft text while typing; overflow is not an instruction to reset the counter.
                parse(filtered)?.let { parsed ->
                    textValue = filtered
                    onValueChange(parsed)
                }
            } else {
                onValueChange((filtered.toIntOrNull() ?: min).coerceIn(min, max))
            }
        },
        onIncrement = {
            if (preserveEmptyInput) textValue = value.toString()
            onIncrement()
        },
        onDecrement = {
            if (preserveEmptyInput) textValue = value.toString()
            onDecrement()
        },
        modifier = modifier,
        filter = { input -> input.filter { it.isDigit() } },
        maxLength = max.toString().length,
        label = label,
        onInputBlur = onInputBlur,
        enabled = enabled,
        canEdit = canEdit,
    )
}


package org.anibeaver.anibeaver.ui.components.tag_chips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.ui.components.parseHexColor

@Composable
fun TagChipInput(
    tags: List<Int>,
    onTagsChange: (List<Int>) -> Unit,
    tagType: TagType,
    input: String,
    onInputChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Tags",
    onCreateTagClick: ((String) -> Unit)? = null,
    createLabel: String = "Create ${label.lowercase()}",
    fieldModifier: Modifier = Modifier,
) = TagChipInput(tags, onTagsChange, tagType, input, onInputChange, modifier, label,
    onCreateTagClick, createLabel, fieldModifier, enabled = true)

@Composable
internal fun TagChipInput(
    tags: List<Int>,
    onTagsChange: (List<Int>) -> Unit,
    tagType: TagType,
    input: String,
    onInputChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Tags",
    onCreateTagClick: ((String) -> Unit)? = null,
    createLabel: String = "Create ${label.lowercase()}",
    fieldModifier: Modifier = Modifier,
    enabled: Boolean,
    canEdit: () -> Boolean = { enabled },
) {
    var textFieldWidth by remember { mutableStateOf(0) }
    var textFieldHeight by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    Column(modifier) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.widthIn(min = 144.dp).weight(1f)) {
                val query = input.trim()
                val suggestions = if (query.isEmpty()) emptyList() else TagsController.tags
                    .filter { it.type == tagType && it.id !in tags && it.name.contains(query, ignoreCase = true) }
                    .sortedBy { !it.name.startsWith(query, ignoreCase = true) }
                    .take(6)
                var focused by remember { mutableStateOf(false) }
                var dismissed by remember(input) { mutableStateOf(false) }
                var selected by remember(input) { mutableIntStateOf(0) }
                val expanded = enabled && focused && !dismissed && suggestions.isNotEmpty()
                val active = selected.coerceIn(0, (suggestions.size - 1).coerceAtLeast(0))
                val bringFieldIntoView = remember { BringIntoViewRequester() }

                // The caret can be visible in a short dialog while the field outline is clipped.
                LaunchedEffect(focused) {
                    if (focused) bringFieldIntoView.bringIntoView()
                }

                fun accept(index: Int) {
                    if (!canEdit()) return
                    onTagsChange(tags + suggestions[index].id)
                    onInputChange("")
                }

                fun submit(): Boolean {
                    if (!canEdit()) return false
                    if (expanded) {
                        accept(active)
                        return true
                    }
                    val create = onCreateTagClick ?: return false
                    if (query.isEmpty() || dismissed) return false
                    create(query)
                    return true
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { if (canEdit()) onInputChange(it) },
                    enabled = enabled,
                    label = { Text(label) },
                    singleLine = true,
                    minLines = 1,
                    maxLines = 1,
                    modifier = fieldModifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(bringFieldIntoView)
                        .onGloballyPositioned { coordinates ->
                            textFieldWidth = coordinates.size.width
                            textFieldHeight = coordinates.size.height
                        }
                        .onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            if (!canEdit() || event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                                return@onPreviewKeyEvent false
                            }
                            when {
                                event.key == Key.Enter || event.key == Key.NumPadEnter -> submit()
                                event.key == Key.Tab && expanded && !event.isShiftPressed -> { accept(active); true }
                                event.key == Key.DirectionDown && expanded && !event.isShiftPressed -> {
                                    selected = (active + 1) % suggestions.size
                                    true
                                }
                                event.key == Key.DirectionUp && expanded && !event.isShiftPressed -> {
                                    selected = (active + suggestions.size - 1) % suggestions.size
                                    true
                                }
                                event.key == Key.Escape && expanded -> { dismissed = true; true }
                                else -> false
                            }
                        },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                if (expanded) {
                    Popup(
                        alignment = Alignment.TopStart,
                        offset = IntOffset(0, textFieldHeight),
                        onDismissRequest = { dismissed = true }
                    ) {
                        Surface(
                            tonalElevation = 4.dp,
                            shape = MaterialTheme.shapes.medium,
                            color = Color(0xFF181818),
                            modifier = Modifier
                                .width(with(density) { textFieldWidth.toDp() })
                        ) {
                            Column {
                                suggestions.forEachIndexed { index, suggestion ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (index == active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                            .clickable { accept(index) }
                                            .padding(12.dp)
                                    ) {
                                        Text(
                                            suggestion.name,
                                            color = parseHexColor(suggestion.color)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (onCreateTagClick != null) {
                OutlinedButton(
                    onClick = { if (canEdit()) onCreateTagClick(input.trim()) },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text(createLabel)
                }
            }
        }
        if (tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                tags.mapNotNull { id -> TagsController.tags.find { it.id == id && it.type == tagType } }.forEach { tag ->
                    TagChip(
                        label = tag.name,
                        onDelete = { if (canEdit()) onTagsChange(tags - tag.id) },
                        color = parseHexColor(tag.color),
                        enabled = enabled,
                    )
                }
            }
        }

        LaunchedEffect(input) {
            if (!canEdit()) return@LaunchedEffect
            val trimmed = input.trimEnd()
            if (trimmed.endsWith(",") && trimmed.dropLast(1).isNotBlank()) {
                val newTag = trimmed.dropLast(1).trim()
                val matchedTag = TagsController.tags.firstOrNull { it.type == tagType && it.name.equals(newTag, ignoreCase = true) }
                if (matchedTag != null && matchedTag.id !in tags) {
                    onTagsChange(tags + matchedTag.id)
                    onInputChange("")
                }
            }
        }
    }
}

@Composable
fun TagChipInput(
    tags: List<Int>,
    onTagsChange: (List<Int>) -> Unit,
    tagType: TagType,
    input: String,
    onInputChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Tags",
    onCreateTagClick: ((String) -> Unit)? = null,
    createLabel: String = "Create ${label.lowercase()}",
    fieldModifier: Modifier = Modifier,
    surfaceColor: Color? = null
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = surfaceColor ?: Color.Unspecified,
        modifier = modifier
    ) {
        TagChipInput(
            tags = tags,
            onTagsChange = onTagsChange,
            tagType = tagType,
            input = input,
            onInputChange = onInputChange,
            modifier = Modifier.padding(8.dp),
            label = label,
            onCreateTagClick = onCreateTagClick,
            createLabel = createLabel,
            fieldModifier = fieldModifier,
            enabled = true,
        )
    }
}
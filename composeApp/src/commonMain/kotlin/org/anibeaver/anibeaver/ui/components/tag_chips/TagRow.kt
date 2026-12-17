package org.anibeaver.anibeaver.ui.components.tag_chips

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.anibeaver.anibeaver.core.datastructures.Tag
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.ui.components.parseHexColor

internal val TagType.categoryLabel: String
    get() = when (this) {
        TagType.GENRE -> "Genre"
        TagType.STUDIO -> "Studio"
        TagType.AUTHOR -> "Author"
    }

internal fun usageLabel(count: Int) = if (count == 1) "1 entry" else "$count entries"

@Composable
internal fun TagRow(tag: Tag, usageCount: Int, onEdit: () -> Unit, onDelete: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TagColorSwatch(tag.color)
            Column(Modifier.weight(1f)) {
                Text(tag.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${tag.type.categoryLabel} · ${if (usageCount == 0) "Unused" else usageLabel(usageCount)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row {
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit ${tag.name}") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete ${tag.name}") }
            }
        }
    }
}

@Composable
internal fun TagColorSwatch(hex: String) {
    Box(
        Modifier.size(14.dp)
            .background(parseHexColor(hex), CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
    )
}

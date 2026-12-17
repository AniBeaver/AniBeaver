package org.anibeaver.anibeaver.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.anibeaver.anibeaver.core.datastructures.Status

@Composable
fun CardGroup(
    statusId: Int,
    invisible: Boolean,
    onCollapseClicked: (() -> Unit)?,
    cardSpacing: Dp,
    isExpanded: Boolean = true
) {
    if (invisible) return

    Row(
        modifier = Modifier
            .padding(horizontal = cardSpacing)
            .then(if (onCollapseClicked == null) Modifier else Modifier.clickable(
                role = Role.Button,
                onClickLabel = if (isExpanded) "Collapse" else "Expand",
                onClick = onCollapseClicked,
            ))
            .semantics { heading() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onCollapseClicked != null) Text(
            text = if (isExpanded) "▼" else "▶",
            fontSize = 14.sp,
            color = androidx.compose.ui.graphics.Color.Gray,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Text(Status.fromId(statusId).toString(), fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}
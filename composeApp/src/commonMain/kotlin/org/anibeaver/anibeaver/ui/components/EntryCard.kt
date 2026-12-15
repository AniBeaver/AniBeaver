package org.anibeaver.anibeaver.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.coil.AsyncImage
import org.anibeaver.anibeaver.core.DEFAULT_TIER_LABELS
import org.anibeaver.anibeaver.core.ImageController
import org.anibeaver.anibeaver.core.SettingsController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.Art
import org.anibeaver.anibeaver.core.datastructures.Entry
import org.anibeaver.anibeaver.ui.components.tag_chips.TagChip
import kotlin.math.round

@Composable
fun RatingText(
    rating: Float,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 18.sp
) {
    val settings = SettingsController.settings
    val useTiers = settings.useTiers
    val ratingAliases = settings.ratingAliases
    val ratingColors = settings.ratingColors

    val tierKey = when {
        rating >= 10f -> 10
        rating >= 9f -> 9
        rating >= 8f -> 8
        rating >= 7f -> 7
        rating >= 6f -> 6
        rating >= 5f -> 5
        rating >= 4f -> 4
        rating >= 3f -> 3
        rating >= 2f -> 2
        rating >= 1f -> 1
        rating > 0f -> 0
        else -> -1
    }

    val ratingText = if (useTiers) {
        val customAlias = ratingAliases[tierKey]?.takeIf { it.isNotBlank() }
        if (customAlias != null) {
            customAlias
        } else {
            val defaultLabel = DEFAULT_TIER_LABELS[tierKey] ?: "-"
            if (defaultLabel == "No rating") defaultLabel else "T$defaultLabel"
        }
    } else {
        if (rating > 0f) {
            val rounded = (round(rating * 10f) / 10f)
            if (rounded % 1f == 0f) "${rounded.toInt()}.0" else rounded.toString()
        } else "-"
    }

    val ratingColor = parseHexColor(ratingColors[tierKey] ?: "FFFFFF")

    Text(
        if (useTiers) ratingText else "$ratingText★",
        fontSize = fontSize,
        color = ratingColor,
        modifier = modifier
    )
}

@Composable
fun TagChipRow(
    label: String,
    tags: List<org.anibeaver.anibeaver.core.datastructures.Tag>,
    modifier: Modifier = Modifier
) {
    if (tags.isEmpty()) return

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Text(
            "$label: ",
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.85f)
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            tags.forEach { tag ->
                TagChip(
                    label = tag.name,
                    color = parseHexColor(tag.color).copy(alpha = 0.8f),
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
fun BannerBackground(
    art: Art?,
    modifier: Modifier = Modifier,
    alpha: Float = 0.2f
) {
    var bannerFile by remember { mutableStateOf<PlatformFile?>(null) }

    LaunchedEffect(art) {
        bannerFile = art?.let { ImageController.ensureImageExists(it) }
    }

    if (bannerFile == null) return

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val parentHeight = constraints.maxHeight.toFloat()
        val parentWidth = constraints.maxWidth.toFloat()
        val imageAspectRatio = 16f / 9f
        val scaleX = ((parentHeight / parentWidth) * imageAspectRatio).coerceAtLeast(1f)

        AsyncImage(
            file = bannerFile,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    this.alpha = alpha
                    this.scaleX = scaleX
                    this.scaleY = 1f
                }
        )

        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = 0.3f))
        )
    }
}


@Composable
private fun EntryCardCover(art: Art, modifier: Modifier = Modifier) {
    var coverFile by remember { mutableStateOf<PlatformFile?>(null) }
    LaunchedEffect(art) { coverFile = ImageController.ensureImageExists(art) }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val file = coverFile
        if (file == null) {
            Box(Modifier.matchParentSize().background(Color(0xFF1A1A1A)))
        } else {
            AsyncImage(
                file = file,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().blur(16.dp),
            )
            Box(Modifier.matchParentSize().background(Color(0x66000000)))
            AsyncImage(
                file = file,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
fun EntryCard(
    entry: Entry,
    onEdit: () -> Unit = {},
    onDelete: () -> Unit = {},
    forManga: Boolean = false,
    cardWidth: Dp = 380.dp,
    progressActions: (@Composable () -> Unit)? = null,
) {
    val name = entry.entryData.title.toString()
    val description = entry.entryData.description

    val studioTags = entry.entryData.studioIds
        .mapNotNull { id -> TagsController.tags.find { it.id == id } }
    val authorTags = entry.entryData.authorIds
        .mapNotNull { id -> TagsController.tags.find { it.id == id } }
    val genreTags = entry.entryData.genreIds
        .mapNotNull { id -> TagsController.tags.find { it.id == id } }
    val customTags = entry.entryData.tagIds
        .mapNotNull { id -> TagsController.tags.find { it.id == id } }

    Card(shape = RoundedCornerShape(6.dp)) {
        Box(
            modifier = Modifier
                .height(160.dp)
                .width(cardWidth)
        ) {
            BannerBackground(
                art = entry.entryData.bannerArt,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.2f,
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        name,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        fontSize = 18.sp,
                        color = Color.White,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp, top = 4.dp, end = 4.dp)
                    )

                    RatingText(
                        rating = entry.entryData.rating,
                        modifier = Modifier.padding(end = 4.dp, top = 3.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.Top
                ) {
                    Spacer(modifier = Modifier.width(6.dp))

                    EntryCardCover(
                        art = entry.entryData.coverArt,
                        modifier = Modifier
                            .size(width = 62.dp, height = 94.dp)
                            .padding(top = 6.dp),
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    Box(modifier = Modifier.weight(1f)) {
                        val scrollState = rememberScrollState()

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState),
                            verticalArrangement = Arrangement.Top
                        ) {
                            val year = entry.entryData.releaseYear.trim().takeIf { it.isNotEmpty() }
                            val status = entry.entryData.status.toString()
                            val schedule = entry.entryData.releasingEvery.toString()
                            val epsProgress = entry.entryData.episodesProgress
                            val epsTotal = entry.entryData.episodesTotal
                            val rewatches = entry.entryData.rewatches
                            val unitLabel = if (forManga) "chs" else "eps"
                            val rereadLabel = if (forManga) "rereads" else "rewatches"
                            val progressLabel = if (epsTotal == 0) "$epsProgress / ?" else "$epsProgress/$epsTotal"

                            Text(
                                listOfNotNull("$progressLabel $unitLabel (${rewatches}x $rereadLabel)", year, schedule, "[$status]")
                                    .joinToString(" • "),
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )

                            TagChipRow("Genres", genreTags)
                            TagChipRow("Studios", studioTags)
                            TagChipRow("Authors", authorTags)
                            TagChipRow("Tags", customTags)

                            if (description.isNotBlank()) {
                                Text(
                                    description,
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                        }

                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(scrollState),
                            style = ScrollbarStyle(
                                minimalHeight = 16.dp,
                                thickness = 6.dp,
                                shape = RoundedCornerShape(3.dp),
                                hoverDurationMillis = 300,
                                unhoverColor = Color.LightGray.copy(alpha = 0.5f),
                                hoverColor = Color.LightGray.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Button(
                            onClick = onEdit,
                            modifier = Modifier.size(28.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Button(
                            onClick = onDelete,
                            modifier = Modifier.size(28.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
        if (progressActions != null) {
            Box(Modifier.width(cardWidth).padding(horizontal = 10.dp, vertical = 2.dp)) {
                progressActions()
            }
        }
    }
}

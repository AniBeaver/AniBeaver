@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.datastructures.Entry
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.ui.components.EntryCard
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals

class EntryCardProgressTest {
    @Test
    fun unknownEpisodeTotalDisplaysQuestionMark() {
        assertEquals("11 / ? eps (0x rewatches)", progressLabel(EntryType.Anime, total = 0))
    }

    @Test
    fun unknownChapterTotalDisplaysQuestionMark() {
        assertEquals("11 / ? chs (0x rereads)", progressLabel(EntryType.Manga, total = 0))
    }

    @Test
    fun knownTotalStaysNumeric() {
        assertEquals("11/24 eps (0x rewatches)", progressLabel(EntryType.Anime, total = 24))
    }

    private fun progressLabel(type: EntryType, total: Int): String {
        FileKit.init(appId = "AniBeaver-EntryCardProgressTest")
        val entry = Entry(EntryData(title = "Example", episodesProgress = 11, episodesTotal = total, type = type), id = 1)
        val owners = mutableListOf<SemanticsOwner>()
        val scene = CanvasLayersComposeScene(
            size = IntSize(400, 200),
            coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            }
        )
        try {
            Surface.makeRasterN32Premul(400, 200).use { surface ->
                scene.setContent {
                    AniBeaverTheme(darkTheme = true) { EntryCard(entry, forManga = type == EntryType.Manga) }
                }
                repeat(5) { scene.render(surface.canvas.asComposeCanvas(), (it + 1) * 16_000_000L) }
                return owners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                    .single { " • " in it.text }.text.substringBefore(" • ")
            }
        } finally {
            scene.close()
        }
    }
}

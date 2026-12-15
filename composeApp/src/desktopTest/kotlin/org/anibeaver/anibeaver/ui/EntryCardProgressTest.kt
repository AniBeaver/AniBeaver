@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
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
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.core.datastructures.Status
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

    @Test
    fun blankReleaseYearDoesNotLeaveAnEmptyMetadataSegment() {
        val data = EntryData(title = "Example", releaseYear = "   ", episodesProgress = 11, rewatches = 2)
        assertEquals("11 / ? eps (2x rewatches) • Irregular • [In Progress]", metadataLabel(data))
    }

    @Test
    fun populatedMetadataKeepsYearScheduleAndStatus() {
        val data = EntryData(
            title = "Example",
            releaseYear = "2025",
            episodesProgress = 11,
            episodesTotal = 24,
            rewatches = 3,
            type = EntryType.Manga,
            releasingEvery = ReleaseSchedule.Friday,
            status = Status.Completed,
        )
        assertEquals("11/24 chs (3x rereads) • 2025 • Friday • [Completed]", metadataLabel(data))
    }

    @Test
    fun tabSkipsTheReadOnlyCoverAndEnterOpensEdit() {
        var editCount = 0
        renderCard(EntryData(title = "Example"), onEdit = { editCount++ }) { scene, render, nodes ->
            scene.sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyUp))
            render()
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            render()
            val clickTargetCount = nodes().count { it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertEquals(1, editCount, "First Tab should land on Edit, not a dead cover control ($clickTargetCount click targets)")
            assertEquals(2, clickTargetCount, "Only Edit and Delete should be clickable")
        }
    }

    private fun progressLabel(type: EntryType, total: Int): String = metadataLabel(
        EntryData(title = "Example", episodesProgress = 11, episodesTotal = total, type = type)
    ).substringBefore(" • ")

    private fun metadataLabel(data: EntryData): String = renderCard(data) { _, _, nodes ->
        nodes().filter { !it.boundsInRoot.isEmpty }
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .single { " • " in it.text }.text
    }

    private fun <T> renderCard(
        data: EntryData,
        onEdit: () -> Unit = {},
        verify: (ComposeScene, () -> Unit, () -> List<SemanticsNode>) -> T,
    ): T {
        FileKit.init(appId = "AniBeaver-EntryCardProgressTest")
        val entry = Entry(data, id = 1)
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
                    AniBeaverTheme(darkTheme = true) {
                        EntryCard(entry, onEdit = onEdit, forManga = data.type == EntryType.Manga)
                    }
                }
                var frameTime = 0L
                val render = {
                    frameTime += 16_000_000L
                    scene.render(surface.canvas.asComposeCanvas(), frameTime)
                }
                repeat(5) { render() }
                return verify(scene, render) { owners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            }
        } finally {
            scene.close()
        }
    }
}

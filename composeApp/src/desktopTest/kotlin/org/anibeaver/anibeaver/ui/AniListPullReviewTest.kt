@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.sync.*
import org.anibeaver.anibeaver.db.AniListPullSelection
import org.anibeaver.anibeaver.ui.modals.AniListSeasonReview
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import kotlin.test.*

class AniListPullReviewTest {
    @Test
    fun progressAndStatusKeepLocalUntilIndependentlySelectedAndApplied() {
        val season = LinkedAnimeSeason(1, 1, "101", "My show · Season 2", 4, Status.Watching.id)
        val proposal = AniListSeasonPull(season, AniListPullField(4, 0), AniListPullField(Status.Watching, Status.Completed))
        val plan = AniListPullPlan(listOf(proposal), emptySet(), emptySet())
        var applied: List<AniListPullSelection>? = null
        val owners = mutableListOf<SemanticsOwner>()
        val scene = CanvasLayersComposeScene(size = IntSize(300, 435), density = Density(1f, 1.3f), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            })
        val surface = Surface.makeRasterN32Premul(300, 435)
        var time = 0L
        fun render() = repeat(5) {
            time += 16_000_000L
            scene.render(surface.canvas.asComposeCanvas(), time)
        }
        val progressLabel = "${season.label} — Progress conflict: Local 4 · AniList 0"
        val statusLabel = "${season.label} — Status conflict: Local In Progress · AniList Completed"
        fun nodes() = owners.single().getAllSemanticsNodes(mergingEnabled = true)
        fun find(label: String) = nodes().first { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } ||
                label in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }
        try {
            scene.setContent { AniBeaverTheme(darkTheme = true) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AniListSeasonReview(plan, emptyList(), busy = false, onPublish = { _, _ -> error("Unexpected publish") }) { applied = it }
                }
            } }
            render()
            assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                it.text == "Linked season review"
            } }, "Expected one linked season review instead of a separate pull section")
            assertEquals(ToggleableState.Off, find(progressLabel).config[SemanticsProperties.ToggleableState])
            assertEquals(ToggleableState.Off, find(statusLabel).config[SemanticsProperties.ToggleableState])
            assertTrue(find("Apply selected locally").config.contains(SemanticsProperties.Disabled))
            assertTrue(find(progressLabel).config[SemanticsActions.OnClick].action!!.invoke())
            render()
            assertEquals(ToggleableState.On, find(progressLabel).config[SemanticsProperties.ToggleableState])
            assertEquals(ToggleableState.Off, find(statusLabel).config[SemanticsProperties.ToggleableState])
            assertTrue(find(statusLabel).config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(find(progressLabel).config[SemanticsActions.OnClick].action!!.invoke())
            render()
            assertEquals(ToggleableState.Off, find(progressLabel).config[SemanticsProperties.ToggleableState])
            assertEquals(ToggleableState.On, find(statusLabel).config[SemanticsProperties.ToggleableState])
            assertNull(applied)
            val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 1000f))
            repeat(5) { render() }
            val button = find("Apply selected locally")
            assertTrue(button.boundsInRoot.height > 0)
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            assertEquals(listOf(AniListPullSelection(proposal, takeStatus = true)), applied)
        } finally {
            scene.close()
            surface.close()
        }
    }
}

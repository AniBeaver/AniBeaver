@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.imports.parseMalExport
import org.anibeaver.anibeaver.db.MalImportPreview
import org.anibeaver.anibeaver.db.MalImportResult
import org.anibeaver.anibeaver.ui.modals.MalImportDialog
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MalImportDialogTest {
    @Test
    fun previewCanBeCancelledWithoutApplying() = Preview(height = 570).use { dialog ->
        assertTrue("MyAnimeList import preview" in dialog.texts)
        assertTrue("1 ready to add (1 anime, 0 manga)" in dialog.texts)
        assertTrue("Sample" in dialog.texts)
        assertTrue(dialog.applied.isEmpty())
        dialog.click("Cancel")
        assertTrue(dialog.applied.isEmpty())
        assertTrue("Add 1 entry" !in dialog.texts)
    }

    @Test
    fun explicitApplyUsesReviewedPreviewAndShowsChangedLibraryResult() = Preview().use { dialog ->
        dialog.click("Add 1 entry")
        assertEquals(listOf(dialog.preview), dialog.applied)
        assertTrue("Added 0 entries. Existing entries were not changed." in dialog.texts)
        assertTrue("1 skipped because the local library changed after preview." in dialog.texts)
        assertTrue("Add 1 entry" !in dialog.texts)
    }

    @Test
    fun emptyPreviewCannotApply() = Preview(empty = true).use { dialog ->
        assertTrue("No new entries to add." in dialog.texts)
        assertTrue(dialog.texts.none { it.startsWith("Add ") })
        assertTrue(dialog.applied.isEmpty())
    }

    private class Preview(empty: Boolean = false, height: Int = 440) : AutoCloseable {
        private val source = parseMalExport("""<myanimelist><anime><series_animedb_id>9</series_animedb_id>
            <series_title>Sample</series_title><my_watched_episodes>7</my_watched_episodes>
            <my_status>Watching</my_status></anime></myanimelist>""".byteInputStream())
        val preview = MalImportPreview(source, if (empty) emptyList() else source.candidates, if (empty) 1 else 0, 0)
        val applied = mutableListOf<MalImportPreview>()
        private val visible = mutableStateOf(true)
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(440, height), density = Density(1f, 1.3f), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            },
        )
        private val surface = Surface.makeRasterN32Premul(440, height)
        private var time = 0L

        init {
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    if (visible.value) MalImportDialog(preview, onDismiss = { visible.value = false }) {
                        applied += it
                        MalImportResult(emptyList(), 1)
                    }
                }
            }
            render()
        }

        private fun render() { repeat(5) { time += 16_000_000L; scene.render(surface.canvas.asComposeCanvas(), time) } }
        private fun nodes(merged: Boolean) = owners.lastOrNull()?.getAllSemanticsNodes(mergingEnabled = merged).orEmpty()
        private fun SemanticsNode.labels() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        val texts get() = nodes(false).flatMap { it.labels() }

        fun click(text: String) {
            val node = nodes(true).single { text in it.labels() && it.config.contains(SemanticsActions.OnClick) }
            assertTrue(node.boundsInRoot.width > 0 && node.boundsInRoot.height > 0)
            node.config[SemanticsActions.OnClick].action!!.invoke()
            render()
        }

        override fun close() { scene.close(); surface.close() }
    }
}

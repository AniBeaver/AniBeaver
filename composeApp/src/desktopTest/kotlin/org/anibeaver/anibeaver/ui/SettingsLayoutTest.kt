@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.SettingsStore
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.libraryDatabaseFolder
import org.anibeaver.anibeaver.core.DEFAULT_TIER_LABELS
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsLayoutTest {
    @Test
    fun dataFolderLabelFitsWithoutWordBreaks() {
        FileKit.init(appId = "AniBeaver-SettingsLayoutTest")
        startKoin { modules(module { single<RoomDatabase.Builder<AppDatabase>> { Room.inMemoryDatabaseBuilder<AppDatabase>() } }) }
        try {
            for (width in listOf(400, 720, 1120)) checkSettings(width, 1f)
            checkSettings(400, 1.3f)
        } finally {
            stopKoin()
        }
    }

    private fun checkSettings(width: Int, fontScale: Float) {
        // Each scene starts unchecked and owns its writer; writes from one width
        // must not change the next scene's initial state.
        val settingsDir = Files.createTempDirectory("anibeaver-settings-layout").toFile()
        val settingsStore = SettingsStore { settingsDir }
        val owners = mutableListOf<SemanticsOwner>()
        val scene = CanvasLayersComposeScene(size = IntSize(width, 2300), density = Density(1f, fontScale), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            })
        try {
            Surface.makeRasterN32Premul(width, 2300).use { surface ->
                scene.setContent {
                    val model = remember { AnimeViewModel() }
                    AniBeaverTheme(darkTheme = true) {
                        Box(Modifier.verticalScroll(rememberScrollState())) { SettingsScreen(model, settingsStore) }
                    }
                }
                var time = 0L
                fun render() = repeat(5) { time += 16_000_000L; scene.render(surface.canvas.asComposeCanvas(), time) }
                fun nodes(merged: Boolean = false) = owners.flatMap { it.getAllSemanticsNodes(mergingEnabled = merged) }
                render()
                val labels = nodes()
                val syncEntries = nodes(merged = true).filter { node ->
                    node.config.contains(SemanticsActions.OnClick) &&
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "AniList" in it.text }
                }
                assertEquals(listOf("AniList sync"), syncEntries.flatMap {
                    it.config[SemanticsProperties.Text].map { text -> text.text }
                })
                if (width == 400 && fontScale == 1.3f) {
                    fun clickDialogAction(label: String) {
                        val action = owners.last().getAllSemanticsNodes(mergingEnabled = true).single { node ->
                            node.config.contains(SemanticsActions.OnClick) &&
                                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
                        }
                        assertTrue(action.boundsInRoot.height > 0, "$label is not visible")
                        assertTrue(action.config[SemanticsActions.OnClick].action!!.invoke())
                        render()
                    }
                    fun dialogText() = owners.last().getAllSemanticsNodes(mergingEnabled = false)
                        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }
                    clickDialogAction("AniList sync")
                    val liveEnabled = System.getenv("ANIBEAVER_ENABLE_ANILIST_SYNC") == "1"
                    if (!liveEnabled) assertTrue(dialogText().any { "requires an authorized AniList client" in it })
                    assertEquals(liveEnabled, "Use authorized account" in dialogText())
                    assertTrue("AniList access token" !in dialogText())
                    clickDialogAction("Preview sample data")
                    assertTrue("Linked season 1" in dialogText())
                    clickDialogAction("Back")
                    assertTrue("Preview sample data" in dialogText())
                    clickDialogAction("Close")
                    assertTrue("Settings" in dialogText())
                    assertTrue("AniList sync" in dialogText())
                    assertTrue("Preview sample data" !in dialogText())
                }
                for (label in listOf("AniList sync", "Export Entries", "Import Entries", "Import MyAnimeList XML", "Open Data Folder", "Reset Settings",
                    "Clean Up Images", "Delete All Entries", "Create Backup Now", "No rating")) {
                    val node = labels.first { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true }
                    val layout = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
                    assertEquals(1, layout.single().lineCount, "$label at ${width}dp and font scale $fontScale")
                    assertTrue(node.boundsInRoot.width > 0 && node.boundsInRoot.height > 0, "$label is not visible at ${width}dp")
                }
                val checkbox = nodes().first { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }
                checkbox.config[SemanticsActions.OnClick].action!!.invoke()
                render()
                val editableLabels = nodes(merged = true).filter { it.config.contains(SemanticsActions.SetText) }
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }.toSet()
                assertTrue(DEFAULT_TIER_LABELS.values.all { "Tier: $it" in editableLabels }, "Missing accessible tier labels at ${width}dp: $editableLabels")
                if (width == 1120) {
                    val dataFolders = nodes(merged = true).first {
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Open Data Folder" } == true
                    }
                    assertTrue(dataFolders.config[SemanticsActions.OnClick].action!!.invoke())
                    render()
                    val dialogText = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                        .map { it.text }
                    assertTrue("Open Database Folder" in dialogText, "No way to reach the live database from Settings")
                    assertTrue("Open App Files Folder" in dialogText, "No separate way to reach artwork, backups, and settings")
                    assertTrue("Library database\n${libraryDatabaseFolder()}" in dialogText)
                    assertTrue("App files (artwork, backups, and settings)\n${FileKit.filesDir.path}" in dialogText)
                }
            }
        } finally {
            scene.close()
            runBlocking { settingsStore.shutdown() }
            settingsDir.deleteRecursively()
        }
    }
}

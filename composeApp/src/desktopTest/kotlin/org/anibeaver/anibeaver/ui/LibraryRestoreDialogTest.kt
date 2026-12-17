@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.LibraryRestoreSummary
import org.anibeaver.anibeaver.db.RecoveryBackupFailedException
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.components.DialogState
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryRestoreDialogTest {
    @Test
    fun previewCanBeCancelledWithoutApplying() = withDialog { dialog ->
        assertTrue(dialog.texts.any { "including unused tags" in it })
        assertTrue(dialog.texts.any { "Entries: 0" in it })
        dialog.click("Cancel")
        assertEquals(emptyList(), dialog.confirmed)
        assertTrue(dialog.texts.none { it == "Replace Library" })
    }

    @Test
    fun recoveryIsDefaultAndReplacementWithoutItIsAnExplicitOptOut() = withDialog { dialog ->
        assertEquals(ToggleableState.Off, dialog.checkbox.config[SemanticsProperties.ToggleableState])
        dialog.click("Replace Library")
        assertEquals(listOf(true), dialog.confirmed)
        dialog.reopen()
        dialog.checkbox.config[SemanticsActions.OnClick].action!!.invoke()
        dialog.render()
        assertEquals(ToggleableState.On, dialog.checkbox.config[SemanticsProperties.ToggleableState])
        assertTrue(dialog.texts.any { "No recovery backup will be created" in it })
        dialog.click("Replace Without Backup")
        assertEquals(listOf(true, false), dialog.confirmed)
    }

    @Test
    fun knownUnavailableRecoveryDisablesReplacementUntilExplicitOptOut() =
        Preview(unavailableReason = "Durable recovery is unavailable here.").use { dialog ->
            assertTrue(dialog.texts.any { "Durable recovery is unavailable" in it })
            assertTrue(dialog.button("Replace Library").config.contains(SemanticsProperties.Disabled))
            assertEquals(emptyList(), dialog.confirmed)
            dialog.checkbox.config[SemanticsActions.OnClick].action!!.invoke()
            dialog.render()
            dialog.click("Replace Without Backup")
            assertEquals(listOf(false), dialog.confirmed)
        }

    @Test
    fun safeRecoveryFailureKeepsPreviewAndDoesNotAutomaticallyOptOut() =
        Preview(recoveryFails = true).use { dialog ->
            dialog.click("Replace Library")
            assertTrue(dialog.texts.any { "The library was not replaced" in it })
            assertTrue(dialog.texts.any { "Entries: 0" in it })
            assertEquals(ToggleableState.Off, dialog.checkbox.config[SemanticsProperties.ToggleableState])
            dialog.click("Replace Library")
            assertEquals(listOf(true, true), dialog.confirmed)
            dialog.checkbox.config[SemanticsActions.OnClick].action!!.invoke()
            dialog.render()
            dialog.click("Replace Without Backup")
            assertEquals(listOf(true, true, false), dialog.confirmed)
        }

    @Test
    fun committedRestoreWithRefreshFailureClosesPreviewAndShowsReopenNotice() =
        Preview(outcome = LibraryRestoreOutcome("/fixture/recovery.json", refreshFailed = true)).use { dialog ->
            dialog.click("Replace Library")
            assertTrue(dialog.texts.none { it == "Replace Library" })
            assertTrue(dialog.texts.any { it.contains("Library restored, but the view could not be refreshed.") })
            assertTrue(dialog.texts.any { it.contains("Close and reopen AniBeaver") })
            assertTrue(dialog.texts.any { it.contains("Recovery backup: /fixture/recovery.json") })
            assertTrue(dialog.texts.any { it == "Open Folder" })
        }

    private fun withDialog(block: (Preview) -> Unit) = Preview().use(block)

    private class Preview(
        unavailableReason: String? = null,
        recoveryFails: Boolean = false,
        outcome: LibraryRestoreOutcome = LibraryRestoreOutcome(null),
    ) : AutoCloseable {
        val confirmed = mutableListOf<Boolean>()
        private val visible = mutableStateOf(true)
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(400, 400), density = Density(1f, 1.3f), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            },
        )
        private val surface = Surface.makeRasterN32Premul(400, 400)
        private var time = 0L

        init {
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    if (visible.value) LibraryRestoreFlow(
                        summary = LibraryRestoreSummary(0, 0, 0, 3, 0, 0, 0, false),
                        recoveryUnavailableReason = unavailableReason,
                        onDismiss = { visible.value = false },
                        apply = { recovery ->
                            confirmed += recovery
                            if (recovery && recoveryFails) Result.failure(RecoveryBackupFailedException(IllegalStateException("Disk full")))
                            else Result.success(outcome)
                        },
                        onRestoreError = { throw AssertionError("Preview closed on a safe failure", it) },
                    )
                    DialogPopupHost()
                }
            }
            render()
        }

        private fun nodes(merged: Boolean) = owners.lastOrNull()?.getAllSemanticsNodes(mergingEnabled = merged).orEmpty()
        private fun SemanticsNode.labels() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        val texts get() = nodes(false).flatMap { it.labels() }
        val checkbox get() = nodes(true).single { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }

        fun button(text: String) = nodes(true).single { text in it.labels() && it.config.contains(SemanticsActions.OnClick) }

        fun click(text: String) {
            val button = button(text)
            assertTrue(button.boundsInRoot.width > 0 && button.boundsInRoot.height > 0)
            button.config[SemanticsActions.OnClick].action!!.invoke()
            render()
        }

        fun reopen() { DialogState.dismiss(); visible.value = true; render() }
        fun render() { repeat(5) { time += 16_000_000L; scene.render(surface.canvas.asComposeCanvas(), time) } }
        override fun close() { DialogState.dismiss(); scene.close(); surface.close() }
    }
}

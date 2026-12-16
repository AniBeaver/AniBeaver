@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.ui.components.tag_chips.TagChipInput
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals

class TagAutocompleteTest {
    @Test
    fun arrowDownThenTabAcceptsSecondMatch() = withPicker { picker, _, second ->
        picker.type("sci")
        picker.press(Key.DirectionDown)
        picker.press(Key.Tab)
        assertEquals(listOf(second), picker.selected)
        assertEquals("", picker.inputText())
    }

    @Test
    fun enterAcceptsExistingMatchWithoutOpeningCreateDialog() = withPicker { picker, first, _ ->
        picker.type("sci")
        picker.press(Key.Enter)
        assertEquals(listOf(first), picker.selected)
        assertEquals(null, picker.createRequest)
    }

    @Test
    fun escapeDismissesWithoutSelectingOrClearingTheQuery() = withPicker { picker, _, _ ->
        picker.type("sci")
        picker.press(Key.Escape)
        picker.press(Key.Tab)
        assertEquals(emptyList(), picker.selected)
        assertEquals("sci", picker.inputText())
    }

    private fun withPicker(test: (Picker, Int, Int) -> Unit) {
        TagsController.clear()
        val first = TagsController.addTag("Science fiction", "#ffffff", TagType.GENRE)
        val second = TagsController.addTag("Science fantasy", "#ffffff", TagType.GENRE)
        try {
            Picker().use { test(it, first, second) }
        } finally {
            TagsController.clear()
        }
    }

    private class Picker : AutoCloseable {
        var selected by mutableStateOf(emptyList<Int>())
        var createRequest: String? = null
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(640, 420), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            },
        )
        private val surface = Surface.makeRasterN32Premul(640, 420)
        private var stamp = 0L
        init {
            scene.setContent {
                var input by remember { mutableStateOf("") }
                Column {
                    TagChipInput(selected, { selected = it }, TagType.GENRE, input, { input = it },
                        onCreateTagClick = { createRequest = it })
                    OutlinedTextField("", {}, modifier = Modifier)
                }
            }
            render()
        }
        private fun field() = owners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
            .first { it.config.contains(SemanticsActions.SetText) }

        fun inputText() = field().config[SemanticsProperties.EditableText].text

        fun type(text: String) {
            val field = field()
            field.config[SemanticsActions.RequestFocus].action!!.invoke()
            field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text))
            render()
        }
        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            render()
        }
        private fun render() { repeat(4) { stamp += 16_000_000L; scene.render(surface.canvas.asComposeCanvas(), stamp) } }
        override fun close() { scene.close(); surface.close() }
    }
}

package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpeechPickerBugsTest {
    @Test fun `a model returned twice leaves the first choice and the next model in reach`() {
        val models = listOf(Choice("a", "First"), Choice("a", "Again"), Choice("b", "Second"))
        val page = StrandPage { SearchPicker("Model", models, "a") {} }
        page.ready()
        val words = page.semantics.semanticsOwner.getAllSemanticsNodes(false).flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }
        assertEquals(listOf("First", "Second"), words.filter { word -> models.any { it.title == word } })
        page.end()
    }
}

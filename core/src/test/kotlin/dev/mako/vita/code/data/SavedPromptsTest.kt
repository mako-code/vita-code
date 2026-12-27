package dev.mako.vita.code.data

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SavedPromptsTest {
    private val prefs = Prefs(File.createTempFile("prompts", ".json"), CoroutineScope(Dispatchers.Default))
    private val all get() = prefs[SavedPrompts.all]

    @Test
    fun `kept once, renamed, changed and removed`() {
        assertTrue(SavedPrompts.save(prefs, "  Run the tests and show me the output.\nThen commit. "))
        assertFalse("the same words again", SavedPrompts.save(prefs, "Run the tests and show me the output.\nThen commit."))
        assertFalse(SavedPrompts.save(prefs, "  "))
        assertTrue(SavedPrompts.save(prefs, "Review your own change"))
        assertEquals(listOf("Review your own change", "Run the tests and show me the output"), all.map { it.name })
        val first = all.last()
        SavedPrompts.change(prefs, first.id, "Tests", "Run all tests.")
        assertEquals("Tests" to "Run all tests.", all.last().let { it.name to it.text })
        SavedPrompts.change(prefs, first.id, " ", "Run all tests.")
        assertEquals("Run all tests", all.last().name)
        SavedPrompts.change(prefs, first.id, "Empty", " ")
        assertEquals("nothing is lost by emptying the field", "Run all tests.", all.last().text)
        SavedPrompts.remove(prefs, first.id)
        assertEquals(1, all.size)
    }

    @Test
    fun `a model it mentions is read by its name`() {
        val models = mapOf("model:codex/gpt-6.1" to "GPT-6.1")
        SavedPrompts.save(prefs, "Ask model:codex/gpt-6.1 to go through the plan once more.\nThen commit.")
        assertEquals("Ask GPT-6.1 to go through the plan once…" to "more. Then commit.", all.single().readable(models).let { it.name to it.rest })
        assertEquals("what goes into the message stays", "Ask model:codex/gpt-6.1 to go through the plan once more.\nThen commit.", all.single().text)
        SavedPrompts.change(prefs, all.single().id, "Plan", all.single().text)
        assertEquals("a name of one's own stays", "Plan", all.single().readable(models).name)
        assertEquals("nothing known, nothing changed", all.single(), all.single().readable(emptyMap()))
    }

    @Test
    fun `a chip becomes its name, and a long line a short one`() {
        SavedPrompts.save(prefs, "Look at " + dev.mako.vita.protocol.formatReference("file", "c1", "note.txt") + " and fix what it says about the login page")
        assertEquals("Look at note.txt and fix what it says about the login page", all.single().text)
        assertEquals("Look at note.txt and fix what it says…", all.single().name)
        assertEquals("the second line goes on where the name ends", "about the login page", all.single().rest)
        SavedPrompts.save(prefs, "Run the tests and show me the output. Then commit.")
        assertEquals("Run the tests and show me the output…" to "Then commit.", all.first().let { it.name to it.rest })
        SavedPrompts.change(prefs, all.first().id, "Tests", "Run them\n\nall")
        assertEquals("Run them all", all.first().rest)
    }
}

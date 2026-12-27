package dev.mako.vita.code.composer

import dev.mako.vita.code.data.SavedPrompts
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class PromptBugsTest : CardTest() {
    @Test
    fun `a pinned prompt asks once and inserts into the draft without sending`() = with(stage) {
        SavedPrompts.save(graph.prefs, "Review {{?file}} and test {{?file}}")
        SavedPrompts.save(graph.prefs, "Another prompt")
        offer(Three); open(); type("/")
        until("the prompt") { sees("More for Review") }
        tap("More for Review", exact = false)
        until("the menu") { sees("Pin") }; turn(500); tap("Pin")
        until("pinned") { graph.prefs[SavedPrompts.all].last().pinned }
        turn(600)
        tap("Review {{?file}} and test {{?file}}")
        until("variable") { sees("Insert prompt") }; turn(500)
        type("main.kt", into = "file"); readCard()
        tap("Insert prompt")
        until("filled in") { draft().string == "Review main.kt and test main.kt" }
    }

    @Test
    fun `a long prompt can be saved above the keyboard`() = with(stage) {
        SavedPrompts.save(graph.prefs, "Check the changes.\n".repeat(12))
        offer(Three); open(); type("/")
        until("the prompt") { sees("More for") }; tap("More for", exact = false)
        until("the menu") { sees("Edit") }; turn(500); tap("Edit")
        until("the editor") { sees("Edit prompt") }; turn(700)
        type("Checks", into = "Name"); keyboard(true); readCard()
        assertTrue("Save is visible", place("Save").height > 0 && whole("Save"))
        tap("Save"); until("saved") { graph.prefs[SavedPrompts.all].single().name == "Checks" }
    }
}

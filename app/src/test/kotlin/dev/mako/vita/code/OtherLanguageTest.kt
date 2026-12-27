package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Another language is chosen while pages are open. From Android 13 on the screen stays as it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OtherLanguageTest {
    @Test
    fun `pages that were open say everything in the new language`() {
        val forge = StandInForge()
        forge.mac.use { mac ->
            val now = System.currentTimeMillis() / 1_000 * 1_000
            mac.turn("t", "completed", now, "All tests pass.")
            with(Phone()) {
                join(mac)
                go("Pull requests"); until("the list") { sees("3 open") && sees("12 lines added, 3 removed") }
                follow("vitacode://threads/${mac.id}/t"); until("the chat") { sees("All tests pass.") && sees("Add photos or files") }
                turn(600)
                val before = activity
                val english = words().toSet()
                fold("de-w411dp-h891dp-420dpi")
                turn(1_000)
                assertEquals("the same screen", before, activity)
                val said = words().toSet()
                val names = setOf("t", "Task t", "All tests pass.", "What the turn before said.", "Studio Mac", "Shop", "Filter", "Chat", "Threads", "Model One") + listOf(1, 2, 3).map { "shop #$it" } +
                    listOf("Round prices half up", "Keep a draft while offline", "Tidy up settings", "+12 −3", "Shop · Studio Mac")
                // Home is written again when it is in sight, so it says it by then.
                back(); go("Home"); turn(1_000)
                assertEquals("what is left in English", emptySet<String>(), said.intersect(english) - names - "now" - "1" - "Finished recently")
                assertEquals("nor on Home", emptySet<String>(), words().toSet().intersect(english) - names - "1")
                end()
            }
        }
    }
}

/** On its own, since only the first phone of a process draws anything. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OtherLanguageStepsTest {
    @Test
    fun `the steps of an agent are told in the new language too`() = StandInMac().use { mac ->
        val agent = mapOf("title" to JsonPrimitive("Rounding of totals"), "subagentId" to JsonPrimitive("s"))
        Talk(mac, "w", "Task w").apply { starts(); said("Go on"); add("web_search"); answers("One moment."); add("file_search"); add("subagent", more = agent); answers("Now the tests."); ran("npm test"); tell() }
        with(Phone()) {
            join(mac)
            follow("vitacode://threads/${mac.id}/w"); until("the chat") { sees("Now the tests.") }
            turn(1_000)
            val english = words().toSet()
            assertTrue("a step is in sight: $english", english.any { "earched" in it })
            assertTrue("and an agent it started: $english", english.any { "Rounding of totals " in it })
            fold("de-w411dp-h891dp-420dpi")
            turn(1_000)
            val names = setOf("Rounding of totals", "Task w", "Shop", "Shop · Studio Mac", "Home", "Go on", "One moment.", "Now the tests.", "Model One")
            // The lists behind the chat still tell how old it is, in the words of before.
            assertEquals("what is left in English", emptyList<String>(), words().filter { it in english && it !in names && it != "Working" && !it.matches(Regex("\\d+[a-z]*")) })
            back(); go("Home"); turn(1_000)
            assertTrue("the heads of Home too: ${words()}", words().none { it == "Working" })
            end()
        }
    }
}

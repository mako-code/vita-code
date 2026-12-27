package dev.mako.vita.code.home

import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchChoiceTest {
    @Test
    fun `in a search only what it found can be chosen, also what Home does not show`() = Shop().use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("the list") { stage.sees("Move payments to the new API") }
            stage.watch(500)
            stage.press("Search threads")
            stage.type("old errand")
            stage.until("three of them") { (0..2).all { n -> stage.words().any { it.startsWith("Old errand $n") } } }
            stage.watch(500)
            stage.menu("Old errand 1")
            stage.press("Select")
            stage.until("the first one") { stage.sees("1 selected") }
            stage.watch(500)
            stage.back.onBackPressed()
            stage.watch(500)
            assertTrue("Back ends the choice and not the search", stage.sees("Cancel") && !stage.sees("1 selected"))
            stage.menu("Old errand 1")
            stage.press("Select")
            stage.until("the first one again") { stage.sees("1 selected") }
            stage.watch(500)
            stage.press("Select all")
            stage.watch(500)
            stage.shot("search-choice")
            assertEquals("no more than the search shows", listOf("3 selected"), stage.words().filter { it.endsWith("selected") }.distinct())
            stage.press("Reopen")
            stage.until("all three are open again") { shop.mac.asked("thread.unsettle").size == 3 }
            assertEquals(setOf("old0", "old1", "old2"), shop.mac.asked("thread.unsettle").map { it["threadId"].str() }.toSet())
        }
    }
}

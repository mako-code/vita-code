package dev.mako.vita.code.home

import androidx.compose.ui.semantics.SemanticsActions
import dev.mako.vita.code.ui.HomeWish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun HomeStage.triage(name: String) {
    if (System.getenv("VITA_PICTURES") == null) return
    for (night in listOf(true, false)) {
        dark = night
        watch(500)
        shot("$name-${if (dark) "dark" else "light"}")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1480dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeTriageTest {
    @Test
    fun `a status heading still folds and clears while telling who is hidden`() = Shop().use { shop ->
        shop.works("works", "Check the payment form")
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            val prefs = stage.graph.prefs
            prefs[HomePrefs.filter] = HomeFilter(status = StatusFilter.Working)
            stage.until("working alone") { stage.sees("Search in Working") && stage.sees("One hidden thread needs you") }
            stage.watch(700)
            assertEquals(1, stage.words().count { it == "Working" })
            stage.font = 2f
            stage.watch(600)
            assertTrue(stage.whole("Working") && stage.whole("Show all"))
            assertTrue(stage.heading("Working").size.height >= 48 * stage.density)
            stage.press("Working")
            stage.until("closing") { SemanticsActions.Expand in stage.heading("Working").config }
            stage.press("Show all")
            stage.until("all sections with the fold intact") {
                assertFalse("a stale filter during the fold", stage.words().any { it.trim() == "Only" })
                stage.sees("Pinned") && stage.sees("1 waiting") && !stage.sees("Show all")
            }
            stage.press("Working")
            stage.until("answers back") { stage.sees("Allow asks") && stage.sees("Check the payment form") }
        }
    }

    @Test
    fun `status filters also apply to projects and clear with a tap`() = Shop().use { shop ->
        shop.sections()
        shop.asks()
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("work") { stage.sees("Clean up the build folder") }
            stage.watch(600)
            stage.press("Filter and more")
            stage.watch(600)
            stage.press("Status")
            stage.watch(500)
            stage.press("Needs you")
            stage.until("waiting") { stage.sees("Search in Needs you") && stage.sees("Show all") }
            stage.watch(600)
            assertFalse(stage.sees("Check the payment form"))
            assertEquals(1, stage.words().count { it == "Needs you" })
            assertTrue(stage.heading("Needs you").config[SemanticsActions.Collapse].action!!())
            stage.until("closed with a reminder") { stage.sees("1 waiting") && !stage.sees("Allow asks") }
            assertTrue(stage.heading("Needs you").config[SemanticsActions.Expand].action!!())
            stage.until("answer visible again") { stage.sees("Allow asks") }
            stage.watch(600)
            fun only(which: StatusFilter, title: String) {
                stage.graph.prefs[HomePrefs.filter] = HomeFilter(shop.mac.id, status = which)
                stage.until(title) { stage.sees(title) && stage.sees(say(which.words) + Between) }
                stage.watch(500)
                assertFalse(stage.sees("Allow asks"))
            }
            stage.graph.prefs[HomePrefs.filter] = HomeFilter(status = StatusFilter.Inbox)
            stage.until("inbox across projects") {
                stage.sees("Allow asks") && stage.sees("Layout on tablets") && stage.sees("Run the tests")
            }
            stage.watch(500)
            assertFalse(stage.sees("Check the payment form"))
            only(StatusFilter.Unread, "Layout on tablets")
            only(StatusFilter.Failed, "Run the tests")
            only(StatusFilter.Working, "Check the payment form")
            // Pinned comes first, so the second heading still marks a different group.
            assertTrue(stage.sees("Pinned") && SemanticsActions.Collapse in stage.heading("Working").config)
            stage.frame.wish = HomeWish.Only(shop.mac.id, "q")
            stage.until("project") { stage.sees("Only Website") }
            val prefs = stage.graph.prefs
            prefs[HomePrefs.filter] = prefs[HomePrefs.filter].copy(status = StatusFilter.Working)
            stage.until("project and status") { stage.sees("Working" + Between) && stage.sees("Website") }
            stage.watch(500)
            assertFalse(stage.sees("Check the payment form"))
            stage.press("Show all")
            stage.until("cleared") { stage.sees("Clean up the build folder") && !stage.sees("Show all") }
        }
    }
}

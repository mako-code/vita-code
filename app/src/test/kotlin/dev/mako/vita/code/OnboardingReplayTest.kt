package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OnboardingReplayTest {
    @Test fun `a paired user can replay setup and the tour without resetting anything`() = workday().use { mac ->
        Phone().use { phone ->
            with(phone) {
                val host = join(mac)
                until("Home") { on("Home") }
                val prefs = graph.prefs
                prefs[AlertPrefs.alerts] = true
                prefs[AlertPrefs.onlyWhenNeeded] = true
                prefs[AlertPrefs.quiet] = false
                val key = Drafts.thread(host.id, "allow")
                graph.drafts.open(key).setText("Keep this draft")
                follow("vitacode://settings/about", wait = 900)
                until("the two shortcuts") { hears("Replay onboarding") && hears("Chat tour") }

                fun welcome() {
                    tap("Replay onboarding", wait = 700)
                    Hand(phone).tap(Offset(500f, 740f)) // Skip the film.
                    turn(1_200)
                    assertTrue(hears("Review notifications") && hears("Try a sample workspace"))
                }
                fun touch(label: String) {
                    val at = places(label).last().center
                    Hand(phone).swipe(at, at + Offset(3f, 2f), steps = 2)
                    turn(900)
                }
                welcome()
                tap("Connect a computer", wait = 900)
                assertTrue(hears("Sharing & access"))
                back(900)
                tap("Review notifications", wait = 900)
                tap("Completed tasks")
                tap("Not now", wait = 900)
                until("a fresh tour offer in the sample") { hears("Take the tour") && hears("Back to Settings") }
                tap("Take the tour", wait = 1_200)
                touch("Next")
                assertTrue(hears("2 of 6"))
                touch("Leave the tour")
                assertTrue(hears("Back to Settings"))
                tap("Back to Settings", wait = 900)
                assertTrue(hears("Replay onboarding"))

                welcome()
                tap("Review notifications", wait = 900)
                back(900)
                tap("Close", wait = 900)
                assertTrue(workspace.front is Route.Settings)
                tap("Chat tour", wait = 1_200)
                touch("Next")
                assertTrue(hears("2 of 6"))
                touch("Leave the tour")
                assertTrue(hears("Replay onboarding"))
                assertEquals(Step.Done, prefs[FirstPrefs.step])
                assertTrue(prefs[FirstPrefs.tourGone])
                assertTrue(prefs[AlertPrefs.alerts] && prefs[AlertPrefs.onlyWhenNeeded])
                assertFalse(prefs[AlertPrefs.quiet])
                assertEquals(listOf(host), graph.environments.connections.value)
                assertEquals("Keep this draft", graph.drafts.open(key).string)
            }
        }
    }
}

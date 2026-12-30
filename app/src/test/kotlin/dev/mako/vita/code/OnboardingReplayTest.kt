package dev.mako.vita.code

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import mockwebserver3.MockResponse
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
    private fun Phone.welcome() {
        tap(word(SettingsR.string.settings_onboarding), wait = 700)
        Hand(this).tap(Offset(500f, 740f)) // Skip the film.
        turn(1_200)
        assertTrue(hears(word(R.string.first_review)) && hears(word(R.string.first_look)))
    }

    @Test fun `adding another computer during replay goes straight to notification preferences`() = workday().use { mac ->
        StandInMac(id = "another", label = "Another computer").use { other ->
            other.pages["/oauth/token"] = { MockResponse(code = 200, body = """{"access_token":"t","token_type":"Bearer","expires_in":3600}""") }
            withTestPhone {
                join(mac)
                until("Home") { on("Home") }
                follow("vitacode://settings/about", wait = 900)
                welcome()
                tap(word(R.string.first_connect), wait = 900)
                activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "${other.url}/pair#token=GOODCODE"))
                tap(word(SettingsR.string.settings_pair_paste), wait = 650)
                assertFalse("a link is never displayed in full", hears("GOODCODE"))
                tap(word(SettingsR.string.settings_pair_connect), wait = 600)
                until("notification preferences") { hears("1 of 2") && hears("Completed tasks") }
                assertEquals(2, graph.environments.connections.value?.size)
                tap("Close", wait = 900)
                assertTrue(hears(word(SettingsR.string.settings_onboarding)))
            }
        }
    }

    @Test fun `a paired user can replay setup and the tour without resetting anything`() = workday().use { mac ->
        withTestPhone {
            val host = join(mac)
            until("Home") { on("Home") }
            val prefs = graph.prefs
            val holdHint = pref("composerHoldHint", false)
            prefs[FirstPrefs.tourGone] = false
            prefs[holdHint] = false
            prefs[AlertPrefs.alerts] = true
            prefs[AlertPrefs.onlyWhenNeeded] = true
            prefs[AlertPrefs.quiet] = false
            val key = Drafts.thread(host.id, "allow")
            graph.drafts.open(key).setText("Keep this draft")
            follow("vitacode://settings/about", wait = 900)
            val replay = word(SettingsR.string.settings_onboarding)
            val tour = word(SettingsR.string.settings_tour)
            until("the two shortcuts") { hears(replay) && hears(tour) }

            fun touch(label: String) {
                val at = places(label).last().center
                Hand(this).swipe(at, at + Offset(3f, 2f), steps = 2)
                turn(900)
            }
            welcome()
            touch("Review my preferences")
            assertTrue(hears("1 of 2") && hears("Completed tasks"))
            touch("Not now")
            touch("Personalize the app")
            tap("Close", wait = 900)
            assertTrue("leave setup from any step", hears(replay) && workspace.front is Route.Settings)
            welcome()
            tap("Connect a computer", wait = 900)
            assertTrue(hears("Sharing & access"))
            back(900)
            touch("Review my preferences")
            tap("Completed tasks")
            touch("Not now")
            touch("Done")
            until("back in Settings without a demo") { hears(replay) && workspace.front is Route.Settings }
            welcome()
            touch("Try a sample workspace")
            until("a fresh tour offer in the sample") { hears("Take the tour") && hears("Back to Settings") }
            tap("Take the tour", wait = 1_200)
            touch("Next")
            assertTrue(hears("2 of 8"))
            touch("Leave the tour")
            assertTrue(hears("Back to Settings"))
            tap("Back to Settings", wait = 900)
            assertTrue(hears(replay))
            assertFalse(prefs[FirstPrefs.tourGone])

            welcome()
            touch("Review my preferences")
            touch("Not now")
            touch("Personalize the app")
            touch("Review")
            touch("Notifications")
            back(900)
            assertTrue(hears("Your preferences"))
            back(900)
            assertTrue(hears("Appearance"))
            back(900)
            assertTrue(hears("Helpers"))
            back(900)
            assertTrue(hears("Notifications"))
            back(900)
            tap("Close", wait = 900)
            assertTrue(workspace.front is Route.Settings)
            tap(tour, wait = 1_200)
            repeat(3) { touch("Next") }
            until("the polish card") { hears(word(CoreR.string.core_tour_send)) && hears("4 of 8") }
            assertFalse(prefs[FirstPrefs.tourGone])
            assertFalse(prefs[holdHint])

            kill()
            until("About after restart") { hears(replay) && workspace.front is Route.Settings }
            tap(tour, wait = 1_200)
            assertTrue(hears("1 of 8"))
            touch("Leave the tour")
            assertTrue(hears(replay))
            back(900)
            until("the one-time Home offer") { on("Home") && hears(word(R.string.first_tour_take)) }
            assertEquals(Step.Done, prefs[FirstPrefs.step])
            assertFalse(prefs[FirstPrefs.tourGone])
            assertFalse(prefs[holdHint])
            assertTrue(prefs[AlertPrefs.alerts] && prefs[AlertPrefs.onlyWhenNeeded])
            assertFalse(prefs[AlertPrefs.quiet])
            assertEquals(listOf(host), graph.environments.connections.value)
            assertEquals("Keep this draft", graph.drafts.open(key).string)
        }
    }

    @Test @Config(sdk = [32], qualifiers = "w1024dp-h1366dp-port-mdpi")
    fun `Back from the sample keeps About open in wide Settings`() = workday().use { mac ->
        withTestPhone {
            join(mac)
            tap(word(CoreR.string.core_settings), wait = 900)
            tap(word(SettingsR.string.settings_page_about), wait = 700)
            assertEquals(Route.Settings(), workspace.front)
            welcome()
            tap(word(R.string.first_look), wait = 900)
            until("the sample offers the tour again") { hears(word(R.string.first_leave)) && hears(word(R.string.first_tour_take)) }
            back(900)
            assertEquals(Route.Settings(), workspace.front)
            assertTrue(hears(word(SettingsR.string.settings_onboarding)))
        }
    }
}

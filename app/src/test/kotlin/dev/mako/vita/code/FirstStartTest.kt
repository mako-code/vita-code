package dev.mako.vita.code

import android.net.Uri
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.ExampleWorld
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.first.ExampleComputer
import dev.mako.vita.code.first.FirstPage
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.FirstStart
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.testing.StandInMac
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From the first touch of the icon to Home, the way of somebody who has never seen the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstStartTest {
    private fun StandInMac.takesCode() = apply { pages["/oauth/token"] = { MockResponse(body = """{"access_token":"t","token_type":"Bearer","expires_in":3600}""") } }
    private fun link(mac: StandInMac) = "vitacode://connections?pairingUrl=${Uri.encode("${mac.url}/pair#token=GOODCODE")}"
    private fun Phone.welcomed() = until("the welcome") { hears(activity.getString(R.string.first_welcome_about)) }

    @Test
    fun `welcome, connect, notifications, preferences, Home and the tour once`() = workday().takesCode().use { mac ->
        with(Phone(fresh = true)) {
            welcomed(); turn(900); shot("1-welcome")
            assertTrue("the welcome identifies the app and its server", hears("Vita Code") && hears("T3 Code") && hears("Android"))
            tap("Connect a computer", wait = 900); shot("2-connect")
            assertTrue("the words of T3 Code: ${spoken()}", hears("Sharing & access") && hears("Create link"))
            assertFalse("only the page in front is read", hears(activity.getString(R.string.first_look)))
            back(900)
            welcomed()
            follow(link(mac))
            until("the page with the address") { hears(mac.url.substringAfter("//")) }
            turn(700); shot("3-found")
            tap("Connect", wait = 0)
            until("the moment it is there") { hears("${StandInMac.Label} is connected") }; turn(900); shot("4-met")
            until("it goes on by itself") { hears(activity.getString(R.string.first_notices)) }; turn(900); shot("5-notices")
            assertFalse(graph.prefs[AlertPrefs.alerts])
            tap("Not now", wait = 800)
            assertTrue(hears("Appearance") && hears("2 of 7"))
            tap("Review", wait = 800)
            assertTrue("the paired computer stays", graph.environments.connections.value.orEmpty().isNotEmpty())
            tap("Go to Home")
            until("Home") { on("Home") && hears(activity.getString(R.string.first_tour_offer)) }; turn(900); shot("6-home")
            assertFalse("a no stays a no", graph.prefs[AlertPrefs.alerts])
            tap("Not now", wait = 900)
            assertFalse(hears(activity.getString(R.string.first_tour_offer)))
            recreate()
            until("Home again") { on("Home") }; turn(500)
            assertFalse("neither comes back: ${spoken()}", hears(activity.getString(R.string.first_tour_offer)) || hears(activity.getString(R.string.first_notices)))
            end()
        }
    }

    @Test @Config(sdk = [33])
    fun `an app that was ended comes back to its step`() = workday().takesCode().use { mac ->
        with(Phone(fresh = true)) {
            welcomed()
            tap("Connect a computer", wait = 700)
            kill()
            until("the page to connect") { hears("Sharing & access") }
            back(900)
            welcomed()
            tap(activity.getString(R.string.first_look), wait = 700)
            until("the examples") { hears("Clean up the build folder") }
            kill()
            until("the examples again") { hears("Clean up the build folder") }
            follow(link(mac))
            until("a link leaves them") { hears(mac.url.substringAfter("//")) }
            tap("Connect", wait = 0)
            until("the question") { hears(activity.getString(R.string.first_notices)) }
            kill()
            until("the question again") { hears(activity.getString(R.string.first_notices)) }
            end()
        }
    }

    @Test @Config(sdk = [34])
    fun `the choices about notices are kept`() = workday().use { mac ->
        with(Phone(fresh = true)) {
            welcomed()
            join(mac)
            until("the question") { hears(activity.getString(R.string.first_notices)) }
            turn(500)
            tap(activity.getString(R.string.first_notices_done))
            org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            tap(activity.getString(R.string.first_notices_on))
            until("preferences") { hears("Appearance") }
            kill()
            assertTrue(hears("Appearance"))
            assertFalse(hears("Enable notifications"))
            tap("Review", wait = 800)
            tap("Go to Home")
            until("Home") { on("Home") }
            assertTrue(graph.prefs[AlertPrefs.alerts] && graph.prefs[AlertPrefs.whenNeeded] && graph.prefs[AlertPrefs.onlyWhenNeeded] && graph.prefs[AlertPrefs.quiet])
            end()
        }
    }

    @Test @Config(sdk = [35])
    fun `the examples can be answered, opened and written in, and leave nothing`() {
        with(Phone(fresh = true)) {
            welcomed()
            tap(activity.getString(R.string.first_look))
            until("the example threads") { hears("Clean up the build folder") && hears("Keep unsent drafts") && hears("New start page") && hears("Faster search") && hears("npm run clean") }
            assertTrue("marked as what they are: ${spoken()}", hears("Sample workspace") && hears("Connect a computer"))
            turn(900); shot("look-1-home")
            go("Gallery")
            until("Gallery explains that it needs a computer") { hears(activity.getString(R.string.first_needs)) && hears("Back") }
            assertEquals("the way out appears once: ${spoken()}", 1, spoken().count { it == "Connect a computer" })
            tap("Back", wait = 700)
            until("back in the sample") { hears("Sample workspace") && hears("Allow once") }
            tap("Allow once")
            until("the agent goes on and is done", 12_000) { hears("210 MB") }
            turn(700); shot("look-2-answered")
            tap("Keep unsent drafts", wait = 900)
            until("the chat") { hears("I saved a separate draft") }
            assertTrue("also in a chat, with the way out: ${spoken()}", hears("Sample workspace") && hears("Connect a computer"))
            shot("look-3-chat")
            type("Please also check the invoices")
            tap("Steer the agent", wait = 200)
            until("something small comes back", 15_000) { hears(activity.getString(R.string.first_ex_reply)) }
            turn(900); shot("look-4-written")
            back(900)
            go("Pull requests")
            until("what there is no example of says so") { hears(activity.getString(R.string.first_needs)) }; turn(600); shot("look-5-needs")
            go("Home")
            assertEquals("nothing of it is real", emptyList<Any>(), graph.environments.connections.value)
            tap("Connect a computer", wait = 900)
            until("the page to connect") { hears("Sharing & access") }
            until("all of it is gone") { !File(app.cacheDir, ExampleWorld.Id).exists() }
            assertFalse(File(app.filesDir, "threads").listFiles().orEmpty().any { it.name.startsWith(Integer.toHexString(ExampleWorld.Id.hashCode())) })
            back(900)
            welcomed()
            end()
        }
    }

    @Test @Config(sdk = [35])
    fun `the way out of a sample chat lies below its message box and leads to pairing`() {
        with(Phone(fresh = true)) {
            welcomed()
            tap(activity.getString(R.string.first_look))
            until("the examples") { hears("Keep unsent drafts") }
            tap("Keep unsent drafts", wait = 1_200)
            until("the chat") { hears("I saved a separate draft") }
            text(2f)
            val exit = places("Connect a computer").last()
            assertTrue("in sight: $exit", exit.top >= 0f && exit.bottom <= activity.window.decorView.height)
            assertTrue("nothing lies on it: ${wrongs()}", wrongs().none { "“Connect a computer”" in it })
            shot("look-8-large")
            Hand(this).tap(exit.center); turn(900)
            until("the page to connect") { hears("Sharing & access") }
            assertFalse(hears("Sample workspace"))
            end()
        }
    }

    @Test @Config(sdk = [31])
    fun `the tour among the examples ends on their Home, with the way to a computer in sight, and what it showed is not explained again`() {
        with(Phone(fresh = true)) {
            welcomed()
            tap(activity.getString(R.string.first_look)); until("the offer") { hears(activity.getString(R.string.first_tour_offer)) }
            tap(activity.getString(R.string.first_tour_take), wait = 900)
            for (at in 1..6) { until("card $at") { hears("$at of 7") }; tap("Next", wait = 900) }
            until("the last card") { hears("7 of 7") }
            assertFalse("the chat lies over Home", hears("Clean up the build folder"))
            tap("Done", wait = 1_500); shot("look-6-toured")
            assertTrue("${spoken()}", on("Home") && hears("Clean up the build folder") && hears("Connect a computer"))
            assertFalse("${spoken()}", hears("7 of 7") || hears(activity.getString(R.string.first_tour_offer)))
            // The words of the tour still stand in the box, long enough to be polished.
            tap("Keep unsent drafts", wait = 1_500); shot("look-7-chat")
            assertTrue("${spoken()}", words().any { "draft" in it })
            assertFalse("${spoken()}", hears("Press and hold Send"))
            assertTrue("nor on one's own phone", graph.prefs[pref("composerHoldHint", false)])
            end()
        }
    }

    @Test
    fun `a phone that knows a computer is never welcomed`() {
        fun prefs() = Prefs(File.createTempFile("prefs", ".json").also { it.delete() }, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val old = prefs()
        assertEquals(FirstPage.App, FirstStart(old, some = true).page)
        assertEquals(Step.Done, old[FirstPrefs.step])
        // The last computer is removed later, and another one added: no welcome and no question.
        FirstStart(old, some = true).run {
            computers(false); assertEquals(FirstPage.Start, page); assertFalse(fresh)
            computers(true); assertEquals(FirstPage.App, page)
        }
        // Whoever has notifications on already is not asked for them.
        val new = prefs().also { it[AlertPrefs.alerts] = true }
        FirstStart(new, some = false).run {
            assertEquals(FirstPage.Start, page)
            computers(true); assertEquals(FirstPage.Met, page)
            met()
            assertEquals(FirstPage.Setup, page)
            assertEquals(dev.mako.vita.code.settings.PhoneSection.Appearance, setup.section)
            done()
            assertEquals(FirstPage.App, page)
        }
    }

    @Test
    fun `somebody's own words are put in order without an agent`() {
        assertEquals("Fix the cart. Then add a test.", ExampleComputer.tidied(" fix the cart.  then add a test", Locale.ENGLISH))
        assertEquals("", ExampleComputer.tidied("  ", Locale.ENGLISH))
        assertEquals("直して", ExampleComputer.tidied("直して", Locale.JAPANESE))
    }
}

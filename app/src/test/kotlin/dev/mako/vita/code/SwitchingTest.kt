package dev.mako.vita.code

import androidx.activity.BackEventCompat
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How much of the page of [place] can be seen. */
private fun Phone.share(place: Place) = (1f - abs(workspace.passage.away(place.ordinal)) * 2f).coerceIn(0f, 1f)

/** Keep the original frame budget to get into view. A newly composed tab may need a few more
 * frames for the spring to come to rest. Check every frame, including those last few. */
private fun Phone.watch(film: Film, frames: Int, label: String, destination: Place? = null): List<Map<Place, Float>> {
    val samples = ArrayList<Map<Place, Float>>(frames)
    fun sample() {
        frame(16)
        val time = "$label ${samples.size * 16} ms"
        film.shot(time)
        val shares = Place.entries.associateWith(::share)
        assertTrue("$time: $shares", shares.values.count { it > 0f } <= 1)
        samples += shares
    }
    repeat(frames) { sample() }
    if (destination != null) {
        assertTrue("$destination should be in front after $frames frames", share(destination) > 0.9f)
        while (workspace.passage.moving && samples.size < frames + 12) sample()
        assertFalse("$destination is still moving after ${samples.size} frames", workspace.passage.moving)
        assertEquals(1f, share(destination), 0f)
    }
    return samples
}

private fun List<Map<Place, Float>>.steady(what: String) = zipWithNext().forEachIndexed { at, (a, b) -> Place.entries.forEach { assertTrue("$what jumps at ${at * 16} ms: $a, $b", abs(a.getValue(it) - b.getValue(it)) < 0.36f) } }

/** From one place of the whole app to another, frame by frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingTest {
    @Test fun `settings reached by link names its own tab and Back returns to the list underneath`() = workday().use { mac ->
        withTestPhone {
            join(mac)
            follow("vitacode://pull-requests")
            until("Pull requests") { on("Pull requests") }
            follow("vitacode://settings/notifications")
            until("notification settings") { sees("Back") && sees("Notifications") }
            turn(800)
            shot("settings-via-pull-requests")
            assertTrue("the dock follows the page in front", on("Settings"))
            val problems = wrongs()
            assertTrue(problems.joinToString(), problems.isEmpty())
            back()
            until("the original list") { on("Pull requests") && !sees("Back") }
        }
    }

    @Test fun `the dock announces the tab it shows below a detail page`() = workday().use { mac ->
        withTestPhone {
            join(mac)
            workspace.choose(Place.Usage)
            until("Usage") { on("Usage") }
            workspace.fromList.open(Route.Settings(SettingsPages.UsageMore))
            until("the numbers page") { sees("More numbers") && sees("Back") }
            turn(800)
            assertTrue("the dock described itself as Settings", on("Usage"))
            val problems = wrongs()
            assertTrue(problems.joinToString(), problems.isEmpty())
            tap("7 days")
            until("other periods") { sees("30 days") }
            tap("30 days")
            until("a month, without the menu") { sees("30 days") && !sees("7 days") }
            back()
            assertTrue(on("Usage"))
        }
    }

    @Test
    fun `to Usage, back by Back, and turned round in the middle`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(800)

            val out = Film(this, "home-to-usage")
            out.shot("Home")
            places(700)
            val row = stops().last { "Usage" in it.says() }.boundsInRoot.center
            val hand = Hand(this)
            // As long as a tap takes.
            hand.down(row); repeat(5) { frame(16) }; hand.up(row)
            val first = watch(out, 40, "ms", Place.Usage); out.save()
            first.steady("Home to Usage")
            turn(500)

            val home = Film(this, "usage-home-by-back")
            home.shot("Usage")
            back(0)
            val back = watch(home, 30, "ms", Place.Home); home.save()
            back.steady("Usage to Home")
            assertEquals(Place.Home, workspace.place)
            turn(300)

            val round = Film(this, "turned-round")
            workspace.choose(Place.Usage)
            val there = watch(round, 10, "out")
            workspace.choose(Place.Home)
            val here = watch(round, 30, "round", Place.Home); round.save()
            (there + here).steady("turned round")

            val third = Film(this, "sent-on")
            workspace.choose(Place.Usage)
            val some = watch(third, 14, "out")
            workspace.choose(Place.PullRequests)
            val on = watch(third, 36, "on", Place.PullRequests); third.save()
            (some + on).steady("sent on")
            end()
        }
    }
}

/** The way back to Home under a finger. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingHeldTest {
    @Test
    fun `a held back gesture shows the way home, and gives it back`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            go("Usage"); turn(400)
            val film = Film(this, "held")
            activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT))
            val held = (1..12).map { at ->
                activity.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(at * 25f, 900f, at / 12f, BackEventCompat.EDGE_LEFT))
                frame(16); film.shot("held $at"); share(Place.Usage)
            }
            assertTrue("it follows the finger: $held", held.zipWithNext().all { (a, b) -> b <= a } && held.last() in 0.2f..0.6f)
            assertEquals("Usage is still the place", Place.Usage, workspace.place)
            activity.onBackPressedDispatcher.dispatchOnBackCancelled()
            watch(film, 24, "let go", Place.Usage); film.save()
            holdBack(1f); back(500)
            assertTrue(on("Home")); assertEquals(1f, share(Place.Home), 0f)
            end()
        }
    }
}

/** To another place while a page is open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingFromPageTest {
    @Test
    fun `from a page of the settings the page itself goes, and nothing shows beneath it`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            go("Settings"); tap("Notifications"); turn(900)
            assertTrue(workspace.main.top != null)
            val film = Film(this, "from-a-page")
            film.shot("page")
            workspace.goTo(Place.PullRequests)
            val frames = watch(film, 34, "from page", Place.PullRequests)
            frames.forEachIndexed { at, shares ->
                assertEquals("Settings stays hidden at ${at * 16} ms", 0f, shares.getValue(Place.Settings), 0f)
            }
            film.save()
            turn(200)
            assertTrue("the page is gone for good", workspace.main.layers.isEmpty())
            end()
        }
    }
}

/** In a wide window the rail stays, and the list goes with what stands beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingWideTest {
    @Test
    fun `what is open beside a list goes with it, and comes back with it`() = workday().use { mac ->
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(800)
            fun film(name: String, frames: Int = 32, act: () -> Unit) = Film(this, name, columns = 4, scale = 0.4f).run { act(); watch(this, frames, "ms"); save() }
            film("wide-open-from-home") { tap("Clean up the build folder", wait = 0) }
            turn(600)
            assertFalse("the list is beside it: ${spoken()}", "Back" in spoken())
            val approval = "Back to Approval in Clean up the build folder"
            film("wide-home-to-issues") {
                tap("Issues", wait = 0); frame(16)
                assertFalse("the page's Back button never flashes up as it leaves", words().any { "Back" in it && it != approval })
            }
            assertEquals(null, workspace.main.top)
            assertTrue("the bar leads back to the waiting approval", approval in spoken())
            film("wide-issues-to-home") { tap("Home", wait = 0) }
            turn(400)
            assertTrue("the chat is beside it again", workspace.main.top is dev.mako.vita.code.ui.Route.Thread)
            assertEquals("nothing is left over", 1, workspace.main.layers.size)

            // Reverse before the chat has left the screen. Its old layer must not wait forever
            // for the active tab to disappear.
            val chat = workspace.main.top
            workspace.choose(Place.Issues)
            frame(16)
            assertEquals(Place.Home.ordinal, workspace.passage.front)
            workspace.choose(Place.Home)
            turn(1_200)
            assertFalse(workspace.passage.moving)
            assertEquals(chat, workspace.main.top)
            assertEquals("the departing copy was released", 1, workspace.main.layers.size)
            end()
        }
    }
}

/** Dark, with large text, on a small phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingSmallTest {
    @Test
    fun `with little room and large text it is the same`() = workday().use { mac ->
        RuntimeEnvironment.setFontScale(2f)
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(800)
            val film = Film(this, "small-large-text")
            workspace.choose(Place.PullRequests)
            val frames = watch(film, 32, "ms", Place.PullRequests)
            frames.steady("Small screen to Pull requests")
            film.save()
            end()
        }
    }
}

/** Pages and lists keep the width that reads well, in the middle. On a phone that lies on its side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingLandscapeTest {
    @Test
    fun `the list of the settings stands in the middle`() = workday().use { mac ->
        withTestPhone {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            go("Settings"); turn(700); shot("landscape-settings")
            // The first group is Conversations. Workspace is below the fold in landscape.
            val wide = activity.window.decorView.width
            val visible = stops()
            for (name in listOf("Chat", "Threads")) {
                val row = visible.firstOrNull { it.says().substringBefore(", ") == name }?.boundsInRoot
                    ?: throw AssertionError("Missing $name in ${spoken()}")
                assertTrue("$name in the middle: $row of $wide", abs(row.left - (wide - row.right)) < 4f && row.left > wide / 10)
            }
        }
    }
}

/** The same for a page that a link opens on a tablet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwitchingLinkedPageTest {
    @Test
    fun `a page from a link does not stretch over the window`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            follow("vitacode://settings/notifications"); until("the page", 8_000) { hears("Quiet hours") }; turn(900); shot("tablet-linked-page")
            val row = stops().first { it.says().startsWith("Quiet hours") }.boundsInRoot
            assertTrue("$row", row.width <= 680f && abs(row.left - (1100f - row.right)) < 4f)
            end()
        }
    }
}

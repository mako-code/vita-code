package dev.mako.vita.code

import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.first.FirstPrefs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** With the largest text both answers to a request can be scrolled clear of the bar and touched there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDockTest {
    /** Reads on until both answers stand between the clock and the bar. */
    private fun Phone.clear(): List<Rect> {
        val density = activity.resources.displayMetrics.density
        fun answers() = listOf("Decline", "Allow once").mapNotNull { name -> stops().firstOrNull { it.says() == name && it.clicks }?.boundsInRoot }
        repeat(60) {
            val edge = activity.window.decorView.height - workspace.dockTaken
            val now = answers()
            // The field that stays at the upper edge covers what passes below it.
            if (now.size == 2 && now.all { it.bottom <= edge && it.top >= 72 * density && it.height >= 48 * density }) return now
            scroll(60 * density); turn(120)
        }
        throw AssertionError("Never clear of the bar at ${activity.window.decorView.height - workspace.dockTaken}: ${answers()}")
    }

    @Test
    fun `both answers come clear of the bar, with the tour offered and after it was turned down`() = workday().use { mac ->
        mac.remove("ask"); mac.remove("work"); mac.remove("done"); mac.remove("done2")
        with(Phone()) {
            graph.prefs[FirstPrefs.tourGone] = false
            join(mac)
            text(2f)
            until("the request and the offer") { sees("rm -rf build dist") && hears(activity.getString(R.string.first_tour_offer)) }
            turn(900)
            clear(); shot("dock-with-tour")
            assertTrue("${wrongs()}", wrongs().none { "Decline" in it || "Allow once" in it })

            scroll(-20_000f); turn(400)
            tap("Not now", wait = 900)
            until("no offer") { !hears(activity.getString(R.string.first_tour_offer)) }
            clear(); turn(600)
            val (_, allow) = clear(); shot("dock-without-tour")
            Hand(this).tap(allow.center)
            until("one answer") { mac.asked("runtime-request.respond").size == 1 }
            end()
        }
    }
}

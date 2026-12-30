package dev.mako.vita.code

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.ui.Route
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The cards of the tour, walked through and done. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TourTest {
    private val titleIds = intArrayOf(
        CoreR.string.core_tour_bar, CoreR.string.core_tour_thread, CoreR.string.core_tour_answer,
        CoreR.string.core_tour_send, CoreR.string.core_tour_follow, CoreR.string.core_tour_push,
        CoreR.string.core_tour_tools, CoreR.string.core_tour_model,
    )

    private fun Phone.title(at: Int) = activity.getString(titleIds[at])

    private fun Phone.begins() {
        until("the offer") { on("Home") && hears(activity.getString(R.string.first_tour_offer)) }
        turn(500)
        tap(activity.getString(R.string.first_tour_take), wait = 900)
        card(0)
    }

    private fun Phone.card(at: Int) = until("card ${at + 1}", 12_000) { hears(title(at)) && hears(activity.getString(CoreR.string.core_tour_count, at + 1, titleIds.size)) }

    // A real tap can move a few pixels before release. Performing the accessibility
    // action directly would miss a parent intercepting that movement.
    private fun Phone.touchButton(label: String) {
        val at = node(label).boundsInWindow.center
        Hand(this).swipe(at, at + Offset(3f, 2f), steps = 2)
        turn(900)
    }

    /** Somebody with a computer, right after an update. */
    private fun with(phone: Phone, steps: Phone.() -> Unit) = workday().use { mac ->
        try {
            phone.join(mac)
            phone.graph.prefs[FirstPrefs.tourGone] = false
            phone.steps()
        } finally {
            phone.end()
        }
    }

    @Test
    fun `practice polish and undo with helpers off, then learn the chosen send behavior without changing settings`() = with(Phone()) {
        val prefs = graph.prefs
        val help = prefs[DevicePrefs.writingHelp]
        val holdHint = pref("composerHoldHint", false)
        prefs[PlayPrefs.pet] = Pet.Kelp
        prefs[DevicePrefs.followUp] = FollowUp.Queue
        prefs[DevicePrefs.writingHelp] = help.copy(on = false)
        begins()
        repeat(3) { touchButton("Next") }
        card(3)
        until("local example") { hears(word(CoreR.string.core_tour_polish_off)) && hears(word(R.string.first_ex_rough)) }
        assertFalse(hears("Live progress"))
        shot("tour-no-helpers")
        touchButton("Try polish")
        until("the example changed the draft") { hears("Undo rewrite") && sees("Restore unsent drafts when the app restarts.") }
        shot("tour-practice")
        touchButton("Undo rewrite")
        until("the original words") { hears(word(R.string.first_ex_rough)) }
        touchButton("Next")
        card(4)
        assertTrue(hears(word(CoreR.string.core_tour_queue_line)))
        assertTrue("the next message will wait", hears("Queue"))
        assertFalse(prefs[holdHint])
        touchButton("Leave the tour")
        assertEquals(Pet.Kelp, prefs[PlayPrefs.pet])
        assertEquals(help.copy(on = false), prefs[DevicePrefs.writingHelp])

        prefs[FirstPrefs.tourGone] = false
        prefs[DevicePrefs.followUp] = FollowUp.Steer
        prefs[DevicePrefs.writingHelp] = help.with(SmartFeature.Polish) { it.copy(on = false) }
        begins()
        repeat(3) { touchButton("Next") }
        card(3)
        assertTrue(hears(word(CoreR.string.core_tour_polish_off)))
        touchButton("Next")
        until("steer reminder") { hears(word(CoreR.string.core_tour_steer_line)) }
        assertTrue("the current turn accepts steering", hears("Steer the agent"))
        assertFalse(hears(title(3)) || prefs[holdHint])
    }

    @Test
    fun `Next leads through the whole tour, Back one step, and the end leads home`() = with(Phone()) {
        begins()
        for (at in titleIds.indices) {
            if (at > 0) touchButton("Next")
            card(at)
            turn(1_200)
            val blocked = wrongs().filter { "is read at" in it }
            assertTrue("Step ${at + 1}: $blocked", blocked.isEmpty())
            shot("tour-${at + 1}")
        }
        back(900); card(titleIds.lastIndex - 1)
        tap("Next", wait = 900); card(titleIds.lastIndex)
        touchButton("Done")
        until("one's own Home") { on("Home") && !hears("Sample workspace") }
        assertFalse("offered once", hears(activity.getString(R.string.first_tour_offer)))
    }

    @Test @Config(sdk = [33])
    fun `everything can be tried, and Next goes on whatever stands open`() = with(Phone()) {
        begins()
        assertEquals("one's own bar is out of reach below: ${spoken()}", 1, spoken().count { it == "New thread" })
        samplePlaces(); assertTrue("Next stays within reach", "Next" in spoken() && "Leave the tour" in spoken()); assertFalse("only its buttons", hears(title(0))); shot("tour-places")
        touchButton("Next"); card(1); assertFalse("the places are folded away", hears("Pull requests"))

        hold("Keep unsent drafts"); turn(900); assertTrue("Next" in spoken()); assertFalse(hears(title(1))); shot("tour-menu")
        back(900); card(1); turn(1_500); card(1)
        hold("Keep unsent drafts"); turn(900); tap("Next", wait = 900); card(2); assertFalse("the menu is closed", hears("Snooze")); turn(900)

        // Done or not, nobody is pushed on.
        tap("Allow once"); turn(3_000); card(2)
        tap("Next", wait = 900); card(3); turn(900)
        polishes()
        until("the example rewrite", 5_000) { sees("Restore unsent drafts when the app restarts.") }
        turn(600); card(3); shot("tour-polished")
        assertTrue("the words are in order: ${words()}", sees("Restore unsent drafts when the app restarts."))

        tap("Next", wait = 900); card(4); turn(900)
        assertTrue(hears(word(CoreR.string.core_tour_steer_line)))
        tap("Next", wait = 900); card(5); turn(900)
        val hand = Hand(this); val high = 34 * 2.625f
        hand.down(Offset(900f, high)); repeat(16) { hand.move(Offset(900f - 45f * (it + 1), high)) }; hand.up(Offset(180f, high)); turn(1_200)
        assertTrue("the next chat is there: ${spoken()}", hears("New start page") || (workspace.main.top as? Route.Thread)?.threadId != null); card(5); shot("tour-pushed")

        tap("Next", wait = 1_200); card(6); turn(900); assertTrue("back in the chat of the tour", hears("Keep unsent drafts"))
        tap("Next", wait = 900); card(7); turn(900)
        tap(spoken().last { it.startsWith("Model") }, wait = 900); assertTrue("the card of the models leaves it within reach", "Done" in spoken()); shot("tour-model")
        back(900); card(7)
        tap("Done", wait = 1_200)
        until("one's own Home") { on("Home") && !hears("Sample workspace") }
    }

    @Test @Config(sdk = [34])
    fun `only what a step is about stands in the light, also after it was answered`() = with(Phone()) {
        begins(); turn(1_200)
        fun lit(which: String, vararg dark: String) {
            assertTrue("$which is lit: ${bright(which)}", bright(which) > 0.88f)
            for (one in dark) assertTrue("$one rests: ${bright(one)}", bright(one) < 0.75f)
        }
        tap("Next", wait = 900); card(1); turn(1_500)
        lit("Keep unsent drafts", "New start page", "Clean up the build folder", "Finished recently")
        tap("Next", wait = 900); card(2); turn(1_500)
        lit("Clean up the build folder", "Keep unsent drafts", "Finished recently")
        lit("Allow once")
        tap("Allow once"); turn(2_000)
        shot("tour-answered")
        lit("Clean up the build folder", "Keep unsent drafts", "New start page", "Finished recently")
        // The agent goes on and is done, and its thread goes where the finished ones are.
        until("it is done") { sees("Finished recently") && height("Clean up the build folder") > height("Finished recently") }
        turn(2_000); shot("tour-answered-done")
        lit("Clean up the build folder", "Keep unsent drafts", "New start page")
        tap("Next", wait = 900); card(3); turn(1_500)
        lit("Testing draft recovery")
    }

    @Test @Config(sdk = [35])
    fun `a thread in the tour can be settled and put to sleep, as the card says`() = with(Phone()) {
        begins(); tap("Next", wait = 900); card(1); turn(900)
        hold("Keep unsent drafts"); turn(900)
        assertTrue("${spoken()}", hears("Snooze") && hears("Pin") && hears("Settle"))
    }

    @Test @Config(sdk = [31], qualifiers = "w891dp-h411dp-land-420dpi")
    fun `sideways the card covers neither what is lit nor its buttons`() = with(Phone()) {
        // The clock above and the bar of Android below, as on a real one.
        ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 74, 0, 0)).setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 63)).build())
        turn(300); begins(); turn(900)
        for (at in 1..titleIds.lastIndex) {
            tap("Next", wait = 900); card(at)
            if (at == 2) until("the approval choices") { places("Allow once").isNotEmpty() && places("Decline").isNotEmpty() }
            turn(1_500); shot("tour-low-${at + 1}")
            val card = places(title(at)).last()
            if (at == 2) for (button in listOf("Decline", "Allow once")) assertTrue("$button at ${places(button)}, the card at $card", places(button).any { it.top > 74f && it.bottom < card.top })
        }
        tap("Done", wait = 1_200)
    }

    private fun Phone.node(words: String) = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        .last { node -> node.layoutInfo.isPlaced && node.boundsInRoot.height > 0f && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } }
    private fun Phone.height(words: String) = node(words).boundsInRoot.top

    /** The brightest spot of these [words], from 0 to 1. */
    private fun Phone.bright(words: String): Float {
        val at = node(words).boundsInWindow
        val root = activity.window.decorView
        val picture = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
        var best = 0f
        for (y in at.top.toInt()..<at.bottom.toInt().coerceAtMost(picture.height)) for (x in at.left.toInt()..<at.right.toInt().coerceAtMost(picture.width)) best = maxOf(best, android.graphics.Color.luminance(picture.getPixel(x, y)))
        // As the eye sees it.
        return Math.cbrt(best.toDouble()).toFloat()
    }

    /** Holds the white button, as TalkBack does it. */
    private fun Phone.polishes() {
        val button = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.last { node ->
            node.config.getOrNull(SemanticsActions.OnLongClick) != null && node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == "Steer the agent" }
        }
        button.config[SemanticsActions.OnLongClick].action!!()
        turn(300)
    }
}

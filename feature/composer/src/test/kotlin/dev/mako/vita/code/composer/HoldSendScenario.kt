package dev.mako.vita.code.composer

import android.view.MotionEvent
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Words = "can u make the settings page also fast like the list and check it on the phone pls"
private const val Clear = "Make the settings page scroll as smoothly as the list does now, and measure it on the phone."

/** How long the phone itself takes for a long press. What is shorter is a tap. */
private val Long = android.view.ViewConfiguration.getLongPressTimeout()

/** Lets the screen draw for [ms] of its own time, which is what a press goes by. */
private fun Stage.draws(ms: Int) = repeat(ms / 16) { turn(1) }

/** Press and hold Send, with a finger and by the clock. */
internal class HoldSendTest : CardTest() {
    private fun sent() = mac.asked("message.dispatch").size
    private fun polished() = smart.asked.count { it.second == Words }

    private fun hold(ms: Int, release: Boolean = true) = with(stage) {
        val at = place("Send").center
        finger(MotionEvent.ACTION_DOWN, at.x, at.y); draws(ms)
        if (release) finger(MotionEvent.ACTION_UP, at.x, at.y)
    }

    @Test
    fun `a tap sends, a hold polishes, and what lies between does neither`() = with(stage) {
        offer(Three); open(); type(Words); turn(400); assertTrue("it is said once", sees("Press and hold Send to polish your words.")); shot("hint")
        val before = polished()
        hold(Long + 60); turn(700); assertEquals("let go too early", 0, sent()); assertTrue("it says so", sees("Not sent yet. Tap to send, hold longer to polish.")); shot("neither"); assertEquals(before, polished()); assertEquals(Words, draft().string); assertTrue(canTap("Send"))

        // Android takes the finger away for a swipe back that began on the button. Nobody tapped.
        for (ms in listOf(60, 300)) { place("Send").center.let { finger(MotionEvent.ACTION_DOWN, it.x, it.y); draws(ms); finger(MotionEvent.ACTION_CANCEL, it.x, it.y) }; turn(600); assertEquals("taken away after $ms ms", 0, sent()); assertEquals(before, polished()); assertTrue(canTap("Send")) }

        // The finger still rests on it when the light goes out, and lifting it sends nothing.
        strip("hold-send", 48) { hold(0, release = false) }; assertEquals(before + 1, polished()); assertTrue(canTap("Cancel"))
        val at = place("Cancel").center; finger(MotionEvent.ACTION_UP, at.x, at.y); strip("hold-works", 64) { }
        assertEquals(0, sent()); assertFalse("the hint has done its work", sees("Press and hold Send to polish your words."))
        strip("hold-arrives", 80) { smart.finishes("polish:" + dev.mako.vita.code.data.Drafts.thread(host.id, "t"), Clear) }
        until("the new words") { draft().string == Clear }; turn(900); shot("polished"); assertTrue(canTap("Undo") && canTap("Send"))
        tap("Undo"); until("back") { draft().string == Words }; turn(700)

        // A finger that slides off the button wanted neither.
        val from = place("Send").center
        finger(MotionEvent.ACTION_DOWN, from.x, from.y); draws(100); finger(MotionEvent.ACTION_MOVE, from.x - 300, from.y - 300); turn(600); finger(MotionEvent.ACTION_UP, from.x - 300, from.y - 300); turn(300)
        assertEquals(0, sent()); assertEquals(before + 1, polished())

        // While it works, the button stops it. The words are the user's own.
        hold(700); assertTrue(canTap("Cancel")); touched("Cancel"); turn(500); assertEquals(Words, draft().string); assertEquals("cancel", smart.asked.last().second); assertEquals(0, sent())

        // Without polishing a long press is a press like any other.
        graph.prefs[DevicePrefs.writingHelp] = graph.prefs[DevicePrefs.writingHelp].with(SmartFeature.Polish) { it.copy(on = false) }; turn(300)
        hold(700); until("it went") { sent() == 1 }; assertEquals(Words, mac.asked("message.dispatch").single()["text"].str())
    }
}

internal class TapSendTest : CardTest() {
    @Test
    fun `a tap sends, also a slow one`() = with(stage) {
        offer(Three); open(); type(Words); turn(400); val at = place("Send").center
        finger(MotionEvent.ACTION_DOWN, at.x, at.y); draws(Long - 50); finger(MotionEvent.ACTION_UP, at.x, at.y)
        until("it went") { mac.asked("message.dispatch").size == 1 }; assertEquals(Words, mac.asked("message.dispatch").single()["text"].str())
    }
}

internal class TwoHelpsTest : CardTest() {
    @Test
    fun `two kinds of help, each on its own tile`() = with(stage) {
        now.missed = false
        mac.thread("t", """{"latestRunId":"r1","latestRunCompletedAt":"${dev.mako.vita.code.testing.StandInMac.Then}","modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}""", "{${dev.mako.vita.code.testing.StandInMac.Finished}}")
        show { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) { ChatDock(host.id, "t", host.thread("t"), now) } }
        until("the sign") { canTap("Help with writing") }; turn(400)
        strip("help-open") { touched("Help with writing") }; turn(500); shot("help")
        assertTrue(sees("What happened and what comes next") || spoken().any { "What happened and what comes next" in it })
        pressBack()

        // While the agent works no reply can be drafted. The pen does what it did before, and the tile says why it waits.
        val pen = place("Help with writing"); val asked = smart.asked.size
        mac.thread("t", """{"activeRunId":"r1","status":"running","activityRunStatus":"running"}""", "{${dev.mako.vita.code.testing.StandInMac.Running}}"); until("it works") { canTap("Stop") }; turn(700)
        assertEquals("the pen has not moved", pen.left, place("Help with writing").left, 1f); assertFalse(canTap("Catch me up") || canTap("Draft a reply"))
        touched("Help with writing"); turn(500); shot("help-waits"); assertTrue("${spoken()}", spoken().any { it == "Draft a reply. When the agent is done" })
        place("Draft a reply").center.let { finger(MotionEvent.ACTION_DOWN, it.x, it.y); draws(60); finger(MotionEvent.ACTION_UP, it.x, it.y) }; turn(500); assertEquals("nothing else is done in its place", asked, smart.asked.size)
        pressBack(); turn(400)
        mac.thread("t", """{"activeRunId":null,"status":"completed","activityRunStatus":null}""", "{${dev.mako.vita.code.testing.StandInMac.Finished}}"); until("it is done") { !canTap("Stop") }; turn(700)

        // With one of them switched off, the sign does the other one at once.
        graph.prefs[DevicePrefs.writingHelp] = graph.prefs[DevicePrefs.writingHelp].with(SmartFeature.CatchUp) { it.copy(on = false) }; turn(500)
        assertFalse(canTap("Help with writing")); assertTrue(canTap("Draft a reply")); tap("Draft a reply"); until("it writes") { smart.asked.last().second == "draft" }
        smart.finishes(dev.mako.vita.code.data.Drafts.thread(host.id, "t"), "Yes."); until("it stands there") { draft().string == "Yes." }; draft().clear(); turn(700)
        graph.prefs[DevicePrefs.writingHelp] = graph.prefs[DevicePrefs.writingHelp].with(SmartFeature.CatchUp) { it.copy(on = true) }.with(SmartFeature.Reply) { it.copy(on = false) }; turn(500)
        assertTrue(canTap("Catch me up")); assertFalse(canTap("Help with writing"))
        graph.prefs[DevicePrefs.writingHelp] = dev.mako.vita.code.data.WritingHelp()
    }

}

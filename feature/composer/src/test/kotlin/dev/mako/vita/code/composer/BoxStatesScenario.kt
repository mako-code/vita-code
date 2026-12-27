package dev.mako.vita.code.composer

import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val Model = """"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude""""
private const val Done = """"latestRunId":"r1","latestRunCompletedAt":"${StandInMac.Then}""""

/** The box of a thread nobody works on: one line that says how it stands, until somebody writes. */
internal class RestsTest : CardTest() {
    private fun asked(type: String) = mac.asked(type).size

    @Test
    fun `a settled thread rests in one line, opens under a finger, and can be reopened`() = with(stage) {
        offer(Three); open("{$Model,$Done}", "{${StandInMac.Finished}}"); val whole = place("Reply").height; shot("rests-usual")
        mac.thread("t", """{$Model,$Done,"settledOverride":"settled","settledAt":"${StandInMac.Then}"}""", "{${StandInMac.Finished}}")
        until("it says so") { sees("Settled") && canTap("Reopen") }; turn(900); shot("rests-settled")
        assertFalse("nothing of the box is left: ${words()}", words().any { it.startsWith("Model:") && place(it).height > whole * 3 }); assertFalse(canTap("Send"))

        // Whoever touches it wants to write.
        touched("Settled"); keyboard(true); turn(900); shot("rests-settled-writing"); assertTrue("${words()}", sees("Reply")); assertFalse(sees("Settled"))
        type("One more thing"); turn(400); assertTrue(canTap("Send"))
        type(""); keyboard(false); turn(900); assertTrue("it rests again", sees("Settled") && canTap("Reopen"))
        strip("rests-opens", 48) { tap("Reopen") }; until("asked") { asked("thread.unsettle") == 1 }; assertEquals("user", mac.asked("thread.unsettle").single()["reason"].str())
        mac.thread("t", "{$Model,$Done}", "{${StandInMac.Finished}}"); until("the box is back") { sees("Reply") && !sees("Settled") }

        // Asleep, and awake again.
        val later = java.time.Instant.now().plusSeconds(7_300)
        mac.thread("t", """{$Model,$Done,"snoozedUntil":"$later","snoozedAt":"${java.time.Instant.now()}"}""", "{${StandInMac.Finished}}")
        until("it sleeps") { sees("Snoozed") && canTap("Wake") }; turn(700); shot("rests-asleep"); tap("Wake"); until("asked") { asked("thread.unsnooze") == 1 }

        // While an agent works there is nothing to rest.
        mac.thread("t", """{$Model,"settledOverride":"settled"}""", "{${StandInMac.Running}}"); until("it works") { !sees("Settled") && !canTap("Wake") }
    }
}

/** Every state of the box in one look, for the eye. */
@RunWith(PicturesOnRequest::class)
internal abstract class BoxLook(private val look: String) : CardTest(look) {
    @Test
    fun `every state`() = with(stage) {
        val name = "box-" + look.replace(Regex("[^A-Za-z0-9.]+"), "-").trim('-').ifEmpty { "dark" }
        offer(Three); open("{$Model,$Done}", "{${StandInMac.Finished}}"); shot("$name-1-usual")
        mac.thread("t", """{$Model,$Done,"settledOverride":"settled","settledAt":"${StandInMac.Then}"}""", "{${StandInMac.Finished}}"); until("settled") { words().any { "Reopen" in it } }; turn(900); shot("$name-2-settled")
        smart.tells("Checking the settings page and measuring how long it takes to open"); mac.thread("t", "{$Model}", "{${StandInMac.Running}}"); until("the line") { sees("Checking the settings") }; turn(1_400); shot("$name-3-working")
        smart.tells(null); mac.thread("t", "{$Model,$Done}", "{${StandInMac.Finished}}"); until("at rest") { sees("Reply") }
        type("can u make the settings page also fast like the list and check it on the phone pls"); turn(500); tap("Send", long = true); turn(420); shot("$name-4-polish"); turn(500); shot("$name-5-polish"); turn(900); shot("$name-6-polish")
        tap("Cancel"); draft().clear(); turn(700)
    }
}

internal class BoxDark : BoxLook("")
internal class BoxLight : BoxLook("light")

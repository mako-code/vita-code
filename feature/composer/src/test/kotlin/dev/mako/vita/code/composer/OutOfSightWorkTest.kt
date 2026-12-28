package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Status = "subscribeVcsStatus"
private const val Clones = "subscribeProjectClones"
private const val Suggestion = "orchestration.subscribePromptSuggestion"

/** The computer stays connected while the app is out of sight. What only the bar shows is not followed then. */
internal class OutOfSightWorkTest : StandInTest(make = { StandInMac("""{"projectCloneTracking":true}""") }) {
    private fun branch(name: String) = json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"$name"}}""")
    private fun cloning(percent: Int) = JsonArray(listOf(json("""{"projectId":"p","phase":"running","stage":"receiving","percent":$percent}""")))
    private fun followed(vararg streams: String) = streams.map(mac::followed)

    @Test
    fun `a new thread follows its folder and its clone only while it is seen`() = with(stage) {
        mac.answers[Status] = { branch("main") }
        mac.answers[Clones] = { cloning(10) }
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the branch and the clone") { sees("main") && sees("10") && followed(Status, Clones) == listOf(1, 1) }
        sleep {
            until("nobody follows them") { followed(Status, Clones) == listOf(0, 0) }
            assertEquals("the computer is still there", Link.Online, host.link.value)
            assertTrue("what was known stays: ${words()}", sees("main") && sees("10"))
            mac.answers[Status] = { branch("payments") }
            mac.answers[Clones] = { cloning(60) }
        }
        until("what came meanwhile") { sees("payments") && sees("60") }
        assertEquals("each is followed once", listOf(1, 1), followed(Status, Clones))
    }

    @Test
    fun `a chat follows its suggestion only while it is seen`() = with(stage) {
        mac.answers[Suggestion] = { json("""{"runId":"r1","text":"Now write the tests"}""") }
        mac.config = JsonObject(mac.config + ("settings" to json("""{"promptSuggestionsEnabled":true}""")))
        thread(host, "t"); until("the suggestion") { sees("Now write the tests") && mac.followed(Suggestion) == 1 }
        sleep {
            until("nobody follows it") { mac.followed(Suggestion) == 0 }
            assertEquals("the computer is still there", Link.Online, host.link.value)
            assertTrue("what was known stays: ${words()}", sees("Now write the tests"))
            mac.answers[Suggestion] = { json("""{"runId":"r1","text":"Now open a pull request"}""") }
        }
        until("the newest one") { sees("Now open a pull request") }
        assertEquals("it is followed once", 1, mac.followed(Suggestion))
    }
}

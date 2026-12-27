package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.formatReference
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

private const val At = StandInMac.Then

/** The box itself: what the button does, what the menus offer, what a draft remembers, and how a model is chosen. */
internal class ComposerScenario : StandInTest() {
    private fun providers(vararg all: String) { mac.config = JsonObject(mac.config + ("providers" to JsonArray(all.map(::json)))); stage.turn(400) }
    private fun running(more: String = "") = """{${StandInMac.Running.replace("\"startedAt\"", "\"activeAttemptId\":\"at\",\"startedAt\"")},"providerSessions":[{"id":"s","status":"running","capabilities":{"turns":{"supportsInterrupt":true,"supportsActiveSteering":true,"supportsSteeringByInterruptRestart":true}}}],"providerTurns":[{"id":"pt","runAttemptId":"at","providerThreadId":"n1","status":"running"}]$more}"""

    @Test
    fun `button, menus, drafts and models`() = with(stage) {
        providers(StandInMac.provider("codex", "codex", "Codex", """"slashCommands":[{"name":"compact","description":"Makes room"},{"name":"review","description":"Looks at changes"},{"name":"tidy","description":"From the server"}],
            "skills":[{"name":"tidy","description":"The same as a command","path":"/s/a.md","enabled":true,"userInvocable":true},{"name":"deploy","description":"Ships it","path":"/s/b.md","enabled":true,"userInvocable":true},{"name":"hidden","path":"/s/c.md","enabled":true,"userInvocable":false}]"""))
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }

        // The command menu.
        for (command in listOf("/model", "/secret", "/side", "/btw", "/clear", "/fork", "/compact", "/review")) { type(command.take(4)); until(command) { command in words() } }
        type("/tid"); until("the skill") { "skill:tidy" in words() }; assertFalse("a command named like a skill shows once", "/tidy" in words())
        type("/depl"); until("the skill") { "skill:deploy" in words() }; type("/hid"); turn(400); assertFalse("skill:hidden" in words())
        type("Ask /rev"); turn(400); assertFalse("the agent's own only start a message", sees("/review"))
        type("/revi"); until("one") { sees("/review") }; tap("/review", first = true); assertEquals("/review ", draft().string)
        type("Now /model"); until("the command") { sees("/model") }; tap("/model", first = true)
        until("the models") { sees("Find a model") }; assertEquals("Now", draft().string.trim()); pressBack()

        // References: known ones count, a lost record says so, and an unknown kind travels unchanged.
        draft().clear(); attach("doc.txt"); val file = draft().files.single()
        until("up") { mac.stored.isNotEmpty() }
        type("Nothing"); until("its file goes with it") { draft().liveFiles().isEmpty() }
        type("See ${formatReference("terminal", "gone", "Terminal")} "); until("it is lost") { sees("unavailable") }
        val strange = json("""{"version":1,"kind":"hologram","contextId":"holo","label":"Hologram","depth":{"a":[1,2]}}""")
        draft().clear(); draft().remember(strange); type("Look ${formatReference("hologram", "holo", "Hologram")} "); tap("Send")
        until("sent") { mac.asked("message.dispatch").size == 1 }
        assertTrue(strange.toString() in mac.asked("message.dispatch").single().toString())
        draft().insert("A template"); assertEquals("A template", draft().string.trim())

        // What the button does.
        mac.thread("t", parts = running()); draft().clear(); until("stop") { canTap("Stop") }
        type("More"); until("steer") { canTap("Steer") || canTap("Steer the agent") }
        tap(if (canTap("Steer")) "Steer" else "Steer the agent"); until("sent") { mac.asked("message.dispatch").size == 2 }
        graph.prefs[DevicePrefs.followUp] = FollowUp.Queue; type("Later"); until("queue") { canTap("Queue") }; tap("Queue")
        until("sent") { mac.asked("message.dispatch").size == 3 }
        turn(300); tap("Stop"); until("it asks once") { sees("Stop agent?") }; tap("Stop"); until("asked") { mac.asked("run.interrupt").isNotEmpty() }
        assertEquals("r1", mac.asked("run.interrupt").single()["runId"].str())
        closeSheets()

        // Stopping while its folder is still being prepared ends the preparing.
        mac.answers["worktreeSetup.cancel"] = { JsonObject(emptyMap()) }
        mac.thread("t", parts = """{"runs":[{"id":"r5","ordinal":5,"status":"preparing","userMessageId":"u1","requestedAt":"$At"}],"messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$At","updatedAt":"$At"}]}""")
        turn(400); tap("Stop"); turn(400); if (sees("Stop agent?")) tap("Stop")
        until("cancelled") { mac.asked("worktreeSetup.cancel").isNotEmpty() }; assertEquals(1, mac.asked("run.interrupt").size)
        closeSheets()

        // An agent that does not react.
        fun stop(more: String) = ""","runtimeRequests":[],"turnItems":[{"id":"x1","type":"run_interrupt_request","threadId":"t","runId":"r1","ordinal":4,"status":"in_progress","updatedAt":"$At"$more}]"""
        mac.thread("t", parts = running(stop(""))); until("stopping") { sees("Stopping…") }
        mac.answers["orchestration.forceStopThread"] = { JsonObject(emptyMap()) }
        mac.thread("t", parts = running(stop(""","unresponsiveAt":"$At""""))); until("it does not react") { sees("The agent is not responding to Stop.") }
        tap("Force stop"); until("it asks") { sees("Force stop the agent?") }; tap("Force stop"); until("asked") { mac.asked("orchestration.forceStopThread").isNotEmpty() }
        closeSheets()

        // A subagent's thread only shows.
        mac.thread("sub", """{"title":"Helper","lineage":{"relationshipToParent":"subagent","parentThreadId":"t"}}""", "{${StandInMac.Finished}}")
        thread(host, "sub"); until("read only") { sees("Worked for ") && canTap("Return") }; assertFalse(sees("Ask anything"))

        // Agents that can't be used, and ones that need attention.
        mac.thread("t", parts = "{${StandInMac.Finished}}"); thread(host, "t"); draft().clear()
        providers(StandInMac.provider("codex", "codex", "Codex", """"compatibilityAdvisory":{"status":"broken","message":"This Codex can't be used. Update it."}"""))
        until("the advice") { sees("This Codex can't be used. Update it.") }
        providers(StandInMac.provider("codex", "codex", "Codex").replace("\"authenticated\"", "\"unauthenticated\""))
        until("signed out") { sees("Choose a model") }; type("Go"); turn(200)
        assertFalse(canTap("Send") && draft().string.isEmpty())
        type("")

        // All models.
        val many = json(StandInMac.provider("codex", "codex", "Codex")) + ("models" to json("""{"m":[
            {"slug":"m","name":"Model One","isDefault":true,"capabilities":{"optionDescriptors":[{"id":"effort","type":"select","label":"Effort","options":[{"id":"low","label":"Low"},{"id":"ultrathink","label":"Ultrathink"},{"id":"high","label":"High","isDefault":true}],"promptInjectedValues":["ultrathink"]},{"id":"fastMode","type":"boolean","label":"Fast mode"}]}},
            {"slug":"n","name":"Model Two"},{"slug":"old","name":"Ancient","isLegacy":true}]}""")["m"]!!)
        providers(JsonObject(many).toString(), StandInMac.provider("other", "claudeAgent", "Claude"))
        tap("Model:", exact = false); until("the card") { sees("All models") }; tap("All models"); until("all of them") { sees("Find a model") }; turn(500); shot("models")
        assertFalse("old ones are folded", sees("Ancient"))
        mac.answers["server.updateSettings"] = { JsonObject(emptyMap()) }
        tap("Add Model Two to favorites"); until("asked") { mac.asked("server.updateSettings").isNotEmpty() }
        tap("Find a model"); turn(300); type("two", into = "Find a model"); until("found") { sees("Model Two") }
        type("zebra", into = "Find a model"); until("nothing") { sees("No model matches “zebra”.") }; type("two", into = "Find a model"); until("found") { sees("Model Two") }
        tap("Model Two"); until("saved") { mac.asked("thread.model-selection.set").isNotEmpty() }
        assertEquals("n", mac.asked("thread.model-selection.set").last()["modelSelection"].obj()!!["model"].str())
        pressBack()

        // Drafts come back after the app was gone, each with its own.
        type("Unfinished business"); draft().runtimeMode = "auto"; awaitSaved("Unfinished business", "auto")
        val again = Graph(RuntimeEnvironment.getApplication(), scope)
        wait { while (again.drafts.open(Drafts.thread(host.id, "t")).string.isEmpty()) kotlinx.coroutines.delay(50) }
        assertEquals("Unfinished business", again.drafts.open(Drafts.thread(host.id, "t")).string)
        assertEquals("auto", again.drafts.open(Drafts.thread(host.id, "t")).runtimeMode)
        assertEquals("", again.drafts.open(Drafts.thread(host.id, "sub")).string)

        // A computer with nothing on it yet.
        show { NewThreadScreen(Route.NewThread(host.id, null)) }; until("a new task") { sees("What should happen?") && sees("Project: Shop") }
    }
}

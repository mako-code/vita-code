package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val Careful = """{"settings":{"defaultRuntimeMode":"approval-required"},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}"""

/** A task written while its computer has not said what agents may do there. */
internal class UnknownRightsTest : StandInTest() {
    private fun waiting() = stage.graph.outbox.entries.value.single().message!!

    private fun queue(text: String) = with(stage) {
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("it says so") { sees("The task is sent once it is back.") }
        type(text); tap("Queue")
        until("it is kept") { graph.outbox.entries.value.size == 1 }
    }

    @Test
    fun `a task takes along the rights that were known, and none that the phone made up`() = with(stage) {
        mac.config = json(Careful)
        mac.answers["orchestration.launchThread"] = { json("{}") }
        until("the setting is here") { host.config.value?.settings?.get("defaultRuntimeMode").str() == "approval-required" }

        // The computer goes away. What it said before stands on the screen and goes along.
        mac.away = true
        until("away") { host.link.value != Link.Online }
        queue("Known")
        assertEquals("approval-required", waiting().runtimeMode)
        wait { graph.outbox.discard(graph.outbox.entries.value.single().id) }

        // After a new start of the app nothing is known of it.
        pretend<ServerConfig?>(host, "_config") { null }
        queue("Unknown")
        val task = waiting()
        assertNull("nobody chose them", task.runtimeMode)

        // It is back. Whether the task starts by itself or comes back to be sent again, it has no more than the computer gives.
        mac.away = false; host.wake()
        until("it went out or came back", 30_000) { graph.outbox.entries.value.isEmpty() }
        assertEquals(emptyList<String?>(), mac.asked("orchestration.launchThread").map { it["runtimeMode"].str() }.filter { it != "approval-required" })
        assertNull(graph.drafts.open(Drafts.task(task.messageId)).runtimeMode)

        // A plan for later has to name the rights, so there is none before the computer has said them.
        until("connected again") { host.link.value == Link.Online }
        pretend<ServerConfig?>(host, "_config") { null }
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the rows") { sees("Start: Now") }
        tap("Start: Now"); until("the times") { sees("When should it start?") }
        assertTrue("${words()}", sees("has to be connected to plan a time."))
    }
}

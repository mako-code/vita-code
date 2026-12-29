package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A new task for a computer that this start of the app has not reached yet. */
internal abstract class TaskBeforeTest(private val settings: String = "{}") : WritingTest({
    StandInMac("""{"oneTimeSchedules":true}""").apply { projects = listOf("""{"id":"p","title":"Shop","workspaceRoot":"/Users/sam/shop","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","repositoryIdentity":{"canonicalKey":"github.com/o/r"}}""") }
}) {
    protected val task get() = stage.graph.drafts.open("task:away")

    protected fun apart() = with(stage) {
        mac.config = json("""{"settings":$settings,"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isDefault":true},{"slug":"haiku","name":"Claude Haiku 5.5"}]""")}]}""")
        turn(200)
        mac.answers["orchestration.launchThread"] = { json("{}") }
        mac.away = true; until("out of reach") { host.link.value != Link.Online }
        // As after a start: the list is saved, and what its agents can do is not.
        pretend<ServerConfig?>(host, "_config") { null }
    }

    protected fun queue() = with(stage) {
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "task:away")) }
        until("the page") { canTap("Queue") }; tap("Queue"); until("it waits") { opened.lastOrNull() is Route.Thread }
    }

    protected fun sent() = with(stage) {
        mac.away = false
        until("it starts", 40_000) { mac.asked("orchestration.launchThread").isNotEmpty() || graph.outbox.entries.value.isEmpty() }
        mac.asked("orchestration.launchThread").single()
    }
}

internal class TaskBeforeItsComputerTest : TaskBeforeTest() {
    @Test
    fun `it starts with the usual model`() = with(stage) {
        apart(); task.setText("Tidy the build folder"); queue()
        assertEquals("opus", sent()["modelSelection"].obj()!!["model"].str())
    }
}

internal class ChosenBeforeItsComputerTest : TaskBeforeTest() {
    @Test
    fun `it keeps the model that was chosen for it`() = with(stage) {
        apart(); task.setText("Tidy the build folder"); task.model = ModelSelection("claude", "haiku"); queue()
        assertEquals("haiku", sent()["modelSelection"].obj()!!["model"].str())
    }
}

internal class RetiredBeforeItsComputerTest : TaskBeforeTest() {
    @Test
    fun `a chosen model that is gone gives way to the usual one`() = with(stage) {
        apart(); task.setText("Tidy the build folder"); task.model = ModelSelection("claude", "retired"); queue()
        assertEquals("opus", sent()["modelSelection"].obj()!!["model"].str())
    }
}

internal class MissingAccountBeforeItsComputerTest : TaskBeforeTest() {
    @Test
    fun `a missing account returns the exact draft rather than sending through another provider`() = with(stage) {
        apart()
        val account = ModelSelection("gone", "opus")
        task.setText("Keep this local"); task.model = account
        queue()
        val message = graph.outbox.entries.value.single().message!!
        mac.away = false
        until("the rejected task is restored", 40_000) { graph.outbox.entries.value.isEmpty() }
        val returned = graph.drafts.open(Drafts.task(message.messageId))
        assertEquals("Keep this local", returned.string)
        assertEquals(account, returned.model)
        assertTrue(mac.asked("orchestration.launchThread").isEmpty())
    }
}

internal class DefaultBeforeItsComputerTest : TaskBeforeTest(
    """{"defaultModelSelection":{"instanceId":"claude","model":"haiku"}}"""
) {
    @Test
    fun `a task written while offline uses the default received on reconnect`() = with(stage) {
        apart(); task.setText("Run tests"); queue()
        assertEquals("haiku", sent()["modelSelection"].obj()!!["model"].str())
    }
}

internal class WorktreeBeforeItsComputerTest : TaskBeforeTest("""{"defaultThreadEnvMode":"worktree","newWorktreesStartFromOrigin":true}""") {
    @Test
    fun `it works where new tasks there work`() = with(stage) {
        apart(); task.setText("Tidy the build folder"); queue()
        assertEquals("""{"type":"worktree","baseRef":"HEAD","startFromOrigin":true}""", sent()["workspaceStrategy"].toString())
    }
}

internal class PlannedBeforeItsComputerTest : TaskBeforeTest() {
    @Test
    fun `one with a time does not go out without it`() = with(stage) {
        apart(); task.setText("Tidy the build folder"); task.later = System.currentTimeMillis() + 3_600_000
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "task:away")) }
        until("the time") { words().any { it.startsWith("Plan for ") } }; tap("Plan for ", exact = false); turn(400)
        assertTrue("it says why: $toasts", toasts.any { "has to be connected to plan a time" in it })
        assertTrue(graph.outbox.entries.value.isEmpty()); assertEquals("Tidy the build folder", task.string)
    }
}

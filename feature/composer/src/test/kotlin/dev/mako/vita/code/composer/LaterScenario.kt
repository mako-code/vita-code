package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.rememberPassed
import dev.mako.vita.protocol.ServerClock
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Plan = "scheduledTasks.upsert"

/** A new task that its computer is to start by itself. */
internal abstract class LaterTest : WritingTest({ StandInMac("""{"oneTimeSchedules":true}""") }) {
    protected val task get() = stage.graph.drafts.open(Drafts.task("later"))

    protected fun open(at: Long) = with(stage) {
        task.later = at
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "later")) }
        until("the time") { words().any { it.startsWith("Plan for ") } && words().any { it.startsWith("Model: ") } }
    }

    protected fun plan() = stage.tap("Plan for ", exact = false)
}

internal class PassedPlanTest : LaterTest() {
    @Test
    fun `nothing is planned for a time that has passed`() = with(stage) {
        task.setText("Tidy the build folder")
        open(System.currentTimeMillis() + 3_600_000)
        // It went by, and the page has not been drawn since.
        task.later = System.currentTimeMillis() - 1; plan(); turn(400)
        assertEquals(emptyList<Any>(), mac.asked(Plan))
        assertTrue("it says so: $toasts", toasts.any { "has passed" in it }); assertTrue(sees("Start: Now"))
        assertEquals("Tidy the build folder", task.string)
    }
}

internal class TypedPlanTest : LaterTest() {
    @Test
    fun `a time that was typed is the one that is taken`() = with(stage) {
        task.setText("Tidy the build folder")
        val zone = java.time.ZoneId.systemDefault()
        open(java.time.LocalDate.now().plusDays(2).atTime(20, 0).atZone(zone).toInstant().toEpochMilli())
        tap("Start: ", exact = false); tap("Choose a time"); tap("Type a time"); type("837", into = "Type a time")
        tap("Done"); turn(300)
        assertEquals(java.time.LocalTime.of(20, 37), java.time.Instant.ofEpochMilli(task.later!!).atZone(zone).toLocalTime())
    }
}

internal class WritesOnTest : LaterTest() {
    @Test
    fun `whoever was writing the task goes on after a time was chosen`() = with(stage) {
        open(System.currentTimeMillis() + 3_600_000)
        type("Tidy the build folder"); keyboard(true)
        tap("Start: ", exact = false); keyboard(false); tap("Choose a time")
        assertFalse("the sheet has the room", asksForKeyboard)
        tap("Done"); turn(900)
        assertTrue("the keyboard is back", asksForKeyboard)
    }
}

internal class PassedTest : WritingTest() {
    @Test
    fun `what ends at a time has ended after a sleep`() = with(stage) {
        val at = host.serverNow() + 3_600_000
        show { Text(if (rememberPassed(host, at)) "It is over" else "It goes on", Vita.type.body) }
        assertTrue(sees("It goes on"))
        // The clock on the wall goes on, and the one that waiting goes by stands still.
        sleep { (dev.mako.vita.code.data.EnvironmentConnection::class.java.getDeclaredField("clock").apply { isAccessible = true }.get(host) as ServerClock).record(at + 1_000, System.currentTimeMillis(), System.currentTimeMillis()) }
        assertTrue("${words()}", sees("It is over"))
    }
}

internal class PlannedOnceTest : LaterTest() {
    @Test
    fun `another try after a lost answer plans the same task`() = with(stage) {
        val at = System.currentTimeMillis() + 3_600_000
        task.setText("Tidy the build folder")
        open(at)
        mac.answers[Plan] = { mac.away = true; json("{}") }
        plan(); until("it says so") { toasts.any { "connected" in it } }
        mac.away = false; mac.answers[Plan] = { json("{}") }
        until("it is back", 40_000) { host.link.value == Link.Online }
        // Somebody looks elsewhere in between, and finds the draft again.
        open(at); plan(); until("it is planned") { backs == 1 }
        val ids = mac.asked(Plan).map { it["commandId"].str() }
        assertEquals(2, ids.size); assertNotNull(ids[0]); assertEquals("the same task", ids[0], ids[1])

        task.setText("Something else")
        open(at); plan(); until("the next one is planned") { backs == 2 }
        assertNotEquals("the next task is its own", ids[0], mac.asked(Plan).last()["commandId"].str())
    }
}

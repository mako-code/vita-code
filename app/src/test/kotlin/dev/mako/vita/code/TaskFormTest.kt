package dev.mako.vita.code

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The form of a scheduled task, from its page to what the computer hears. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskFormTest {
    private val save = "scheduledTasks.upsert"

    @Test
    fun `Android can stop a new task before the keyboard accepts the interval`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.streams += "scheduledTasks.subscribe"
            mac.answers["scheduledTasks.subscribe"] = { json("""{"tasks":[]}""") }
            join(mac)
            follow("vitacode://settings/scheduled-tasks")
            until("new task") { sees("New task") }
            tap("New task", wait = 600)
            until("the form") { sees("Create task") && sees("Runs") }
            val prompt = "Collect the daily build notes"
            type(prompt)
            tap("Interval", wait = 600)
            tap("Minutes between runs")
            type("45")
            // No IME action or tap outside the field before the activity stops.
            kill()
            val stored = graph.scheduledDrafts.all.value!!.single()
            assertEquals(prompt, stored.prompt)
            assertEquals("45", stored.minutes)
            until("the same draft, waiting for a project") {
                sees(prompt) && sees("Every 45 minutes") && sees("Choose a project on this computer")
            }
            assertEquals(stored, graph.scheduledDrafts.all.value!!.single())
            assertEquals(0, mac.asked(save).size)
            end()
        }
    }

    @Test
    fun `a typed number counts for the button, and another try makes no second task`() = StandInMac().use { mac ->
        with(Phone()) {
            val host = join(mac)
            follow("vitacode://settings/scheduled-tasks/new/dependency-check")
            until("the form") { sees("Create task") && sees("Runs") }; turn(500)
            tap("Interval", wait = 600)
            tap("Minutes between runs"); type("45"); shot("task-typed")
            mac.answers[save] = { mac.away = true; json("{}") }
            tap("Create task"); until("it is asked") { mac.asked(save).size == 1 }; until("the line is gone") { host.link.value != Link.Online }
            val stored = graph.scheduledDrafts.all.value!!.single()
            assertEquals("45", stored.minutes)
            assertEquals(mac.asked(save).single()["commandId"].str(), stored.commandId)
            mac.away = false; mac.answers[save] = { json("{}") }
            until("it is back", 40_000) { host.link.value == Link.Online }
            tap("Create task"); until("it is asked again") { mac.asked(save).size == 2 }
            until("the saved draft is removed") { graph.scheduledDrafts.all.value?.isEmpty() == true }
            val (one, two) = mac.asked(save)
            assertEquals("as it was typed", 45 * 60_000L, one["schedule"].obj()!!["everyMs"].long())
            assertNotNull(one["commandId"].str()); assertEquals("the same task", one["commandId"].str(), two["commandId"].str())
            end()
        }
    }
}

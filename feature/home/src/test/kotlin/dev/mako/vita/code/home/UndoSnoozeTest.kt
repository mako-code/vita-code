package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class UndoSnoozeTest {
    @Test
    fun `undoing a snooze gives back the one before, and wakes the thread when that time is over`() = StandInMac("""{"threadSettlement":true,"threadSnooze":true}""").use { mac ->
        val before = Instant.ofEpochMilli(System.currentTimeMillis() / 1_000 * 1_000 + 7 * 86_400_000L)
        val asleep = """{"title":"Asleep","snoozedAt":"${StandInMac.Then}","snoozedUntil":"$before"}"""
        mac.thread("slept", asleep)
        mac.thread("awake", """{"title":"Awake"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            var undo: (() -> Unit)? = null
            val said = ArrayList<String>()
            val navigator = object : Navigator {
                override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
                override fun back() = Unit
                override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
                override fun toast(message: String, action: String?, onAction: () -> Unit) { said += message; if (action != null) undo = onAction }
            }
            val store = HomeStore.of(stage.graph)
            val actions = HomeActions(store, HomeUi(), navigator, HomeFrame(), stage.root, CoroutineScope(Dispatchers.Main))
            val keys = listOf("${mac.id}:slept", "${mac.id}:awake")
            stage.until("both threads") { keys.all { it in store.snapshot.threads } }

            fun snoozeAndUndo() {
                undo = null
                actions.snooze(keys, System.currentTimeMillis() + 3_600_000)
                stage.until("Undo") { undo != null }
                mac.calls.clear()
                undo!!()
            }
            snoozeAndUndo()
            // The connection can send unrelated requests while the two changes are in flight.
            stage.until("both put back") { mac.asked("thread.snooze").isNotEmpty() && mac.asked("thread.unsnooze").isNotEmpty() }
            assertEquals("$before", mac.asked("thread.snooze").single().also { assertEquals("slept", it["threadId"].str()) }["snoozedUntil"].str()?.let(Instant::parse).toString())
            assertEquals("awake", mac.asked("thread.unsnooze").single()["threadId"].str())

            // The computer's clock is ahead, so by it that time has passed.
            mac.answers["thread.snooze"] = { asked ->
                if (asked["snoozedUntil"].str()?.let(Instant::parse) == before) throw Refusal("OrchestrationDispatchError", "Thread slept snooze wake time $before is not in the future.") else json("""{"sequence":1}""")
            }
            snoozeAndUndo()
            stage.until("both woken") { mac.asked("thread.unsnooze").size == 2 }
            stage.watch(300)
            assertEquals("nothing went wrong for the user: $said", 2, said.size)
        }
    }
}

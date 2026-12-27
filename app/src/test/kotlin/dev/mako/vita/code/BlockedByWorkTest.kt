package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h600dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlockedByWorkTest {
    @Test
    @Config(sdk = [32])
    fun `a legacy computer that cannot stop background work offers no dead button`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Build","latestRunId":"r","status":"failed","lastErrorCode":"background_work_running"}""")
        with(Phone()) {
            try {
                val host = join(mac)
                follow("vitacode://threads/${host.id}/t")
                until("the reason") { hears("Background work is still running") }
                assertFalse("Stop" in words())
                tap("Dismiss")
                until("the notice is gone") { !sees("Background work is still running") }
                assertTrue(mac.asked("thread.stop").isEmpty())
            } finally {
                end()
            }
        }
    }

    @Test
    fun `a refused send offers to stop that background work without sending twice or stopping the next run`() =
        StandInMac("""{"threadStop":true}""").use { mac ->
            fun thread(run: String, failed: Boolean = false) {
                val status = if (failed) """"status":"failed","lastErrorCode":"background_work_running"""" else """"status":"completed""""
                mac.thread("t", """{"title":"Build","latestRunId":"$run",$status}""")
            }
            thread("r1")
            mac.answers["message.dispatch"] = {
                throw Refusal("OrchestrationV2DispatchCommandError", "Private provider detail", "background_work_running")
            }
            with(Phone()) {
                try {
                    val host = join(mac)
                    val draft = graph.drafts.open(Drafts.thread(host.id, "t"))
                    follow("vitacode://threads/${host.id}/t")
                    until("composer") { sees("Send") && app.watch.openThread == host.id to "t" }
                    type("Check this")
                    tap("Send")
                    until("the message is safely back") { mac.asked("message.dispatch").isNotEmpty() && draft.string == "Check this" }
                    until("background work blocks sending") { sees("Background work is still running") && "Stop" in words() }
                    assertFalse(sees("Private provider detail"))
                    shot("background-refusal")
                    tap("Stop")
                    until("a separate decision") { sees("Stop background work?") }
                    thread("r2")
                    until("a new turn") { host.shell.value.threads["t"]?.latestRunId == "r2" }
                    tap("Stop")
                    until("the old offer closes") { !sees("Stop background work?") && "Stop" !in words() }
                    assertTrue(mac.asked("thread.stop").isEmpty())
                    thread("r3", failed = true)
                    until("a refusal on the computer is actionable too") { "Stop" in words() }
                    tap("Stop")
                    until("the correct work") { sees("Stop background work?") }
                    tap("Stop")
                    until("the stop") { mac.asked("thread.stop").isNotEmpty() }
                    assertEquals("t", mac.asked("thread.stop").single()["threadId"].str())
                    assertEquals("Check this", draft.string)
                    assertEquals(1, mac.asked("message.dispatch").size)
                } finally {
                    end()
                }
            }
        }
}

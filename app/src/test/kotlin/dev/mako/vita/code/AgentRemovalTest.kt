package dev.mako.vita.code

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
@Config(sdk = [35], qualifiers = "w360dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentRemovalTest {
    @Test
    fun `a child that starts working during confirmation is protected, then only its own thread is deleted`() = StandInMac().use { mac ->
        val relation = """"lineage":{"parentThreadId":"root","relationshipToParent":"subagent"}"""
        fun child(active: Boolean) {
            val state = if (active) """"status":"running","activeRunId":"second"""" else """"status":"completed""""
            mac.thread("child", """{"title":"Check totals",$relation,$state}""")
        }
        // The parent keeps its historical event even when the child disappears.
        mac.thread("root", """{"title":"Billing"}""",
            """{"subagents":[{"id":"task","status":"completed","childThreadId":"child","title":"Check totals"}]}""")
        child(false)
        with(Phone()) {
            try {
                val host = join(mac)
                follow("vitacode://threads/${host.id}/root")
                // Home also says Billing while the chat is sliding in. Wait for the
                // chat header and its agent count before opening the title menu.
                until("parent chat") {
                    app.watch.openThread == host.id to "root" && workspace.main.layers.singleOrNull()?.progress?.value == 1f &&
                        sees("Billing") && hears("1 in history")
                }
                tap("Billing")
                until("chat menu") { sees("Find") }
                tap("Agents")
                until("finished agent") { sees("Hold one for more") && hears("Check totals") }
                shot("agent-idle")
                hold(words().single { it.startsWith("Check totals, Completed") })
                until("confirm") { sees("Delete agent thread") }
                shot("agent-delete")
                child(true)
                until("the child resumed") { host.shell.value.threads["child"]?.activeRunId == "second" }
                tap("Delete")
                until("a stale action is rejected") { hears("Nothing was deleted.") }
                assertTrue(mac.asked("thread.delete").isEmpty())
                child(false)
                until("finished again") { sees("Hold one for more") }
                hold(words().single { it.startsWith("Check totals, Completed") })
                // Even a side chat that is absent from the agent tree could have started work.
                mac.thread("nested", """{"lineage":{"parentThreadId":"child","sideChat":true},"activeRunId":"live","status":"running"}""")
                until("a nested chat") { "nested" in host.shell.value.threads }
                tap("Delete")
                until("the prompt closed") { !sees("Delete agent thread") }
                assertTrue(mac.asked("thread.delete").isEmpty())
                mac.remove("nested")
                until("the nested work is gone") { "nested" !in host.shell.value.threads }
                hold(words().single { it.startsWith("Check totals, Completed") })
                tap("Delete")
                until("only the child disappears") { "child" !in host.shell.value.threads && sees("No agents yet") }
                assertEquals("child", mac.asked("thread.delete").single()["threadId"].str())
                assertTrue("root" in host.shell.value.threads)
                back()
                until("the agents sheet closes") { !sees("No agents yet") }
                tap("Billing")
                until("the menu is back") { sees("Find") }
                assertFalse("no empty agent sheet in the menu", sees("Agents"))
            } finally {
                end()
            }
        }
    }
}

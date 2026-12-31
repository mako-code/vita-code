package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.IssueAddress
import dev.mako.vita.code.data.ScheduledDraft
import dev.mako.vita.code.data.WorkflowDraft
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.WorkflowEdit
import dev.mako.vita.protocol.review.IssueDraft
import dev.mako.vita.protocol.review.IssueScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h1200dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDraftsTest {
    @Test fun `Home resumes each kind of work in its own editor without submitting it`() = StandInForge().mac.use { mac ->
        mac.streams += "scheduledTasks.subscribe"
        mac.answers["scheduledTasks.subscribe"] = { json("""{"tasks":[]}""") }
        mac.answers["workflows.getDefinition"] = { json("""{"directory":"/workflows","single":false,"files":[]}""") }
        mac.answers["issues.list"] = {
            json("""{"trackers":[{"tracker":"github","host":"github.com","capabilities":{"create":true}}],"scopes":[{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop"}]}""")
        }
        withTestPhone {
            val host = join(mac)
            val pairing = host.saved.pairing
            until("draft stores loaded") {
                graph.issueDrafts.all.value != null && graph.scheduledDrafts.all.value != null && graph.workflowDrafts.all.value != null
            }
            val address = IssueAddress(pairing, IssueScope("p", "github", "github.com", "sam/shop"))
            graph.issueDrafts.keep(address, IssueDraft("Invoice error", "Compare the amounts"))
            val schedule = ScheduledDraft(pairing, "weekdays", "Daily report", "Collect reports", true, "full-access", "interval", "09:00", setOf(1), null, "45")
            graph.scheduledDrafts.keep(schedule)
            val workflow = WorkflowDraft(pairing, "first", WorkflowEdit("/workflows", null, "billing.ts", "// Check billing"))
            graph.workflowDrafts.keep(workflow)
            until("three drafts on Home") {
                on("Home") && sees("Not sent") && sees("Invoice error") && sees("Daily report") && sees("billing.ts")
            }
            assertFalse(sees("// Check billing"))
            tap("Invoice error")
            until("the original destination and body") { sees("sam/shop") && sees("Compare the amounts") && sees("Create issue") }
            write("Title", "Fix invoice totals")
            back()
            until("the corrected title") { sees("Fix invoice totals") && !sees("Compare the amounts") }
            assertEquals("Fix invoice totals", graph.issueDrafts[address].title)
            tap("billing.ts")
            until("the right workflow file") { sees("// Check billing") && sees("Keep draft") }
            tap("Keep draft")
            until("return to Home") { on("Home") && !sees("// Check billing") }
            assertEquals(workflow, graph.workflowDrafts.all.value!!.single())
            tap("Daily report")
            until("the original schedule, without a project") {
                sees("Collect reports") && sees("Every 45 minutes") && sees("Choose a project on this computer")
            }
            assertEquals(schedule.commandId, graph.scheduledDrafts.all.value!!.single().commandId)
            for (method in listOf("issues.create", "workflows.saveDefinition", "scheduledTasks.upsert")) {
                assertTrue(method, mac.asked(method).isEmpty())
            }
        }
    }

    @Test fun `a missing issue receipt remains guarded even when opened directly from Home`() = StandInForge().mac.use { mac ->
        withTestPhone {
            val host = join(mac)
            until("draft stores loaded") { graph.issueDrafts.all.value != null }
            val address = IssueAddress(host.saved.pairing, IssueScope("p", "github", "github.com", "sam/shop"))
            graph.issueDrafts.keep(address, IssueDraft("Edited title", unconfirmed = true, submittedTitle = "Original title"))
            until("check the issue first") { sees("Check issue") && sees("Edited title") }
            tap("Edited title")
            until("the receipt warning") { sees("I checked the list") && sees("Check the issue list") }
            assertFalse(sees("Create issue"))
            assertTrue(mac.asked("issues.create").isEmpty())
            assertEquals("Original title", graph.issueDrafts[address].submittedTitle)
        }
    }

    @Test fun `a reply opens the original conversation with all lines still in the composer`() = StandInMac().use { mac ->
        Talk(mac, "t", "Inspect prices").apply { turn("How much?", "Three dollars."); tell() }
        withTestPhone {
            val host = join(mac)
            val draft = graph.drafts.open(Drafts.thread(host.id, "t"))
            draft.setText("Check the tax\nInclude the discount")
            until("the reply is in Not sent") { sees("Not sent") && sees("Reply") && sees("Check the tax") }
            tap("Reply")
            until("the existing conversation and the entire draft") { sees("Three dollars.") && sees("Include the discount") }
            assertEquals("Check the tax\nInclude the discount", draft.string)
            assertTrue(graph.outbox.entries.value.isEmpty())
        }
    }
}

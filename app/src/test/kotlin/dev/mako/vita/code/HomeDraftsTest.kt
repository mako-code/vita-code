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
    @Test fun `a draft preview can be cancelled and never discards a newer edit with the same title`() = StandInForge().mac.use { mac ->
        withTestPhone {
            val host = join(mac)
            until("drafts loaded") { graph.issueDrafts.all.value != null }
            val address = IssueAddress(host.saved.pairing, IssueScope("p", "github", "github.com", "sam/shop"))
            graph.issueDrafts.keep(address, IssueDraft("Invoice error", "Compare the amounts"))
            until("the saved title") { sees("Invoice error") }
            assertFalse(sees("Compare the amounts"))
            hold("Invoice error")
            until("a local preview") { sees("Draft preview") && sees("Compare the amounts") && sees("Edit") }
            turn(500)
            shot("home-draft-preview")
            tap("Discard")
            until("confirmation") { sees("Discard this draft?") }
            tap("Cancel")
            until("the draft remains") { !sees("Compare the amounts") && sees("Invoice error") }
            hold("Invoice error")
            tap("Discard")
            until("confirmation again") { sees("Discard this draft?") }
            graph.issueDrafts.keep(address, IssueDraft("Invoice error", "Revised amount"))
            tap("Discard")
            until("the stale discard failed") { !sees("Discard this draft?") && sees("Invoice error") }
            assertEquals("Revised amount", graph.issueDrafts[address].body)
            hold("Invoice error")
            until("the revised draft") { sees("Revised amount") }
            tap("Discard")
            until("confirm the revision") { sees("Discard this draft?") }
            tap("Discard")
            until("the draft is gone") { graph.issueDrafts.all.value!!.isEmpty() && !sees("Invoice error") }
            assertTrue(mac.asked("issues.create").isEmpty())
        }
    }

    @Test fun `discarding local schedules and workflows from Home never runs or changes them on the computer`() = StandInMac().use { mac ->
        withTestPhone {
            val pairing = join(mac).saved.pairing
            until("drafts loaded") { graph.workflowDrafts.all.value != null && graph.scheduledDrafts.all.value != null }
            graph.scheduledDrafts.keep(ScheduledDraft(pairing, "weekdays", "Daily report", "Collect reports", true, "full-access", "interval", "09:00", setOf(1), null, "45"))
            graph.workflowDrafts.keep(WorkflowDraft(pairing, "first", WorkflowEdit("/private/folder", null, "billing.ts", "// Private code\n// Next line\n")))
            until("both titles") { sees("billing.ts") && sees("Daily report") }
            hold("billing.ts")
            until("only the file summary") { sees("Lines in this draft") && sees("2") }
            assertFalse(sees("Private code") || sees("/private/folder"))
            tap("Discard")
            until("confirm deletion") { sees("Discard this draft?") }
            tap("Discard")
            until("only the scheduled draft is left") { !sees("billing.ts") && sees("Daily report") }
            assertTrue(graph.workflowDrafts.all.value!!.isEmpty())
            hold("Daily report")
            until("schedule preview") { sees("Collect reports") }
            tap("Discard")
            until("confirm scheduled draft deletion") { sees("Discard this draft?") }
            tap("Discard")
            until("both local drafts gone") { !sees("Daily report") && graph.scheduledDrafts.all.value!!.isEmpty() }
            for (method in listOf("workflows.getDefinition", "workflows.saveDefinition", "scheduledTasks.upsert")) {
                assertTrue(method, mac.asked(method).isEmpty())
            }
        }
    }

    @Test fun `discarding a reply leaves the conversation and the unsent task alone`() = StandInMac().use { mac ->
        Talk(mac, "t", "Inspect prices").apply { turn("How much?", "Three dollars."); tell() }
        withTestPhone {
            val host = join(mac)
            val reply = graph.drafts.open(Drafts.thread(host.id, "t"))
            val task = graph.drafts.open(Drafts.task("separate"))
            reply.setText("Check the tax\nInclude the discount")
            task.setText("Collect prices\nFor the region")
            until("both local drafts") { sees("Reply") && sees("Collect prices") }
            hold("Reply")
            until("reply preview") { sees("Include the discount") }
            tap("Discard")
            until("confirm reply discard") { sees("Discard this draft?") }
            tap("Discard")
            until("only the task remains") { reply.blank && !sees("Check the tax") && sees("Collect prices") }
            assertEquals("Collect prices\nFor the region", task.string)
            hold("Collect prices")
            until("task preview") { sees("For the region") }
            tap("Discard")
            until("confirm task discard") { sees("Discard this draft?") }
            tap("Discard")
            until("back on Home") { task.blank && !sees("Not sent") && sees("Inspect prices") }
            assertTrue(graph.outbox.entries.value.isEmpty())
        }
    }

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
            hold("Edited title")
            until("the protected preview") { sees("Draft preview") && sees("Check issue") }
            assertFalse(sees("Discard"))
            tap("Check issue")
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

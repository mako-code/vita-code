package dev.mako.vita.code

import android.view.accessibility.AccessibilityManager
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewDraftFlowTest {
    private fun linked() = StandInForge().apply {
        val capabilities = """{"pullRequests":true,"issues":true,"issueLinkedThreads":true,"threadPullRequestLinkMode":"multiple"}"""
        mac.descriptor = json(mac.descriptor.toString().replace(mac.descriptor["capabilities"].toString(), capabilities))
        mac.thread("cart", """{"title":"Refund discussion"}""")
        val links = json("""{"threads":[{"id":"cart","projectId":"p","title":"Refund discussion"}]}""")
        mac.answers["issues.linkedThreads"] = { links }
        mac.answers["pullRequests.linkedThreads"] = { links }
        mac.answers["issues.detail"] = {
            json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"90","displayKey":"#90","title":"Old endpoint goes away",
                "url":"https://github.com/sam/shop/issues/90","state":{"category":"open","name":"Open"},"createdAt":${ago(20)},"updatedAt":${ago(5)},
                "body":"The provider turns it off.","commentCount":2,"comments":[
                {"id":"1","author":{"login":"kim"},"internal":true,"body":"An internal message.","createdAt":${ago(15)}},
                {"id":"2","author":{"login":"ivy"},"body":"Use the new refunds endpoint.","createdAt":${ago(5)}}]}""")
        }
    }

    private fun Phone.openIssue(forge: StandInForge) {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        workspace.fromMain.open(Route.Issue(forge.mac.id, "p", "github", "sam/shop", "90"))
        until("the public reply and linked chat") { sees("Use the new refunds endpoint.") && sees("Refund discussion") }
    }

    private fun StandInForge.nothingSent() {
        assertTrue(mac.asked("message.dispatch").isEmpty() && mac.asked("thread.create").isEmpty() && sent.isEmpty())
    }

    @Test fun `an issue reply appends to the chosen chat without replacing a selection or its attachment`() {
        val forge = linked()
        forge.mac.use { mac ->
            mac.scopes = mac.scopes - Scope.SourceControlWrite.wire
            withTestPhone {
                val host = join(mac)
                val draft = graph.drafts.open(Drafts.thread(host.id, "cart"))
                val file = DraftFile(name = "notes.txt", mimeType = "text/plain", sizeBytes = 9, file = "notes.txt")
                draft.setText("Keep this question")
                draft.attach(listOf(file))
                val before = draft.string
                draft.text.edit { selection = androidx.compose.ui.text.TextRange(0, length) }
                openIssue(forge)
                tap("Ask about this comment")
                until("both choices even with one linked chat") { sees("Which thread?") && sees("Start a new thread") }
                assertEquals(before, draft.string)
                tap("Refund discussion")
                until("the original composer") { app.watch.openThread == host.id to "cart" }
                assertTrue(draft.string.startsWith(before + "\n\nHelp me understand this comment."))
                assertEquals(listOf(file), draft.liveFiles())
                val quote = draft.liveRecords().single { it["kind"].str() == "review-comment" }
                assertEquals("#90 · @ivy", quote["label"].str())
                val text = quote["text"].str()!!
                assertTrue("The provider turns it off." in text && "Use the new refunds endpoint." in text)
                assertFalse("An internal message." in text)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a linked chat that settles while choosing is left alone and an issue can still start a new task`() {
        val forge = linked()
        forge.mac.use { mac ->
            withTestPhone {
                val host = join(mac)
                val draft = graph.drafts.open(Drafts.thread(host.id, "cart"))
                draft.setText("Keep me")
                openIssue(forge)
                tap("Ask the agent")
                until("a choice") { sees("Which thread?") }
                mac.thread("cart", """{"settledOverride":"settled","title":"Refund discussion"}""")
                until("a settled destination") { host.shell.value.threads["cart"]?.settledOverride == "settled" }
                tap("Refund discussion")
                until("a stale choice is refused") { sees("changed in the meantime") }
                assertEquals("Keep me", draft.string)
                assertTrue(draft.records.isEmpty())
                tap("Ask the agent")
                val task = wait { graph.drafts.tasks.first { it.isNotEmpty() } }.single().second
                assertEquals("p", task.place?.projectId)
                val text = task.records.single()["text"].str()!!
                assertTrue("The provider turns it off." in text && "It has 2 comments" in text)
                assertFalse("An internal message." in text || "Use the new refunds endpoint." in text)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a full linked composer keeps all its words and the review stays open`() {
        val forge = linked()
        forge.mac.use { mac ->
            withTestPhone {
                val host = join(mac)
                val draft = graph.drafts.open(Drafts.thread(host.id, "cart"))
                val full = "a".repeat(MessageMaxChars)
                draft.setText(full)
                openIssue(forge)
                tap("Ask the agent")
                until("a choice") { sees("Which thread?") }
                tap("Refund discussion")
                until("room for the entire question is required") { sees("as much context as fits") }
                assertEquals(full, draft.string)
                assertTrue(draft.records.isEmpty() && workspace.front is Route.Issue)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a missing, archived or different project chat cannot be selected as the destination`() {
        val forge = linked()
        forge.mac.use { mac ->
            mac.thread("elsewhere", """{"projectId":"another"}""")
            mac.answers["issues.linkedThreads"] = {
                json("""{"threads":[
                    {"id":"cart","projectId":"p","title":"Refund discussion","archivedAt":${forge.ago(1)}},
                    {"id":"elsewhere","projectId":"p","title":"Project changed"},
                    {"id":"missing","projectId":"p","title":"Unavailable"}]}""")
            }
            withTestPhone {
                val host = join(mac)
                openIssue(forge)
                tap("Ask the agent")
                until("a new draft without a picker") { workspace.front is Route.NewThread }
                assertTrue(graph.drafts.open(Drafts.thread(host.id, "cart")).string.isEmpty())
                assertTrue(graph.drafts.open(Drafts.thread(host.id, "elsewhere")).string.isEmpty())
                forge.nothingSent()
            }
        }
    }

    @Test fun `a review discussion on the diff can start a new task on that branch instead of touching the linked chat`() {
        val forge = linked()
        forge.mac.use { mac ->
            withTestPhone {
                shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
                val host = join(mac)
                val chat = graph.drafts.open(Drafts.thread(host.id, "cart"))
                chat.setText("Leave me alone")
                workspace.fromMain.open(Route.PullRequestDiff(host.id, "p", "sam/shop", 1))
                tap("Should this round half up?")
                tap("Ask about this comment")
                until("both choices") { sees("Refund discussion") && sees("Start a new thread") }
                tap("Start a new thread")
                val (key, task) = wait { graph.drafts.tasks.first { it.isNotEmpty() } }.single()
                until("the prepared task in the composer") { workspace.front is Route.NewThread && graph.drafts.onScreen == key }
                assertEquals("Leave me alone", chat.string)
                assertEquals(task.place, graph.drafts.open(key).place)
                assertTrue(task.place?.newWorktree == true)
                assertEquals("sam/round", task.place?.branch)
                assertEquals("https://github.com/sam/shop/pull/1", task.place?.pullRequest)
                val quote = task.records.single()
                assertEquals("https://github.com/sam/shop/pull/1", quote["pullRequest"].obj()!!["url"].str())
                assertEquals("src/Total.kt", quote["filePath"].str())
                assertEquals("right side, line 2", quote["rangeLabel"].str())
                assertTrue("Should this round half up?" in quote["text"].str()!!)
                assertTrue("+    fun total() = 2" in quote["diff"].str()!!)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a review on the activity page can be discussed in the linked chat without repository write access`() {
        val forge = linked()
        forge.mac.use { mac ->
            mac.scopes = mac.scopes - Scope.SourceControlWrite.wire
            mac.answers["pullRequests.activity"] = {
                json("""{"comments":[
                    {"id":"r","kind":"review","author":{"login":"ivy"},"body":"Please explain rounding.","createdAt":${forge.ago(4)},"url":"https://github.com/sam/shop/pull/1#review"},
                    {"id":"n","kind":"comment","body":"Private note.","createdAt":${forge.ago(6)},"internal":true}]}""")
            }
            withTestPhone {
                val host = join(mac)
                workspace.fromMain.open(Route.PullRequest(host.id, "p", "sam/shop", 1, part = PullPart.Activity))
                until("the public review and the note") { sees("Please explain rounding.") && sees("Private note.") && sees("Ask about this comment") }
                assertEquals(1, words().count { it == "Ask about this comment" })
                tap("Ask about this comment")
                tap("Refund discussion")
                until("the chat") { app.watch.openThread == host.id to "cart" }
                val record = graph.drafts.open(Drafts.thread(host.id, "cart")).liveRecords().single()
                val text = record["text"].str()!!
                assertTrue("Please explain rounding." in text && "#review" in text && "Private note." !in text)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a phone without chat operation access cannot draft an issue or review comment`() {
        val forge = linked()
        forge.mac.use { mac ->
            mac.scopes = mac.scopes - Scope.OrchestrationOperate.wire
            withTestPhone {
                val host = join(mac)
                openIssue(forge)
                assertFalse(sees("Ask the agent") || sees("Ask about this comment"))
                workspace.fromMain.open(Route.PullRequest(host.id, "p", "sam/shop", 1, part = PullPart.Activity))
                tap("Should this round half up?")
                until("the discussion") { sees("View code") }
                assertFalse(sees("Ask about this comment"))
                forge.nothingSent()
            }
        }
    }
}

package dev.mako.vita.code

import android.view.accessibility.AccessibilityManager
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ReviewSources
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reference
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
                assertEquals(Route.Issue(host.id, "p", "github", "sam/shop", "90", host = "github.com", commentId = "2"),
                    graph.reviewSources.find(host, "p", quote))
                assertEquals(null, graph.reviewSources.find(host, "other", quote))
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
                val original = graph.reviewSources.find(host, "p", quote) as Route.PullRequest
                assertTrue(original.fromContext && original.part == PullPart.Activity)
                assertEquals("t1" to "x", original.discussionId to original.commentId)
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
                assertEquals("r", (graph.reviewSources.find(host, "p", record) as Route.PullRequest).commentId)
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

    private fun failing() = linked().apply {
        detail = """"state":"open","checks":[
            {"name":"Android UI","status":"failure","url":"https://ci.example/job/3?ticket=hide","description":"An assertion failed\npassword=hidden"},
            {"name":"Other job","status":"failure"}]"""
    }

    private fun Phone.pickFailure(forge: StandInForge) {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        workspace.fromMain.open(Route.PullRequest(forge.mac.id, "p", "sam/shop", 1))
        until("checks and linked chats") { sees("Checks failing") && forge.mac.asked("pullRequests.linkedThreads").isNotEmpty() }
        turn(500)
        tap("Checks failing")
        tap("Investigate a check")
        shot("review-check-picker")
        tap("Android UI")
        until("choose a destination") { sees("Which thread?") && sees("Refund discussion") }
    }

    @Test fun `one failed job is checked again before appending to a linked chat without a send`() {
        val forge = failing()
        forge.mac.use { mac ->
            mac.scopes = mac.scopes - Scope.SourceControlWrite.wire
            withTestPhone {
                val host = join(mac)
                val draft = graph.drafts.open(Drafts.thread(host.id, "cart"))
                val file = DraftFile(name = "notes.txt", mimeType = "text/plain", sizeBytes = 9, file = "notes.txt")
                draft.setText("Keep this")
                draft.attach(listOf(file))
                val before = draft.string
                pickFailure(forge)
                assertEquals(before, draft.string)
                tap("Refund discussion")
                until("the original composer") { app.watch.openThread == host.id to "cart" }
                assertTrue(draft.string.startsWith(before + "\n\nFind out why this check failed."))
                assertEquals(listOf(file), draft.liveFiles())
                val record = draft.liveRecords().single { it["kind"].str() == "review-comment" }
                val text = record["text"].str()!!
                assertTrue("Android UI" in text && "An assertion failed" in text && "a1b2c3d4" in text)
                assertFalse("Other job" in text || "password" in text || "ticket" in text)
                assertTrue((graph.reviewSources.find(host, "p", record) as Route.PullRequest).fromContext)
                assertTrue(mac.asked("pullRequests.detail").size > 1)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a job that passed while choosing a chat leaves the draft unchanged`() {
        val forge = failing()
        forge.mac.use { mac ->
            withTestPhone {
                val host = join(mac)
                val draft = graph.drafts.open(Drafts.thread(host.id, "cart"))
                draft.setText("Keep this")
                pickFailure(forge)
                forge.detail = forge.detail.replace("failure", "success")
                tap("Refund discussion")
                until("a stale selection") { sees("changed in the meantime") }
                assertEquals("Keep this", draft.string)
                assertTrue(draft.liveRecords().isEmpty())
                assertTrue(workspace.front is Route.PullRequest)
                forge.nothingSent()
            }
        }
    }

    @Test fun `a sent quote keeps its preview and opens the exact discussion on this computer`() {
        val forge = linked()
        forge.mac.use { mac ->
            val record = json("""{"version":1,"kind":"review-comment","contextId":"abc","label":"#1","sectionId":"pull-request-comment:1","filePath":"src/Total.kt","text":"Earlier quoted words","diff":""}""")
            val at = forge.ago(3)
            mac.thread("cart", """{"title":"Refund discussion","status":"completed","latestRunId":"r"}""",
                """{"runs":[{"id":"r","ordinal":1,"status":"completed","userMessageId":"u","requestedAt":$at,"startedAt":$at,"completedAt":$at,"providerInstanceId":"codex"}],
                   "visibleTurnItems":[{"visibility":"local","sourceThreadId":"cart","sourceItemId":"i","item":{"id":"i","threadId":"cart","runId":"r","ordinal":1,
                   "type":"user_message","status":"completed","messageId":"u","text":"Help ${record.reference()}","createdBy":"user","inputIntent":"turn_start",
                   "context":{"version":1,"records":[$record]},"startedAt":$at,"updatedAt":$at,"completedAt":$at}}]}""")
            withTestPhone {
                val host = join(mac)
                val route = Route.PullRequest(host.id, "p", "sam/shop", 1, host = "github.com", part = PullPart.Activity, discussionId = "t1", commentId = "x", fromContext = true)
                graph.reviewSources.keep(host, record, route)
                assertEquals(route, ReviewSources(graph).find(host, "p", record))
                val other = json(record.toString().replace("pull-request-comment:1", "pull-request-comment:2"))
                assertEquals(null, graph.reviewSources.find(host, "p", other))
                workspace.fromMain.open(Route.Thread(host.id, "cart"))
                tap("Earlier quoted words")
                until("the original excerpt") { sees("Show original") && sees("Earlier quoted words") }
                shot("review-show-original")
                tap("Show original")
                until("the discussion on the changed line") { sees("View code") && sees("Should this round half up?") }
                assertEquals(route, workspace.front)
                forge.nothingSent()
            }
        }
    }

    @Test fun `returning to an issue reply on a later page stops at the requested comment`() {
        val forge = linked()
        forge.mac.use { mac ->
            mac.answers["issues.detail"] = {
                json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"90","displayKey":"#90","title":"Old endpoint goes away",
                    "url":"https://github.com/sam/shop/issues/90","state":{"category":"open","name":"Open"},"createdAt":${forge.ago(80)},"updatedAt":${forge.ago(5)},
                    "body":"The provider turns it off.","commentCount":21,"commentsCursor":"older","comments":[
                    {"id":"new","author":{"login":"kim"},"body":"Newest comment","createdAt":${forge.ago(3)}}]}""")
            }
            mac.answers["issues.comments"] = {
                val rows = (1..20).joinToString { """{"id":"old$it","body":"Earlier comment $it.","createdAt":${forge.ago(60 - it)}}""" }
                json("""{"comments":[$rows],"nextCursor":"even-older"}""")
            }
            withTestPhone {
                val host = join(mac)
                workspace.fromMain.open(Route.Issue(host.id, "p", "github", "sam/shop", "90", host = "github.com", commentId = "old13"))
                until("the earlier reply") { sees("Earlier comment 13.") }
                turn(300)
                assertFalse(sees("Earlier comment 1."))
                assertEquals(1, mac.asked("issues.comments").size)
                forge.nothingSent()
            }
        }
    }

    @Test fun `the same context and project ids on two computers keep independent sources`() {
        StandInMac("""{"issues":true}""", id = "office").use { office ->
            StandInMac("""{"issues":true}""", id = "home").use { home ->
                withTestPhone {
                    val first = join(office)
                    val second = join(home)
                    val record = json("""{"kind":"review-comment","contextId":"same","sectionId":"issue:github:github.com:sam/shop:90"}""")
                    val a = Route.Issue(first.id, "p", "github", "sam/shop", "90", host = "github.com", commentId = "one")
                    val b = a.copy(environmentId = second.id, commentId = "two")
                    graph.reviewSources.keep(first, record, a)
                    assertEquals(null, graph.reviewSources.find(second, "p", record))
                    graph.reviewSources.keep(second, record, b)
                    assertEquals(a, graph.reviewSources.find(first, "p", record))
                    assertEquals(b, graph.reviewSources.find(second, "p", record))
                }
            }
        }
    }
}

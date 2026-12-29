package dev.mako.vita.code.composer

import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Then = StandInMac.Then
private val Work = ModelSelection("codex", "m")
private val Home = ModelSelection("home", "h")

/** The model the thread has, on the other account. */
private val Twin = ModelSelection("home", "m")

/** Two Codex accounts on one computer. Threads of [StandInMac] begin with Work. */
internal abstract class TwoAccountsTest : StandInTest() {
    protected fun accounts(homeSignedIn: Boolean = true, sameModel: Boolean = false) = with(stage) {
        val offered = if (sameModel) """{"slug":"m","name":"Model One","isDefault":true}""" else """{"slug":"h","name":"Home Model","isDefault":true}"""
        val home = StandInMac.provider("home", "codex", "Home", """"models":[$offered]""")
            .let { if (homeSignedIn) it else it.replace("\"authenticated\"", "\"unauthenticated\"") }
        mac.config = json("""{"settings":{},"providers":[${StandInMac.provider("codex", "codex", "Work")},$home]}""")
        until("both accounts") { host.config.value?.providers.orEmpty().any { it.instanceId == "home" && (it.auth.status == "authenticated") == homeSignedIn } }
    }

    protected fun says(model: String) = with(stage) { until("the model $model") { words().any { it.startsWith("Model: $model") } } }
}

internal class AccountSwitchBackTest : TwoAccountsTest() {
    @Test
    fun `going back to the thread's account holds while a message with the other one is on its way`() = with(stage) {
        accounts()
        val taken = CountDownLatch(1)
        mac.answers["message.dispatch"] = { taken.await(20, TimeUnit.SECONDS); mac.receipt() }
        thread(host, "t"); until("the box") { sees("Reply") }
        draft().model = Home; draft().runtimeMode = "approval-required"; turn(300)
        type("First"); tap("Send")
        try {
            until("it is on its way") { mac.asked("message.dispatch").size == 1 }
            // The thread still has both of these, but the message under way is about to change them.
            draft().model = Work; draft().runtimeMode = "full-access"; turn(500)
            assertEquals(Work, draft().model); assertEquals("full-access", draft().runtimeMode)
        } finally { taken.countDown() }
        val first = mac.asked("message.dispatch").single()
        assertEquals("home", first["modelSelection"].obj()!!["instanceId"].str())

        // The computer has taken it, and the thread runs with the other account now.
        val parts = """{"runs":[{"id":"r1","ordinal":1,"status":"completed","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then","completedAt":"$Then"}],
            "messages":[{"id":"${first["messageId"].str()}","role":"user","text":"First","createdAt":"$Then","updatedAt":"$Then"}]}"""
        mac.thread("t", """{"modelSelection":{"instanceId":"home","model":"h"},"providerInstanceId":"home","runtimeMode":"approval-required"}""", parts)
        until("the thread moved") { host.shell.value.threads["t"]?.modelSelection == Home }
        until("the chat shows it") { wait { graph.outbox.unseen(host.id, "t").first() }.isEmpty() }; turn(500)
        assertEquals(Work, draft().model); assertEquals("full-access", draft().runtimeMode)

        type("Second"); tap("Send"); until("the next one") { mac.asked("message.dispatch").size == 2 }
        assertEquals("codex", mac.asked("message.dispatch").last()["modelSelection"].obj()!!["instanceId"].str())
        assertEquals("full-access", mac.asked("thread.runtime-mode.set").last()["runtimeMode"].str())
    }

    @Test
    fun `a choice the thread already has is not kept when nothing is on its way`() = with(stage) {
        accounts(); thread(host, "t"); until("the box") { sees("Reply") }
        draft().model = Home; turn(300); assertEquals(Home, draft().model)
        draft().model = Work
        until("it follows the thread again") { draft().model == null }
    }
}

internal class QueuedAccountTest : TwoAccountsTest() {
    @Test
    fun `a queued message does not show the account picked for the next one`() = with(stage) {
        accounts()
        mac.thread("t", parts = line(Waiting("r2", "Old words", ""","followsThreadSelection":true""")))
        thread(host, "t"); until("the queue") { sees("1 queued") }
        draft().model = Home; says("Home Model")
        tap("1 queued", exact = false); until("the message") { sees("Old words") }; tap("Old words")
        until("the edit") { sees("Update queued message") }; turn(700)
        says("Model One"); assertEquals(Home, draft().model)
        tap("Cancel"); until("the usual box") { !sees("Update queued message") }
        says("Home Model")
    }
}

internal class RefusedAccountTest : TwoAccountsTest() {
    @Test
    fun `a refused message does not undo the account picked since`() = with(stage) {
        accounts(sameModel = true)
        val answered = CountDownLatch(1)
        mac.answers["message.dispatch"] = { answered.await(20, TimeUnit.SECONDS); throw Refusal("OrchestrationDispatchError", "Not now") }
        thread(host, "t"); until("the box") { sees("Reply") }
        draft().model = Twin; turn(300); type("First"); tap("Send")
        try {
            until("it is on its way") { mac.asked("message.dispatch").size == 1 }
            draft().model = Work; turn(500)
        } finally { answered.countDown() }
        until("the words are back") { draft().string == "First" }; turn(300)
        assertEquals("home", mac.asked("message.dispatch").single()["modelSelection"].obj()!!["instanceId"].str())
        assertEquals(Work, draft().model)
    }
}

/** The same model on both accounts, with a message that waits on the computer. */
internal class WaitingAccountTest : TwoAccountsTest() {
    private val twin = """{"instanceId":"home","model":"m"}"""

    private fun edit() = with(stage) {
        mac.thread("t", parts = line(Waiting("r2", "Old words")))
        thread(host, "t"); until("the queue") { sees("1 queued") }
        tap("1 queued", exact = false); until("the message") { sees("Old words") }; tap("Old words")
        until("the edit") { canTap("Update queued message") }; turn(700)
        graph.drafts.open(Drafts.edit(host.id, "t", "r2"))
    }

    private fun starts() = with(stage) {
        mac.thread("t", parts = line()); mac.push("orchestration.subscribeThread/t", json("""{"kind":"synchronized"}"""))
        until("the usual box") { !sees("Update queued message") }; turn(500)
    }

    @Test
    fun `going back to the thread's account holds while a queued message waits for the other one`() = with(stage) {
        accounts(sameModel = true)
        val parts = line(Waiting("r2", "Later", model = twin))
        mac.thread("t", parts = parts)
        thread(host, "t"); until("the queue") { sees("1 queued") }
        draft().model = Twin; turn(300)
        draft().model = Work; turn(500)
        assertEquals(Work, draft().model)
        // Its turn has come, and the thread goes to the other account with it.
        mac.thread("t", """{"modelSelection":$twin,"providerInstanceId":"home"}""", line())
        until("the thread moved") { host.shell.value.threads["t"]?.modelSelection == Twin }; turn(500)
        assertEquals(Work, draft().model)
    }

    @Test
    fun `an account picked while an edit is being saved is not lost`() = with(stage) {
        accounts(sameModel = true)
        val change = edit()
        val saved = CountDownLatch(1)
        mac.answers["queued-run.edit"] = { saved.await(20, TimeUnit.SECONDS); mac.receipt() }
        type("New words"); tap("Update queued message")
        try {
            until("it is being saved") { mac.asked("queued-run.edit").size == 1 }
            change.model = Twin
        } finally { saved.countDown() }
        until("the edit is still open") { canTap("Update queued message") }
        assertEquals(Twin, change.model)
        tap("Update queued message"); until("the account is saved") { mac.asked("queued-run.edit").size == 2 }
        assertEquals("home", mac.asked("queued-run.edit").last()["modelSelection"].obj()!!["instanceId"].str())
        until("the usual box") { !sees("Update queued message") }
    }

    @Test
    fun `an edit that comes back keeps its account`() = with(stage) {
        accounts(sameModel = true)
        edit().model = Twin; type("New words"); starts()
        assertEquals("New words", draft().string); assertEquals(Twin, draft().model)
    }

    @Test
    fun `an edit that only changed the account says that it came too late`() = with(stage) {
        accounts(sameModel = true)
        edit().model = Twin; turn(300); starts()
        assertTrue(draft().blank); assertEquals(null, draft().model)
        assertEquals(listOf(DraftNote.Kind.EditDiscarded), draft().notes.map { it.kind })
    }
}

internal class SignedOutAccountTaskTest : TwoAccountsTest() {
    @Test
    fun `a task waits for its chosen account instead of starting on another one`() = with(stage) {
        accounts(homeSignedIn = false); mac.answers["orchestration.launchThread"] = { json("{}") }
        val task = graph.drafts.open(Drafts.task("one")); task.model = Home; task.setText("Tidy up")
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = "one")) }
        until("the reason") { sees("Home is signed out.") }
        tap("Send"); turn(500)
        assertTrue(mac.asked("orchestration.launchThread").isEmpty()); assertEquals(Home, task.model); assertEquals("Tidy up", task.string)

        accounts(); until("it can start") { !sees("Home is signed out.") }
        tap("Send"); until("it starts") { mac.asked("orchestration.launchThread").size == 1 }
        assertEquals("home", mac.asked("orchestration.launchThread").single()["modelSelection"].obj()!!["instanceId"].str())
    }
}

internal class RefreshedAccountTest : TwoAccountsTest() {
    @Test
    fun `refreshing asks for the account on screen, not the one in use`() = with(stage) {
        accounts(); mac.answers["server.refreshProviders"] = { json("{}") }
        val catalog = ModelCatalog.of(host.config.value, null, null)
        show { AllModels(catalog, host, "/Users/sam/shop", Work, null, emptyMap(), {}, {}) { } }
        tap("Home"); tap("Refresh models")
        until("the folder is asked for") { mac.asked("server.refreshProviders").any { "fresh" in it } }
        assertEquals("home", mac.asked("server.refreshProviders").single { "fresh" in it }["instanceId"].str())
    }
}

internal class AttachmentWriteFailureTest : StandInTest() {
    private val said = ArrayList<String>()

    @Test
    fun `a long paste that can't be saved as a file stays in the message`() = with(stage) {
        val folder = graph.drafts.files.create("txt").parentFile!!
        val attacher = Attacher(graph, draft(), { host.id }) { said += it }
        fun paste(text: String) { assertTrue(attacher.addText(text, MessageMaxChars - draft().string.length)); until("it is over") { draft().importing == 0 } }
        // Nothing can be created in what is no folder.
        folder.deleteRecursively(); folder.writeText("")
        try {
            draft().setText("Before ")
            paste("x".repeat(MessageMaxChars))
            assertEquals("Before ", draft().string); assertEquals(listOf("That file could not be added."), said)

            val words = "a line of a log\n".repeat(5_000)
            paste(words)
            assertEquals("Before $words", draft().string); assertTrue(draft().files.isEmpty()); assertEquals(1, said.size)
        } finally { folder.delete(); folder.mkdirs() }
    }

    @Test
    fun `a capture that can't be used says so and leaves no copy`() = with(stage) {
        val copy = graph.drafts.files.create("mp4").also { it.createNewFile() }
        Attacher(graph, draft(), { host.id }) { said += it }.addCopy(copy, "video.mp4", "video/mp4")
        until("it is over") { draft().importing == 0 }
        assertTrue("$said", said.single().contains("video.mp4")); assertTrue(draft().files.isEmpty())
        assertFalse(copy.exists())
    }
}

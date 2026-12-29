package dev.mako.vita.code.data

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.pairingTarget
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** What was written to a thread that somebody deletes on the computer before it arrives. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
// The real outbox hands the text to the main-thread editor. Keep that looper running
// while the test waits for the refused messages to leave the queue.
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class DeletedThreadTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mac = StandInMac().apply {
        pages["/oauth/token"] = { MockResponse(body = """{"access_token":"token","token_type":"DPoP","expires_in":3600}""") }
        for (use in listOf("rpc", "media")) pages["/api/auth/websocket-ticket/$use"] = { MockResponse(body = """{"ticket":"ticket-$use"}""") }
        answers["orchestration.getThreadLinkMetadata"] = { JsonObject(emptyMap()) }
        answers["message.dispatch"] = { asked -> throw Refusal("OrchestrationDispatchError", "No orchestration projection exists for thread ${asked["threadId"].str()}.") }
        thread("t")
    }
    private lateinit var graph: Graph
    private lateinit var host: EnvironmentConnection

    @Before
    fun begin() {
        PhoneKeys.install()
        graph = Graph(RuntimeEnvironment.getApplication(), scope)
        host = runBlocking { graph.environments.connections.first { it != null }; graph.environments.pair(pairingTarget(mac.url, "ABCDEFGHJKLM")) }
        runBlocking { withTimeout(15_000) { host.link.first { it == Link.Online }; host.shell.first { it.live && "t" in it.threads } } }
    }

    @After
    fun end() {
        scope.cancel()
        mac.close()
    }

    /** Writes [messages] while the computer is away, and lets it come back without the thread. */
    private suspend fun meanwhile(vararg messages: OutgoingMessage, deleted: () -> Unit = { mac.remove("t") }) = withTimeout(30_000) {
        mac.away = true
        host.link.first { it != Link.Online }
        messages.forEach { graph.outbox.send(host.id, "t", it) }
        deleted()
        mac.away = false
        graph.environments.wakeAll()
        graph.outbox.entries.first { it.isEmpty() }
    }

    private suspend fun task() = withTimeout(5_000) { graph.drafts.tasks.first { it.isNotEmpty() } }.single().second

    @Test
    fun `all that was written becomes one new task in the project of the thread`() = runBlocking {
        val own = Drafts.thread(host.id, "t")
        graph.drafts.open(own).setText("Still writing")
        val model = ModelSelection("codex", "m")
        meanwhile(OutgoingMessage(text = "Round the prices", model = model, runtimeMode = "approval-required"), OutgoingMessage(text = "And test it", model = model))
        val task = task()
        assertEquals("Round the prices\n\nAnd test it\n\nStill writing", task.text)
        assertEquals(host.id to "p", task.place?.let { it.environmentId to it.projectId })
        assertEquals(model to "approval-required", task.model to task.runtimeMode)
        assertEquals("That thread was deleted, so what you wrote is here as a new task.", task.notice)
        assertTrue("it stands in one place only", graph.drafts.open(own).blank)
    }

    @Test
    fun `without its project the task has no place yet and is there all the same`() = runBlocking {
        meanwhile(OutgoingMessage(text = "Round the prices")) { mac.remove("t"); mac.projects = emptyList() }
        val task = task()
        assertEquals("Round the prices", task.text)
        assertNull(task.place)
        assertEquals(listOf(DraftNote.Kind.ThreadDeleted), task.notes.map { it.kind })
    }

    @Test
    fun `a thread that the list only marks as deleted is as gone as any other`() = runBlocking {
        meanwhile(OutgoingMessage(text = "Round the prices")) { mac.thread("t", """{"deletedAt":"${StandInMac.Then}"}""") }
        assertEquals("Round the prices", task().text)
    }

    @Test
    fun `what the app wrote by itself goes without a word`() = runBlocking {
        meanwhile(OutgoingMessage(text = "/compact", restorable = false))
        delay(500)
        assertTrue(graph.drafts.tasks.first().isEmpty())
        assertTrue(graph.drafts.open(Drafts.thread(host.id, "t")).blank)
    }
}

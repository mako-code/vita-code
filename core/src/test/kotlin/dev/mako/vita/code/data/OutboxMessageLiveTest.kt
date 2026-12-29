package dev.mako.vita.code.data

import dev.mako.vita.code.ServerOnRequest
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.control
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadRecord
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Sends whole messages through the outbox to a real server when VITA_TEST_URL and VITA_TEST_CODES are set. */
@RunWith(ServerOnRequest::class)
@Config(sdk = [35])
class OutboxMessageLiveTest {
    private val url = System.getenv("VITA_TEST_URL")
    private val code = System.getenv("VITA_TEST_CODES").orEmpty().split(',').lastOrNull { it.isNotBlank() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val folder = Files.createTempDirectory("vita").toFile()

    private class Memory(var saved: List<Outgoing> = emptyList()) : OutboxStore {
        override suspend fun read() = saved
        override fun write(entries: List<Outgoing>) { saved = entries }
    }

    @After fun stop() {
        scope.cancel()
        folder.deleteRecursively()
    }

    @Test
    fun `a task starts, takes files, queues, and hands a refused message back`() = runBlocking {
        assumeTrue(url != null && code != null)
        // A refusal only leaves the queue once the encrypted draft is durable.
        PhoneKeys.install()
        val key = SoftwareDpopKey.generate()
        val client = ClientIdentity("Vita outbox test", "0.0.1", false)
        val api = EnvironmentApi(http, url!!.toHttpUrl(), key)
        val id = api.descriptor().environmentId
        val route = SavedRoute.paired(url.toHttpUrl(), api.redeem(code!!, client, bindToKey = true))
        val vault = Vault(folder)
        val connect = Connect(ConnectConfig(), vault, http, { key }, client, scope)
        val connection = EnvironmentConnection(SavedEnvironment(id, "Test", listOf(route)), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client, connect, { true }, ShellCache(folder, scope), scope) { }
        connection.startOnJvm()
        withTimeout(30_000) { connection.link.first { it == Link.Online } }

        val files = AttachmentFiles(folder.resolve("attachments"))
        val drafts = Drafts(vault, files, scope)
        val find = { wanted: String -> connection.takeIf { wanted == id } }
        val uploads = Uploads(find, http, files, scope)
        val store = Memory()
        val outbox = Outbox(store, find, scope, drafts, uploads)
        val project = connection.shell.value.projects.values.first { it.title.contains("demo", ignoreCase = true) }
        // A run that failed half way leaves its thread behind.
        connection.shell.value.threads.values.filter { it.title == "Outbox check" }.forEach { left -> connection.dispatch("thread.delete") { put("threadId", left.id) } }
        val threadId = UUID.randomUUID().toString()
        val model = ModelSelection("devReplay", "showcase")

        suspend fun settled(entry: Outgoing) = withTimeout(30_000) {
            outbox.entries.first { list -> list.none { it.id == entry.id } }
            // The sender finishes persisting the removal before it releases the entry.
            outbox.sending.first { entry.id !in it }
        }
        suspend fun state(until: (ThreadState) -> Boolean): ThreadState = withTimeout(90_000) { connection.thread(threadId).first { it.live && until(it) } }

        val launch = outbox.send(id, threadId, OutgoingMessage(text = "Outbox check", model = model, runtimeMode = "full-access", place = TaskPlace(id, project.id)))
        settled(launch)
        assertTrue("the launch was taken", outbox.delivered.value.any { it.id == launch.id })
        state { now -> now.runs.isNotEmpty() && now.runs.none { it.unfinished } }

        // A picture, a document and a mention in one message, with a changed permission.
        val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
        val picture = files.create("png").also { it.writeBytes(png) }.let { DraftFile(name = "dot.png", mimeType = "image/png", sizeBytes = png.size.toLong(), file = it.name, image = true) }
        val notes = files.create("txt").also { it.writeText("hello") }.let { DraftFile(name = "pasted-text.txt", mimeType = "text/plain", sizeBytes = 5, file = it.name, pasted = true) }
        val mention = threadRecord(id, threadId, "Outbox check")
        val text = "Look at ${picture.record.reference()} and ${notes.record.reference()} from ${mention.reference()}"
        val rich = OutgoingMessage(text = text, files = listOf(picture, notes), records = listOf(picture.record, notes.record, mention), model = model, runtimeMode = "auto-accept-edits")
        settled(outbox.send(id, threadId, rich))
        val withFiles = state { now -> now.messages.any { it.id == rich.messageId } }
        val stored = withFiles.messages.first { it.id == rich.messageId }
        assertEquals("the text is sent exactly as written", text, stored.text)
        assertEquals(listOf("image", "file"), stored.attachments.map { it.type })
        val records = (stored.context?.get("records") as kotlinx.serialization.json.JsonArray).map { it as kotlinx.serialization.json.JsonObject }
        assertEquals(3, records.size)
        assertEquals("records name the uploaded files", stored.attachments.map { it.id }.toSet(), records.mapNotNull { it["attachmentId"].str() }.toSet())
        withTimeout(10_000) { connection.shell.first { it.threads[threadId]?.runtimeMode == "auto-accept-edits" } }

        // While it works, a queued message waits its turn and can be taken out again.
        val busy = OutgoingMessage(text = "Once more", model = model)
        settled(outbox.send(id, threadId, busy))
        val later = OutgoingMessage(text = "Afterwards", model = model, mode = SendMode.Queue)
        settled(outbox.send(id, threadId, later))
        val waiting = state { now -> now.messages.any { it.id == later.messageId } }.control()
        println("running=${waiting.running} canSteer=${waiting.canSteer} queue=${waiting.queue.map { it.text }} context=${waiting.context}")
        waiting.queue.find { it.message?.id == later.messageId }?.let { entry ->
            connection.dispatch("queued-run.edit") { put("threadId", threadId); put("runId", entry.run.id); put("text", "Edited") }
            assertEquals("Edited", state { now -> now.control().queue.any { it.text == "Edited" } || now.control().queue.isEmpty() }.messages.first { it.id == later.messageId }.text)
        }

        // The server refuses an unknown project. Nothing written is lost.
        val refused = OutgoingMessage(text = "Keep me", model = model, place = TaskPlace(id, UUID.randomUUID().toString()))
        settled(outbox.send(id, UUID.randomUUID().toString(), refused))
        val back = drafts.open(Drafts.task(refused.messageId))
        assertEquals("Keep me", back.string)
        assertFalse("the reason is told", back.notice.isNullOrBlank())
        println("refusal: ${back.notice}")
        assertTrue(store.saved.isEmpty())

        connection.dispatch("thread.delete") { put("threadId", threadId) }
        connection.stop()
        scope.coroutineContext.job.cancelAndJoin()

        val restart = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val reopened = Drafts(Vault(folder), files, restart)
            withTimeout(10_000) { reopened.awaitWhole() }
            assertEquals("Keep me", reopened.open(Drafts.task(refused.messageId)).string)
        } finally {
            restart.coroutineContext.job.cancelAndJoin()
        }
    }
}

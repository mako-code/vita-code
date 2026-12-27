package dev.mako.vita.code.data

import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.canArchive
import dev.mako.vita.protocol.seenState
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * A settle made offline goes out only while its thread is as the user saw it. Runs against a real
 * server when VITA_TEST_URL and VITA_TEST_CODES are set, and spends the last code.
 */
class OutboxGuardLiveTest {
    private val url = System.getenv("VITA_TEST_URL")
    private val code = System.getenv("VITA_TEST_CODES").orEmpty().split(',').lastOrNull { it.isNotBlank() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> if ("not mocked" !in error.message.orEmpty()) error.printStackTrace() })
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val key = SoftwareDpopKey.generate()
    private val client = ClientIdentity("Vita outbox test", "0.0.1", false)
    private val folder = Files.createTempDirectory("vita").toFile()

    @Before fun needsServer() = assumeTrue(url != null && code != null)

    @After fun stop() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private class Memory : OutboxStore {
        @Volatile var saved = emptyList<Outgoing>()
        override suspend fun read() = saved
        override fun write(entries: List<Outgoing>) {
            saved = entries
        }
    }

    private fun connection(saved: SavedEnvironment): EnvironmentConnection {
        val connect = Connect(ConnectConfig(), Vault(folder), http, { key }, client, scope)
        val sockets = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
        return EnvironmentConnection(saved, http, sockets, key, client, connect, { true }, ShellCache(folder, scope), scope) { }.also { it.startOnJvm() }
    }

    private suspend fun EnvironmentConnection.row(id: String, until: (ThreadShell) -> Boolean = { true }) =
        shell.first { it.threads[id]?.let(until) == true }.threads.getValue(id)

    private suspend fun EnvironmentConnection.launchThread(): String {
        val id = UUID.randomUUID().toString()
        val project = shell.value.projects.values.first { it.title.contains("demo", ignoreCase = true) }
        call("orchestration.launchThread", buildJsonObject {
            put("commandId", UUID.randomUUID().toString())
            put("creationSource", "mobile")
            put("threadId", id)
            put("projectId", project.id)
            put("title", "Outbox check")
            putJsonObject("modelSelection") { put("instanceId", "devReplay"); put("model", "multi-turn") }
            put("runtimeMode", "full-access")
            put("interactionMode", "default")
            putJsonObject("workspaceStrategy") { put("type", "root") }
            putJsonObject("initialMessage") { put("text", "Say hello"); put("attachments", JsonArray(emptyList())) }
        })
        row(id) { it.canArchive && it.latestRunCompletedAt != null }
        return id
    }

    @Test
    fun `an offline settle is dropped once the thread has moved on, and sent when it has not`() = runBlocking {
        withTimeout(120_000) {
            val address = url!!.toHttpUrl()
            val api = EnvironmentApi(http, address, key)
            val environment = api.descriptor().environmentId
            val credential = api.redeem(code!!, client, bindToKey = true) as Credential.Dpop
            val saved = SavedEnvironment(environment, "x", listOf(SavedRoute.paired(address, credential)))
            val phone = connection(saved)
            val elsewhere = connection(saved)
            listOf(phone, elsewhere).forEach { one -> one.link.first { it == Link.Online } }
            val moved = phone.launchThread()
            val still = phone.launchThread()
            // Moved on just the same, but queued without the guard. It shows what the guard prevents.
            val unguarded = phone.launchThread()

            val store = Memory()
            val outbox = Outbox(store, { id -> phone.takeIf { it.id == id } }, scope, Drafts(Vault(folder), AttachmentFiles(folder), scope), null)
            val sent = CopyOnWriteArraySet<String>()
            scope.launch { outbox.sending.collect { sent += it } }
            suspend fun settle(id: String, guarded: Boolean = true): Outgoing {
                val command = UUID.randomUUID().toString()
                return outbox.add(
                    Outgoing(
                        command, environment, id, "orchestration.dispatchCommand",
                        buildJsonObject { put("type", "thread.settle"); put("commandId", command); put("threadId", id) },
                        seen = phone.shell.value.threads.getValue(id).seenState().takeIf { guarded },
                    ),
                )
            }

            phone.setEnabled(false)
            phone.link.first { it == Link.Off }
            val dropped = settle(moved)
            val delivered = settle(still)
            val blind = settle(unguarded, guarded = false)
            // Another device pins the thread while this phone is away.
            listOf(moved, unguarded).forEach { id ->
                elsewhere.dispatch("thread.pin") { put("threadId", id) }
                elsewhere.row(id) { it.pinnedAt != null }
            }
            delay(500)
            assertEquals("both wait while offline", setOf(dropped.id, delivered.id, blind.id), outbox.entries.value.mapTo(HashSet()) { it.id })
            assertTrue(sent.isEmpty())

            phone.setEnabled(true)
            phone.link.first { it == Link.Online }
            outbox.entries.first { it.isEmpty() }
            assertEquals("the untouched thread is settled", "settled", elsewhere.row(still) { it.settledOverride == "settled" }.settledOverride)
            elsewhere.row(unguarded) { it.settledOverride == "settled" }
            assertEquals("the settle of the thread that moved on never went out", setOf(delivered.id, blind.id), sent.toSet())
            assertEquals("nothing is left on disk", emptyList<Outgoing>(), store.saved)
            val row = elsewhere.row(moved)
            assertTrue("the newer pin wins", row.settledOverride != "settled" && row.pinnedAt != null)

            listOf(moved, still, unguarded).forEach { id -> elsewhere.dispatch("thread.delete") { put("threadId", id) } }
            phone.stop()
            elsewhere.stop()
        }
    }
}

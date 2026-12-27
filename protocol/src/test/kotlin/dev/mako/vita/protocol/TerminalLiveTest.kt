package dev.mako.vita.protocol

import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opens a real terminal when VITA_TEST_URL and VITA_LIVE_CODE are set. */
class TerminalLiveTest {
    @Test
    fun `opens, types, comes back and closes`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_LIVE_CODE")
        assumeTrue(url != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita terminal test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(60_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, true)
            val session = api.get("/api/auth/session", credential).obj()
            println("scopes ${session?.get("scopes") ?: session?.get("permissions")}")
            println("browser ${descriptor.has("serverBrowser")}")
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()
            val shell = ShellReducer()
            socket.stream("orchestration.subscribeShell", buildJsonObject { put("requestCompletionMarker", true) }).first { shell.apply(it.obj()!!); shell.shell.live }
            val thread = shell.shell.threads.values.first()
            val root = shell.shell.projects.getValue(thread.projectId).workspaceRoot
            val terminal = "term-1-${UUID.randomUUID()}"
            fun JsonObjectBuilder.target() { put("threadId", thread.id); put("terminalId", terminal) }
            suspend fun call(method: String, build: JsonObjectBuilder.() -> Unit = {}) = socket.call(method, buildJsonObject { target(); build() })

            var state = TerminalState()
            val screen = StringBuilder()
            suspend fun attach(until: () -> Boolean, onReady: suspend () -> Unit = {}) {
                var ready = false
                socket.stream("terminal.attach", buildJsonObject {
                    target()
                    put("cwd", root)
                    put("worktreePath", null as String?)
                    put("cols", 61)
                    put("rows", 19)
                    if (state.version > 0) put("resume", true)
                    putTerminalCursor(state)
                }).onEach { event ->
                    val step = state.reduce(event.obj()!!)
                    if (step.feed.firstOrNull() == TerminalFeed.Reset) screen.setLength(0)
                    step.feed.filterIsInstance<TerminalFeed.Text>().forEach { screen.append(it.data) }
                    state = step.state
                    if (!ready && state.status == "running") { ready = true; onReady() }
                }.takeWhile { !until() }.toList()
            }
            attach({ "vita-42" in screen }) {
                call("terminal.resize") { put("cols", 61); put("rows", 19) }
                call("terminal.write") { put("data", "echo vita-$((6*7))\r") }
            }
            assertEquals(TerminalGrid(61, 19), state.grid)
            val seen = state.sequence!!

            // While nobody watches, more is printed. Coming back brings only that.
            call("terminal.write") { put("data", "echo back-$((1+1))\r") }
            kotlinx.coroutines.delay(700)
            val before = screen.toString()
            attach({ "back-2" in screen })
            assertTrue("what was there stays", screen.startsWith(before))
            assertTrue("it comes only once", "vita-42" !in screen.substring(before.length))
            assertTrue(state.sequence!! > seen)
            assertEquals(0, state.shell)

            // A split paste with markers, then an answer to a question.
            attach({ "long-ok" in screen }) {
                val text = PasteStart + "#" + "x".repeat(TerminalWriteMax) + PasteEnd
                val parts = chunkTerminalWrite(text)
                parts.forEachIndexed { index, part -> call("terminal.write") { put("data", part); put("bracketedPaste", terminalWritePhase(index, parts.size)) } }
                call("terminal.write") { put("data", "\u0003") }
                call("terminal.write") { put("data", "\u001b[1;1R"); put("reply", true) }
                call("terminal.write") { put("data", "\u0015echo long-$((1))ok | sed s/1//\r") }
            }

            var list: List<TerminalSummary>? = null
            socket.stream("subscribeTerminalMetadata").first { list = list.reduceTerminals(it.obj()!!); true }
            assertEquals("running", list!!.first { it.terminalId == terminal }.status)

            var observed = TerminalState()
            socket.stream("terminal.observe", buildJsonObject { target(); putTerminalCursor(observed) }).first { observed = observed.reduce(it.obj()!!).state; true }
            assertEquals("running", observed.status)

            val watching = launch { attach({ state.generation == null }) }
            kotlinx.coroutines.delay(300)
            call("terminal.clear")
            watching.join()
            call("terminal.close") { put("deleteHistory", true) }

            val tabs = PreviewTabs(thread.id)
            tabs.list(socket.call("preview.list", buildJsonObject { put("threadId", thread.id) }).obj()!!)
            assertTrue(tabs.state.loaded)
            val devices = decodeDeviceState(socket.stream("subscribeDeviceState").first().obj()!!)
            println("tabs ${tabs.state.tabs.size} hosts ${devices.allHosts.map { it.label }} statuses ${devices.hostStatuses}")
            println("ticket ${api.ticket(credential, "media").length}")
            socket.close()
        }
        scope.cancel()
    }
}

package dev.mako.vita.protocol

import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Agents, setups, background work, sharing and moves on a disposable replay server with VITA_TEST_URL and VITA_TEST_CODES. */
class ThreadSideLiveTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    private val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
    private lateinit var socket: RpcSocket
    private val shell = ShellReducer()
    private val made = ArrayList<String>()

    private suspend fun call(method: String, build: JsonObjectBuilder.() -> Unit): JsonElement = socket.call(method, buildJsonObject(build))

    private suspend fun dispatch(type: String, build: JsonObjectBuilder.() -> Unit) = call("orchestration.dispatchCommand") {
        put("type", type)
        put("commandId", UUID.randomUUID().toString())
        build()
    }

    /** A business rule may refuse these probes. A schema error means the client sent the wrong request. */
    private suspend fun checkRequest(method: String, build: JsonObjectBuilder.() -> Unit) {
        try {
            call(method, build)
        } catch (error: RpcException) {
            val message = error.message.orEmpty()
            assertTrue("Unrecognized request for $method", "SchemaError" !in message && "Missing key" !in message)
        }
    }

    private suspend fun launch(model: String, worktree: Boolean = false, instance: String = "devReplay"): String {
        val project = shell.shell.projects.values.first { it.title.contains("demo", ignoreCase = true) }
        val id = UUID.randomUUID().toString()
        made += id
        socket.call(
            "orchestration.launchThread",
            launchFields(
                UUID.randomUUID().toString(), id, UUID.randomUUID().toString(), TaskPlace("e", project.id, newWorktree = worktree), "Side check", "Go", emptyList(), emptyList(),
                ModelSelection(instance, model), "full-access", "default",
            ),
        )
        return id
    }

    private fun follow(id: String): Flow<ThreadState> {
        var state = ThreadState()
        return socket.stream("orchestration.subscribeThread", buildJsonObject {
            put("threadId", id)
            put("requestCompletionMarker", true)
            put("acceptBoundedSnapshot", true)
            put("acceptCompactItemBodies", true)
            put("acceptDedupedBodies", true)
        }).map { item -> state = state.reduce(item.obj()!!); state }
    }

    private fun live(block: suspend () -> Unit) = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val codes = System.getenv("VITA_TEST_CODES")?.split(',')
        assumeTrue(url != null && codes != null)
        val code = requireNotNull(codes?.getOrNull(nextCode.getAndIncrement())) {
            "Give ThreadSideLiveTest one disposable pairing code per test in VITA_TEST_CODES."
        }
        val client = ClientIdentity("Vita side test", "0.0.1", false)
        val api = EnvironmentApi(http, url!!.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(120_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, descriptor.has("accessTokenRenewal"))
            socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            try {
                socket.awaitOpen()
                scope.launch {
                    socket.stream("orchestration.subscribeShell", buildJsonObject {
                        put("requestCompletionMarker", true)
                        put("acceptShellDeltas", true)
                        put("omitIdleSubagents", true)
                    }).collect { shell.apply(it.obj()!!) }
                }
                while (!shell.shell.live) delay(50)
                block()
            } finally {
                for (id in made) {
                    try {
                        dispatch("thread.delete") { put("threadId", id) }
                    } catch (_: Exception) {
                        // A launch can be refused before the thread exists. Still clean up the others.
                    }
                }
                socket.close()
                scope.cancel()
            }
        }
    }

    /**
     * Only a replay agent started with `--acp-v2` hands out work. VITA_TEST_AGENTS names its provider instance.
     */
    @Test
    fun `agents and background work read the same as on the server`() {
        val instance = System.getenv("VITA_TEST_AGENTS")
        assumeTrue(instance != null)
        live { checkAgents(checkNotNull(instance)) }
    }

    private suspend fun checkAgents(instance: String) {
        val id = launch("subagents", instance = instance)
        val finished = withTimeout(70_000) {
            follow(id).first { state ->
                state.live && state.runs.isNotEmpty() && state.runs.none { it.unfinished } &&
                    state.subagents.isNotEmpty() && state.subagents.all { isTerminalSubagentStatus(it.status) }
            }
        }
        val family = call("orchestration.getThreadFamily") { put("threadId", id); put("compactShell", true) }.obj()!!
        val rows = family["threads"].arr()!!.map { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it) }
        val children = rows.filter { it.lineage.parentThreadId == id }.map { it.id }.toSet()
        assertTrue(children.isNotEmpty())
        val tree = agentTree(id, finished.runs, finished.subagents, rows, complete = true)
        assertTrue(tree.lines.mapNotNull { it.childThreadId }.containsAll(children))
        assertTrue(tree.lines.none { it.subtreeActive })
        assertEquals(0, tree.running)

        val shellThread = launch("background-shell", instance = instance)
        val row = withTimeout(40_000) {
            while (shell.shell.threads[shellThread]?.pendingBackgroundTasks.isNullOrEmpty()) delay(50)
            shell.shell.threads.getValue(shellThread)
        }
        assertTrue(!backgroundWorkTitle(row.pendingBackgroundTasks).isNullOrBlank())
    }

    @Test
    fun `reads the family of a thread and retains its completed checklist`() = live {
        val id = launch("todo-list")
        withTimeout(20_000) { while (id !in shell.shell.threads) delay(50) }
        val family = call("orchestration.getThreadFamily") { put("threadId", id); put("compactShell", true) }.obj()!!
        assertEquals(listOf(id), family["threads"].arr()!!.map { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it).id })

        // The replay agent may already be done by the time the subscription starts.
        val finished = withTimeout(40_000) {
            follow(id).first { state -> state.live && state.runs.isNotEmpty() && state.runs.none { it.unfinished } }
        }
        val plans = ThreadPlans.read(finished)
        val list = checkNotNull(plans.latest)
        assertEquals(listOf("Inspect package.json", "Inspect tsconfig.json", "Report completion"), list.steps.map { it.text })
        assertEquals(3, list.done)
        assertNull(plans.active)
    }

    @Test
    fun `follows a new worktree and can safely cancel after setup`() = live {
        val id = launch("todo-list", worktree = true)
        val setup = withTimeout(40_000) {
            socket.stream("subscribeWorktreeSetup", buildJsonObject { put("threadId", id); put("includeProjectCheck", true) })
                .mapNotNull { event -> event.obj()?.let { WireJson.decodeFromJsonElement(SetupSnapshot.serializer(), it) } }
                .first { it.phase != "running" }
        }
        assertEquals(id, setup.threadId)
        val path = checkNotNull(setup.worktreePath)
        withTimeout(15_000) { while (shell.shell.threads[id]?.worktreePath != path) delay(50) }
        val current = shell.shell
        val project = current.projects.getValue(current.threads.getValue(id).projectId)
        check(path.isNotBlank() && comparablePath(path) != comparablePath(project.workspaceRoot))
        try {
            assertEquals("done", setup.phase)
            call("worktreeSetup.cancel") { put("threadId", id) }
            withTimeout(20_000) { follow(id).first { it.live && it.runs.any { run -> run.startedAt != null } } }
        } finally {
            // T3 refuses to remove a folder while even one thread points to it.
            dispatch("thread.delete") { put("threadId", id) }
            made.remove(id)
            withTimeout(15_000) { while (id in shell.shell.threads) delay(50) }
            call("vcs.removeWorktree") { put("cwd", project.workspaceRoot); put("path", path) }
        }
    }

    @Test
    fun `every request around a thread is understood`() = live {
        val id = launch("todo-list")
        withTimeout(40_000) { follow(id).first { it.live && it.runs.isNotEmpty() && it.runs.none { run -> run.unfinished } } }
        checkRequest("orchestration.stopWorkflow") { put("threadId", id); put("subagentId", "node:none") }
        checkRequest("orchestration.getNativeChildWork") { put("threadId", id) }
        checkRequest("threadHandoff.options") { put("threadId", id) }
        checkRequest("threadHandoff.start") { put("threadId", id); put("environmentId", UUID.randomUUID().toString()) }
        checkRequest("threadHandoff.cancel") { put("threadId", id); put("handoffId", "none") }
        checkRequest("threadHandoff.adopt") { put("threadId", id) }
        checkRequest("guestShare.create") { put("threadId", id) }
        checkRequest("peerLinks.names") {}
        checkRequest("peerLinks.pairClient") { put("environmentId", UUID.randomUUID().toString()) }
        checkRequest("provider.mcpSignIn.start") { put("threadId", id); put("providerThreadId", "provider-thread:none"); put("server", "none") }
        checkRequest("provider.mcpSignIn.complete") { put("threadId", id); put("providerThreadId", "provider-thread:none"); put("server", "none"); put("callbackUrl", "http://127.0.0.1/callback?code=x") }
        for ((type, fields) in listOf<Pair<String, JsonObjectBuilder.() -> Unit>>(
            "thread.stop" to {}, "thread.guest-share.close" to {}, "thread.guest-message.dismiss" to { put("guestMessageId", "none") },
            "subagent.stop" to { put("runId", "run:none"); put("subagentId", "node:none") },
            "message.dispatch" to {
                put("messageId", UUID.randomUUID().toString()); put("guestMessageId", "none"); put("text", ""); put("attachments", JsonArray(emptyList()))
                put("dispatchMode", buildJsonObject { put("type", "queue_after_active") }); put("createdBy", "user"); put("creationSource", "mobile")
            },
        )) checkRequest("orchestration.dispatchCommand") { put("type", type); put("commandId", UUID.randomUUID().toString()); put("threadId", id); fields() }
        withTimeout(15_000) { while (id !in shell.shell.threads) delay(50) }
    }

    private companion object {
        val nextCode = AtomicInteger()
    }
}

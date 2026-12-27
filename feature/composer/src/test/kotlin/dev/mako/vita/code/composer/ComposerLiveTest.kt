package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Connect
import dev.mako.vita.code.data.ConnectConfig
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.ShellCache
import dev.mako.vita.code.data.Vault
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.DraftAnswer
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.GitStatus
import dev.mako.vita.protocol.GitStatusReducer
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.answers
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.launchFields
import dev.mako.vita.protocol.messageFields
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.quickStep
import dev.mako.vita.protocol.str
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Tries every request the composer makes on a real server when VITA_TEST_URL and VITA_TEST_CODES are set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ComposerLiveTest {
    private val url = System.getenv("VITA_TEST_URL")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val folder = Files.createTempDirectory("vita").toFile()
    private val threads = ArrayList<String>()

    @After fun stop() {
        scope.cancel()
        folder.deleteRecursively()
    }

    /** The connection's own module makes these for the app, so here they are made by hand. */
    private inline fun <reified T> make(vararg parts: Any): T =
        T::class.java.declaredConstructors.first { it.parameterCount == parts.size }.also { it.isAccessible = true }.newInstance(*parts) as T

    private suspend fun connect(): EnvironmentConnection {
        assumeTrue(url != null && codes.isNotEmpty())
        val key = SoftwareDpopKey.generate()
        val client = ClientIdentity("Vita composer test", "0.0.1", false)
        val api = EnvironmentApi(http, url!!.toHttpUrl(), key)
        val id = api.descriptor().environmentId
        val route = SavedRoute.paired(url.toHttpUrl(), api.redeem(codes.removeAt(0), client, bindToKey = true))
        val connect = make<Connect>(ConnectConfig(), Vault(folder), http, { key }, client, scope)
        return make<EnvironmentConnection>(SavedEnvironment(id, "Test", listOf(route)), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client, connect, { true }, ShellCache(folder, scope), scope, { })
            .also { it.start(); withTimeout(30_000) { it.link.first { now -> now == Link.Online }; it.config.first { now -> now != null } } }
    }

    private suspend fun EnvironmentConnection.launch(model: String, mode: String = "full-access"): String {
        val project = shell.value.projects.values.first { it.title.contains("demo", ignoreCase = true) }
        val id = UUID.randomUUID().toString()
        threads += id
        call("orchestration.launchThread", launchFields(UUID.randomUUID().toString(), id, UUID.randomUUID().toString(), TaskPlace(this.id, project.id), "Composer check", "Go", emptyList(), emptyList(), ModelSelection("devReplay", model), mode, "default"))
        return id
    }

    private suspend fun EnvironmentConnection.facts(thread: String, until: (ThreadFacts) -> Boolean): ThreadFacts =
        withTimeout(60_000) { thread(thread).map { factsOf(it, shell.value.threads[thread], config.value, System.currentTimeMillis()) }.first { it.live && until(it) } }

    private suspend fun EnvironmentConnection.finish() {
        threads.forEach { id -> runCatching { dispatch("thread.delete") { put("threadId", id) } } }
        stop()
    }

    /** What the server says to a request, so that one refusal does not hide the next. */
    private suspend fun EnvironmentConnection.tries(method: String, build: JsonObjectBuilder.() -> Unit = {}): JsonElement? = try {
        call(method, buildJsonObject(build)).also { println("ok    $method ${it.toString().take(150)}") }
    } catch (error: RpcException) {
        println("ERROR $method ${error.errorTag}: ${error.message?.take(300)}")
        wrong += "$method: ${error.message?.take(200)}"
        null
    }

    private val wrong = ArrayList<String>()

    @Test
    fun `looks things up the way the server expects`() = runBlocking {
        val host = connect()
        val project = host.shell.value.projects.values.first { it.title.contains("demo", ignoreCase = true) }
        val cwd = project.workspaceRoot
        val catalog = ModelCatalog.of(host.config.value, project.id, cwd)
        println("models ${catalog.usable.map { it.key }}")
        assertNull(catalog.problem(ModelSelection("devReplay", "showcase")))
        assertNotNull(catalog.pick(null, null, null))
        host.tries("projects.searchEntries") { put("cwd", cwd); put("query", ""); put("limit", 50) }
        host.tries("projects.readFile") { put("cwd", cwd); put("relativePath", "t3.json"); put("allowMissing", true) }
        host.tries("orchestration.searchThreads") { put("query", "check"); put("limit", 10); if (host.descriptor.value!!.has("shellOlderSettled")) { put("titlesOnly", true); put("olderSettledBefore", java.time.Instant.now().toString()) } }
        host.tries("peerLinks.names")
        host.tries("server.refreshProviders") { put("modelCatalogOnly", true) }
        host.tries("server.refreshProviders") { put("instanceId", "devReplay"); put("cwd", cwd) }
        host.tries("server.getProviderRuntimeModeLimits") { put("instanceId", "devReplay"); put("cwd", cwd) }
        host.tries("filesystem.browse") { put("partialPath", "$cwd/") }
        val missing = host.tries("filesystem.getMetadata") { put("paths", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("/nowhere/at/all")) }) }
        assertTrue(missing.obj()?.get("entries").arr()?.first() is kotlinx.serialization.json.JsonNull)
        host.tries("server.discoverSourceControl")
        host.tries("vcs.refreshStatus") { put("cwd", cwd) }
        host.tries("workspace.listFolders") { put("projectId", project.id) }
        host.tries("workspace.taskFolder") { put("worktreePath", cwd) }
        host.tries("orchestration.getThreadLinkMetadata") { put("threadIds", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("nope")) }) }
        println("refs ${listRefs(host, cwd, limit = 5).refs}")
        val reducer = GitStatusReducer()
        val status: GitStatus = withTimeout(20_000) { host.follow("subscribeVcsStatus", buildJsonObject { put("cwd", cwd); put("omitWorkingTreeFiles", true) }).map { it.obj()?.let(reducer::apply) }.first { it != null }!! }
        println("status ${status.summary} → ${status.quickStep()}")
        if (host.descriptor.value!!.has("projectCloneTracking")) println("clones ${withTimeout(10_000) { host.follow("subscribeProjectClones").first() }}")
        val model = catalog.usable.first()
        listOf(!model.favorite, model.favorite).forEach { on ->
            host.tries("server.updateSettings") {
                putJsonObject("patch") { put("setModelFavorites", buildJsonArray { add(buildJsonObject { put("provider", model.instanceId); put("model", model.slug); put("favorite", on) }) }) }
            }
        }
        println("voice " + runCatching { host.get("/api/voice/status").toString().take(200) } + runCatching { host.get("/api/voice/cloud/keys").toString().take(200) })
        host.finish()
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `approvals, questions, stop, resume, forks and secrets`() = runBlocking {
        val host = connect()
        // An approval is shown with its command and answered with feedback or a plain decision.
        val approval = host.launch("approval", "approval-required")
        val asked = host.facts(approval) { it.approvals.isNotEmpty() }
        val request = asked.approvals.first()
        println("approval ${request.item.requestKind} ${request.item.prompt?.take(80)} ${request.request?.responseCapability} options=${request.item.options}")
        host.dispatch("runtime-request.respond") { put("threadId", approval); put("requestId", request.item.requestId); put("decision", "decline") }
        host.facts(approval) { facts -> facts.approvals.none { it.item.requestId == request.item.requestId } }

        val question = host.launch("question")
        val open = host.facts(question) { it.pending.any { one -> one.item.type == "user_input_request" } }.pending.first { it.item.type == "user_input_request" }
        println("question ${open.item.questions.map { it.question to it.options.map { option -> option.answer() } }}")
        val body = answers(open.item.questions, open.item.questions.associate { it.id to if (it.options.isEmpty()) DraftAnswer(typed = "Fine") else DraftAnswer(listOf(it.options.first().answer())) })
        host.dispatch("runtime-request.respond") { put("threadId", question); put("requestId", open.item.requestId); put("answers", body!!) }
        host.facts(question) { facts -> facts.pending.none { it.item.requestId == open.item.requestId } }

        // Stop holds the thread, and resuming goes on where it was.
        val busy = host.launch("bench-stream")
        val running = host.facts(busy) { it.control.activeRun?.status == "running" }
        // The agent's session arrives a moment after its run does.
        assertTrue(host.facts(busy) { it.control.canSteer || !it.control.running }.control.canSteer)
        host.dispatch("run.interrupt") { put("threadId", busy); put("runId", running.control.activeRun!!.id); put("holdQueue", true) }
        val stopped = host.facts(busy) { !it.control.running }
        println("stopped resumable=${stopped.control.resumableRunId} canResume=${stopped.control.canResume} stop=${stopped.control.stop}")
        stopped.control.resumableRunId?.let { run ->
            val fields = messageFields(UUID.randomUUID().toString(), "Continue where you left off.", emptyList(), emptyList(), null, null, continuationOf = run)
            host.dispatch("message.dispatch") { put("threadId", busy); fields.forEach { (name, value) -> put(name, value) } }
            host.facts(busy) { it.latestRunId != run }
        }

        // Side chats and forks copy a thread without touching it.
        listOf<JsonObject>(buildJsonObject { put("type", "latest_stable") }, buildJsonObject { put("type", "run"); put("runId", stopped.forkRunId) }).forEachIndexed { index, point ->
            val target = UUID.randomUUID().toString().also { threads += it }
            runCatching {
                host.dispatch("thread.fork") {
                    put("createdBy", "user"); put("creationSource", "mobile"); put("sourceThreadId", busy); put("targetThreadId", target)
                    put("sourcePoint", point); if (index == 0) put("sideChat", true); put("title", "Aside")
                }
            }.onFailure { wrong += "fork $point: ${it.message}" }
        }
        if (host.descriptor.value!!.has("pastedSecretFiles") || host.config.value?.pastedSecretFiles == true) {
            println("secret file ${host.tries("secrets.storePasted") { put("threadId", busy); put("value", "not-a-real-key") }.obj()?.get("file").str()}")
        }
        host.tries("worktreeSetup.cancel") { put("threadId", busy) }
        host.tries("threadHandoff.options") { put("threadId", busy) }
        host.tries("orchestration.forceStopThread") { put("threadId", busy) }
        host.finish()
        assertEquals(emptyList<String>(), wrong)
    }

    private companion object {
        val codes = System.getenv("VITA_TEST_CODES").orEmpty().split(',').filter { it.isNotBlank() }.toMutableList()
    }
}

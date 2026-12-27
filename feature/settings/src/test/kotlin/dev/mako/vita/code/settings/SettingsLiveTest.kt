package dev.mako.vita.code.settings

import java.time.ZoneOffset
import java.time.LocalDate
import dev.mako.vita.protocol.UsageWindow
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.UsageSummary
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs against a real server when VITA_TEST_URL and VITA_TEST_CODE are set, and leaves it as it was. */
class SettingsLiveTest {
    @Test
    fun `settings, usage and tasks are taken as this app writes them`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        assumeTrue(url != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita settings test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(90_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, descriptor.has("accessTokenRenewal"))
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()
            // Names the request that does not answer.
            suspend fun ask(method: String) = checkNotNull(withTimeoutOrNull(15_000) { socket.call(method, JsonObject(emptyMap())) }) { "$method did not answer" }
            suspend fun config() = socket.call("server.getConfig", JsonObject(emptyMap())).obj()!!
            suspend fun settings() = config()["settings"].obj()!!
            suspend fun write(writes: List<SettingsWrite>) = writes.forEach { one -> socket.call("server.updateSettings", buildJsonObject { put("patch", one.patch) }) }

            val shell = ShellReducer()
            socket.stream("orchestration.subscribeShell", buildJsonObject { put("requestCompletionMarker", true); put("acceptShellDeltas", true) }).first { shell.apply(it.obj()!!); shell.shell.live }
            val project = shell.shell.projects.values.first { it.title.contains("demo", ignoreCase = true) }

            // A project's own value, and giving it up again.
            val key = "branchNameInstructions"
            suspend fun target() = SettingsTarget("e", "e", project.id, settings())
            val had = target().overrides[key]
            try {
                write(planSettings(listOf(target()), change(key, JsonPrimitive("vita check"))))
                assertEquals("vita check", target().overrides[key].str())
                write(planSettingsReset(listOf(target()), setOf(key)))
                assertNull(target().overrides[key])
            } finally {
                if (had != null) write(planSettings(listOf(target()), change(key, had)))
            }

            assertNotNull(UsageSummary.read(socket.call("server.getUsageSummary", UsageWindow(7, LocalDate.now(ZoneOffset.UTC).minusDays(6), LocalDate.now(ZoneOffset.UTC), ZoneOffset.UTC).input(null))))
            ask("server.discoverSourceControl")
            withTimeout(15_000) { socket.stream("server.getDatabaseStorage").first() }
            ask("mcpGateway.servers")
            ask("tools.agentMcpServers")
            ask("issueTrackers.list")
            ask("peerLinks.list")
            assertTrue(api.get("/api/voice/status", credential).obj()!!.containsKey("supported"))
            assertTrue(socket.call("vcs.listRefs", buildJsonObject { put("cwd", project.workspaceRoot); put("limit", 100) }).obj()!!["refs"].arr() != null)

            // Tasks are made paused, so none of them ever runs.
            suspend fun tasks() = socket.stream("scheduledTasks.subscribe", JsonObject(emptyMap())).first().obj()!!["tasks"].arr().orEmpty().mapNotNull { it.obj() }
            val now = dev.mako.vita.protocol.ServerConfig.of(config())
            val model = ModelCatalog.of(now, project.id, project.workspaceRoot).pick(null, null, null)!!
            val title = "Vita check ${System.nanoTime()}"
            fun request(draft: TaskDraft, task: JsonObject?) = taskRequest(draft, task, task, model, draft.runtimeMode, "main", now.can("scheduledTaskThreadModes"), now.can("scheduledTaskGateScripts"), java.util.UUID.randomUUID().toString())
            val draft = TaskDraft(title, "Do nothing", project.id, model = model, enabled = false)
            try {
                val hook = TaskSchedule(TaskWhen.Webhook, replayKey = "{{body.id}}", filters = listOf(WebhookFilter("body.action", FilterTest.OneOf, "a, b")))
                listOf(TaskSchedule(), TaskSchedule(TaskWhen.Interval, minutes = "1,5"), hook).forEachIndexed { index, schedule -> socket.call("scheduledTasks.upsert", request(draft.copy(title = "$title $index", schedule = schedule), null)) }
                val made = tasks().filter { it["title"].str().orEmpty().startsWith(title) }.sortedBy { it["title"].str() }
                assertEquals(3, made.size)
                assertEquals(TaskSchedule(), TaskDraft.of(made[0]).schedule)
                assertEquals("1.5", TaskDraft.of(made[1]).schedule.minutes)
                // An edit of the name must leave the webhook's conditions alone.
                socket.call("scheduledTasks.upsert", request(TaskDraft.of(made[2]).copy(prompt = "Still nothing"), made[2]))
                val edited = tasks().first { it["id"] == made[2]["id"] }
                assertEquals("Still nothing", edited["prompt"].str())
                assertEquals(hook.filters, TaskDraft.of(edited).schedule.filters)
                assertEquals("{{body.id}}", TaskDraft.of(edited).schedule.replayKey)
                assertEquals(false, edited["enabled"].bool())
            } finally {
                tasks().filter { it["title"].str().orEmpty().startsWith(title) }.forEach { socket.call("scheduledTasks.delete", change("id", it["id"] ?: JsonNull)) }
            }
            socket.close()
        }
        scope.cancel()
    }
}

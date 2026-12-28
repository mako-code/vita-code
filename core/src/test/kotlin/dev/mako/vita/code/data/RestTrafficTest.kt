package dev.mako.vita.code.data

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.taskList
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import mockwebserver3.MockResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two agents write as fast as the real ones do. What of that reaches a phone that only shows one line of each? */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RestTrafficTest {
    private val mac = StandInMac("""{"wsAckWindow":4}""")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val agents = listOf("a", "b")
    private val sequence = AtomicLong(1_000)
    private val looks = AtomicInteger()
    @Volatile private var done = 1
    @Volatile private var turn = "r1"
    @Volatile private var listed = true

    private fun todo(id: String) = """{"id":"$id-todo","threadId":"$id","runId":"$turn","ordinal":2,"status":"running","updatedAt":"${Instant.now()}","type":"todo_list","steps":[${(1..3).joinToString { """{"id":"s$it","text":"Step $it","status":"${if (it <= done) "completed" else "pending"}"}""" }}]}"""
    private fun run() = """{"id":"$turn","ordinal":1,"status":"running","requestedAt":"${StandInMac.Then}","startedAt":"${StandInMac.Then}"}"""
    private fun projection(id: String) = """{"thread":{"id":"$id"},"runs":[${run()}],"messages":[],"turnItems":[${if (listed) todo(id) else ""}]}"""

    /** What the server sends for each breath of an agent: its words to whoever follows it, and its row to the list. */
    private fun writes(id: String, words: Int) {
        mac.push("orchestration.subscribeThread/$id", json("""{"kind":"event","sequence":${sequence.incrementAndGet()},"event":{"type":"message.updated","payload":{"id":"$id-m","role":"assistant","runId":"$turn","text":"${"word ".repeat(words % 200)}","streaming":true,"createdAt":"${StandInMac.Then}","updatedAt":"${Instant.now()}"}}}"""))
        patch(id, """"itemCount":${words / 40},"updatedAt":"${Instant.now()}","latestVisibleMessage":{"id":"$id-m","role":"assistant","text":"${"word ".repeat(words % 30)}","updatedAt":"${Instant.now()}"}""")
    }
    private fun patch(id: String, fields: String) =
        mac.push("orchestration.subscribeShell", json("""{"kind":"thread.patched","location":"active","sequence":${sequence.incrementAndGet()},"threadId":"$id","patch":{$fields}}"""))

    private fun world(block: suspend (EnvironmentConnection) -> Unit) {
        for (id in agents) {
            mac.thread(id, """{"activeRunId":"r1","latestRunId":"r1","status":"running","latestRunStartedAt":"${StandInMac.Then}"}""", """{"runs":[${run()}]}""")
            mac.pages["/api/orchestration/threads/$id/bounded"] = {
                looks.incrementAndGet()
                MockResponse.Builder().code(200).body("""{"snapshotSequence":${sequence.get()},"projection":${projection(id)}}""").build()
            }
        }
        mac.answers["orchestration.getTurnItem"] = { asked -> json("""{"item":${todo(asked["threadId"].str()!!)}}""") }
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val folder = Files.createTempDirectory("rest").toFile()
        val key = SoftwareDpopKey.generate()
        val client = ClientIdentity("Vita rest test", "0.0.1", false)
        val connection = EnvironmentConnection(
            SavedEnvironment(mac.id, "Mac", listOf(SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("token")))), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client,
            Connect(ConnectConfig(), Vault(folder), http, { key }, client, scope), { true }, ShellCache(java.io.File(folder, "shells"), scope), scope, { },
        )
        try {
            connection.start()
            runBlocking {
                withTimeout(20_000) { connection.link.first { it == Link.Online } }
                block(connection)
            }
        } finally {
            connection.stop()
            scope.cancel()
            mac.close()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
            folder.deleteRecursively()
        }
    }

    private class Load(val told: Double, val heard: Double, val lists: Double, val looks: Int) {
        override fun toString() = "${"%.1f".format(told)} messages a second to the phone, ${"%.1f".format(heard)} back, ${"%.1f".format(lists)} new lists, $looks looks"
    }

    /** Counts for [ms], and by the time that really went by, which on a busy machine is more. */
    private suspend fun load(connection: EnvironmentConnection, ms: Long, shown: CoroutineScope.() -> List<Job>): Load {
        val writing = scope.launch { var words = 0; while (isActive) { agents.forEach { writes(it, words) }; words++; delay(50) } }
        val lists = AtomicInteger()
        val counting = scope.launch { connection.shell.collect { lists.incrementAndGet() } }
        val screens = scope.shown()
        delay(1_000)
        mac.told.set(0); mac.heard.set(0); lists.set(0); looks.set(0)
        val from = System.nanoTime()
        delay(ms)
        val seconds = (System.nanoTime() - from) / 1e9
        val load = Load(mac.told.get() / seconds, mac.heard.get() / seconds, lists.get() / seconds, looks.get())
        (screens + counting + writing).forEach { it.cancel(); it.join() }
        return load
    }

    @Test
    fun `a line about an agent does not cost every word of it`() = world { connection ->
        // As Home did it in 0.3.1: the progress line and the plan of each agent followed its whole conversation.
        val before = load(connection, 3_000) { agents.flatMap { id -> List(2) { launch { connection.thread(id).collect { } } } } }
        // Long enough for the next look of each line, which comes after three seconds, on a busy machine too.
        val after = load(connection, 4_000) { agents.map { id -> launch { connection.work(id).collect { } } } }
        println("~~ before: $before\n~~ after: $after")
        assertEquals("every line is looked at again within seconds", agents.toSet(), mac.asked("orchestration.getTurnItem").map { it["threadId"].str() }.toSet())
        // What is left is the thread list itself.
        assertTrue("$after, before $before", after.told < before.told * 0.45)
        assertTrue("$after, before $before", after.heard < before.heard * 0.5)
        assertTrue("$after", after.lists <= 1.5)
    }

    /** The line of one agent as [EnvironmentConnection.work] gives it, looked at more often than every three seconds. */
    private fun EnvironmentConnection.quickly(id: String) = Glances(this, this@RestTrafficTest.scope, every = LookMs).work(id)

    @Test
    fun `a step that is done shows within seconds, and a new turn is seen at once`() = world { connection ->
        var seen: Pair<String?, Int?> = null to null
        val watching = scope.launch { connection.quickly("a").collect { seen = it.state.activeRun?.id to it.state.taskList()?.done } }
        suspend fun until(what: String, ms: Long, ready: () -> Boolean) { val end = System.nanoTime() + ms * 1_000_000; while (!ready()) { assertTrue("$what, but there is $seen", System.nanoTime() < end); delay(20) } }
        until("the plan", 4_000) { seen == "r1" to 1 }
        done = 2
        patch("a", """"updatedAt":"${Instant.now()}"""")
        until("the next step", 6_000) { seen == "r1" to 2 }
        assertEquals("only the list was asked for", 1, looks.get())
        turn = "r2"; done = 0
        patch("a", """"activeRunId":"r2","latestRunId":"r2"""")
        until("the new turn", 6_000) { seen == "r2" to 0 }
        // Nobody works, so there is nothing to look at.
        patch("a", """"activeRunId":${JsonNull}""")
        withTimeout(5_000) { connection.shell.first { it.threads["a"]?.activeRunId == null } }
        delay(2 * LookMs)
        val asked = looks.get() + mac.asked("orchestration.getTurnItem").size
        delay(5 * LookMs)
        assertEquals(asked, looks.get() + mac.asked("orchestration.getTurnItem").size)
        watching.cancel()
    }

    @Test
    fun `a step that was done after a shared look shows although nothing else happens`() = world { connection ->
        val glances = Glances(connection, scope, every = LookMs)
        val before = withTimeout(5_000) { connection.shell.first { it.live && it.threads["a"]?.activeRunId != null } }.threads["a"]
        assertEquals(1, glances.look("a")?.taskList()?.done)
        done = 2
        patch("a", """"updatedAt":"${Instant.now()}"""")
        withTimeout(5_000) { connection.shell.first { it.threads["a"] != before } }
        withTimeout(5_000) { glances.work("a").first { it.state.taskList()?.done == 2 } }
        Unit
    }

    @Test
    fun `an answer that is refused or can't be read leaves the line as it was, and the next one is taken`() = world { connection ->
        val usual = mac.answers.getValue("orchestration.getTurnItem")
        var seen = 0
        var broken: Throwable? = null
        val given = AtomicInteger()
        val watching = scope.launch { runCatching { connection.quickly("a").collect { seen = it.state.taskList()!!.done } }.onFailure { broken = it } }
        withTimeout(5_000) { while (seen != 1) delay(20) }
        for ((round, answer) in listOf<(kotlinx.serialization.json.JsonObject) -> kotlinx.serialization.json.JsonElement>({ throw dev.mako.vita.code.testing.Refusal("Busy", "Not now") }, { json("""{"item":{"id":"a-todo","type":"todo_list"}}""") }).withIndex()) {
            mac.answers["orchestration.getTurnItem"] = { asked -> given.incrementAndGet(); answer(asked) }
            patch("a", """"updatedAt":"${Instant.now()}"""")
            withTimeout(6_000) { while (given.get() <= round) delay(20) }
            // It has the answer by its next look.
            delay(2 * LookMs)
        }
        assertEquals(1, seen)
        mac.answers["orchestration.getTurnItem"] = usual
        done = 3
        patch("a", """"updatedAt":"${Instant.now()}"""")
        withTimeout(6_000) { while (seen != 3) delay(20) }
        assertEquals(null, broken)
        mac.pages["/api/orchestration/threads/a/bounded"] = { MockResponse.Builder().code(200).body("no page").build() }
        assertEquals("a page that can't be read", null, connection.look("a"))
        watching.cancel()
    }

    @Test
    fun `what a list shows is not held back`() = world { connection ->
        val writing = scope.launch { var words = 0; while (isActive) { writes("a", words++); delay(50) } }
        delay(300)
        val from = System.nanoTime()
        patch("a", """"title":"A better name"""")
        withTimeout(5_000) { connection.shell.first { it.threads["a"]?.title == "A better name" } }
        val ms = (System.nanoTime() - from) / 1_000_000
        writing.cancel()
        assertTrue("$ms ms", ms < 500)
    }

    @Test
    fun `a thread that was deleted ends whoever shows something of it without a fault`() = world { phone ->
        mac.gone += "a"
        withTimeout(20_000) { assertTrue("nothing is known of it", phone.thread("a").toList().none { it.live }) }
    }

    private companion object { const val LookMs = 250L }
}

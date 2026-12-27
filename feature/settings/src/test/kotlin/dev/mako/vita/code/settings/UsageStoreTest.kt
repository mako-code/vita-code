package dev.mako.vita.code.settings

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The store over the app's own connection, against a computer that only this test plays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UsageStoreTest {
    private val mac = StandInMac("""{"shellThreadFamilies":true}""")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val folder get() = File(RuntimeEnvironment.getApplication().filesDir, "usage")
    private val written get() = folder.listFiles().orEmpty().any { it.name.endsWith(".json") }
    private lateinit var graph: Graph
    private lateinit var host: EnvironmentConnection
    private val now = System.currentTimeMillis()
    private fun iso(ago: Long) = Instant.ofEpochMilli(now - ago).toString()

    private fun until(what: String, met: () -> Boolean) {
        repeat(1000) { if (met()) return; org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
        error("Never: $what")
    }

    private fun turns(vararg tokens: Int) = """"providerThreads":[{"id":"pt","providerInstanceId":"codex"}],"providerTurns":[${tokens.joinToString(",") { """{"providerThreadId":"pt","startedAt":"${iso(60_000)}","completedAt":"${iso(30_000)}","model":"m","turnTokenUsage":{"usageStatus":"complete","inputTokens":$it,"outputTokens":0}}""" }}]"""

    @Before fun begin() {
        folder.deleteRecursively()
        SoftKeyStore.install()
        mac.thread("t", """{"latestRunStartedAt":"${iso(60_000)}"}""")
        mac.thread("old", """{"latestRunStartedAt":"${iso(40L * 86_400_000)}"}""")
        mac.answers["orchestration.getArchivedShellSnapshot"] = { json("""{"threads":[]}""") }
        mac.answers["orchestration.getThreadFamily"] = { json("""{"threads":[${StandInMac.row("h", """{"lineage":{"parentThreadId":"t","rootThreadId":"t","relationshipToParent":"subagent"},"latestRunStartedAt":"${iso(50_000)}"}""")}]}""") }
        mac.answers["orchestration.getThreadProjection"] = { asked -> if (asked["threadId"].str() == "h") json("{${turns(7)}}") else json("{${turns(100, 200)}}") }
        graph = Graph(RuntimeEnvironment.getApplication(), scope)
        until("the saved computers") { graph.environments.connections.value != null }
        val http = OkHttpClient()
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        host = make.newInstance(
            SavedEnvironment(mac.id, StandInMac.Label, listOf(SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("stand-in")))), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(),
            SoftwareDpopKey.generate(), ClientIdentity("Vita test", "0.0.1", false), graph.connect, yes, part("cache"), scope, saved,
        ) as EnvironmentConnection
        @Suppress("UNCHECKED_CAST")
        (part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>).value = listOf(host)
        host.start()
        until("connected") { host.link.value == Link.Online && host.config.value != null && host.shell.value.live }
        mac.config = JsonObject(mac.config + json("""{"environment":{"capabilities":{"shellThreadFamilies":true}}}"""))
        until("what it can") { host.config.value.can("shellThreadFamilies") }
    }

    @After fun end() {
        scope.cancel()
        mac.close()
    }

    @Test
    fun `turns are read for threads of the period, with their helpers, and never twice`() = runBlocking {
        val store = UsageStore.of(graph)
        val week = now - 7 * 86_400_000L
        store.loadTurns(host, week)
        val read = store.turns.value.getValue(mac.id)
        assertFalse(read.failed)
        assertEquals("the one of forty days ago is not asked for", setOf("t", "h"), read.threads.keys)
        assertEquals("the helper stands under the thread the user sees", "t", read.threads.getValue("h").root)
        assertEquals(300L, read.threads.getValue("t").turns.sumOf { it.tokens!!.total })
        val asked = mac.asked("orchestration.getThreadProjection")
        assertEquals(2, asked.size)
        assertTrue("only the part that is needed", asked.all { (it["fields"] as JsonArray).size == 2 })

        store.loadTurns(host, week, force = true)
        assertEquals("nothing has changed, so nothing is asked again", 2, mac.asked("orchestration.getThreadProjection").size)
        mac.thread("t", """{"latestRunStartedAt":"${iso(0)}"}""")
        until("the change") { host.shell.value.threads["t"]?.latestRunStartedAt.let { it != null && it > now - 60_000 } }
        store.loadTurns(host, week, force = true)
        assertEquals("only the one that changed", 3, mac.asked("orchestration.getThreadProjection").size)
    }

    @Test
    fun `a scan of several families finishes every root once and forgets the removed computer`() = runBlocking {
        repeat(24) { i -> mac.thread("more$i", """{"latestRunStartedAt":"${iso(30_000)}"}""") }
        until("the additional families") { (0 until 24).all { "more$it" in host.shell.value.threads } }
        val store = UsageStore.of(graph)
        store.loadTurns(host, now - 7 * 86_400_000L)
        val totals = store.turns.value.getValue(mac.id)
        assertEquals(25, totals.all)
        assertEquals(totals.all, totals.done)
        assertEquals(26, totals.threads.size)
        assertEquals(26, mac.asked("orchestration.getThreadProjection").size)
        graph.environments.remove(mac.id)
        until("its turns have left memory") { mac.id !in store.turns.value }
    }

    @Test fun `a changed grant drops the previous totals and bypasses their freshness period`() = runBlocking {
        var revision = "old"
        mac.answers["server.getUsageSummary"] = { json("""{"contractVersion":6,"readAt":"${iso(0)}","revision":"$revision","buckets":[]}""") }
        val store = UsageStore.of(graph)
        store.load(host, UsageAsk.Recent)
        store.load(host, UsageAsk.Today)
        assertEquals(2, store.answers.value.size)
        revision = "fresh"
        store.invalidateUsage(mac.id)
        until("old windows are gone") { store.answers.value.isEmpty() }
        store.load(host, UsageAsk.Recent)
        assertEquals("fresh", store.answers.value.getValue(mac.id to UsageAsk.Recent).summary?.revision)
    }

    @Test
    fun `the last numbers outlive the app and stay while new ones are on their way`() = runBlocking {
        fun answer(tokens: Int) = json("""{"contractVersion":6,"readAt":"${iso(0)}","revision":"$tokens","sources":[{"fingerprint":{"hostId":"h","provider":"codex","resolvedHomePath":"/c","volumeId":"1"},"status":"ok","distinctSessions":1}],
            "pricing":{"status":"fresh","source":"https://x/litellm/y","fetchedAt":"${iso(0)}","knownModels":1},"buckets":[{"day":"2026-12-22","provider":"codex","model":"m","sourcePath":"/c","totals":{"outputTokens":$tokens},"costUsd":1,"cacheSavingsUsd":0,"costSource":"modelPriced","records":1,"unpricedRecords":0,"sessions":1}]}""")
        mac.answers["server.getUsageSummary"] = { answer(5) }
        val store = UsageStore.of(graph)
        store.load(host, UsageAsk.Recent)
        assertEquals(5L, store.answers.value.getValue(mac.id to UsageAsk.Recent).summary!!.buckets.single().totals.total)
        store.load(host, UsageAsk.Sessions7)
        val counted = store.answers.value.getValue(mac.id to UsageAsk.Sessions7).summary!!
        assertEquals("only the count is kept", 0 to 1L, counted.buckets.size to counted.sources.single().distinctSessions)
        until("written down") { written }

        // Another start of the app, and the computer now refuses.
        val later = Graph(RuntimeEnvironment.getApplication(), scope)
        until("its saved computers") { later.environments.connections.value != null }
        @Suppress("UNCHECKED_CAST")
        (later.environments.javaClass.getDeclaredField("_connections").apply { isAccessible = true }.get(later.environments) as MutableStateFlow<List<EnvironmentConnection>?>).value = listOf(host)
        val next = UsageStore.of(later)
        until("read again") { next.answers.value.isNotEmpty() }
        mac.answers["server.getUsageSummary"] = { throw Refusal("UsageReadError", "no") }
        next.load(host, UsageAsk.Recent)
        val kept = next.answers.value.getValue(mac.id to UsageAsk.Recent)
        assertTrue(kept.failed)
        assertNotNull("yesterday's numbers are better than none", kept.summary)
        assertEquals("https://x/litellm/y", kept.summary!!.pricing.source)

        // There are titles of threads in it, so it goes with the computer.
        graph.environments.remove(mac.id)
        until("forgotten") { !written }
        until("its cached summaries have left memory") { store.answers.value.keys.none { it.first == mac.id } }
    }
}

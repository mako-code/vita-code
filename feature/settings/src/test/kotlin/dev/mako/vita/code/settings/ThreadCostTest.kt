package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.Costs
import dev.mako.vita.code.data.costOf
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What one thread has cost, by the turns and prices that also make the page about usage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThreadCostTest {
    private val mac = StandInMac("""{"shellThreadFamilies":true}""")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var graph: Graph
    private lateinit var host: EnvironmentConnection
    private val now = System.currentTimeMillis()
    private fun iso(ago: Long) = Instant.ofEpochMilli(now - ago).toString()

    private fun until(what: String, met: () -> Boolean) {
        repeat(1000) { if (met()) return; org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
        error("Never: $what")
    }

    private fun turns(vararg uses: Pair<String, Int>) = json("""{"providerThreads":[{"id":"pt","providerInstanceId":"codex"}],"providerTurns":[${uses.joinToString(",") { (model, tokens) ->
        """{"providerThreadId":"pt","startedAt":"${iso(60_000)}","completedAt":"${iso(30_000)}","model":"$model","turnTokenUsage":{"usageStatus":"complete","inputTokens":0,"outputTokens":$tokens}}"""
    }}]}""")

    /** A million tokens of the model m cost ten dollars. Nobody knows what the others do. */
    private fun prices() = json("""{"contractVersion":6,"readAt":"${iso(0)}","revision":"1","sources":[{"fingerprint":{"hostId":"h","provider":"codex","resolvedHomePath":"/c","volumeId":"1"},"status":"ok","distinctSessions":1}],"pricing":{"status":"fresh","source":"x","fetchedAt":"${iso(0)}","knownModels":1},
        "buckets":[{"day":"${java.time.LocalDate.now()}","provider":"codex","model":"m","sourcePath":"/c","totals":{"outputTokens":1000000},"costUsd":10,"cacheSavingsUsd":0,"costSource":"modelPriced","records":1,"unpricedRecords":0,"sessions":1}]}""")

    @Before fun begin() {
        File(RuntimeEnvironment.getApplication().filesDir, "usage").deleteRecursively()
        SoftKeyStore.install()
        mac.thread("t", """{"latestRunStartedAt":"${iso(60_000)}"}""")
        mac.thread("free", """{"latestRunStartedAt":"${iso(60_000)}"}""")
        mac.answers["orchestration.getArchivedShellSnapshot"] = { json("""{"threads":[]}""") }
        mac.answers["orchestration.getThreadFamily"] = { asked ->
            json(if (asked["threadId"].str() == "t") """{"threads":[${StandInMac.row("h", """{"lineage":{"parentThreadId":"t","rootThreadId":"t","relationshipToParent":"subagent"},"latestRunStartedAt":"${iso(50_000)}"}""")}]}""" else """{"threads":[]}""")
        }
        mac.answers["orchestration.getThreadProjection"] = { asked ->
            when (asked["threadId"].str()) { "h" -> turns("m[1m]" to 50_000); "free" -> turns("new" to 5_000); else -> turns("m" to 100_000, "m" to 200_000) }
        }
        mac.answers["server.getUsageSummary"] = { prices() }
        graph = Graph(RuntimeEnvironment.getApplication(), scope)
        host = graph.follows(mac)
        mac.config = JsonObject(mac.config + json("""{"environment":{"capabilities":{"shellThreadFamilies":true}}}"""))
        until("what it can") { host.config.value.can("shellThreadFamilies") }
    }

    @After fun end() {
        scope.cancel()
        mac.close()
    }

    @Test
    fun `a chat and its helpers add up to what the page about usage counts`() = runBlocking {
        val store = UsageStore.of(graph)
        val cost = store.costOf(host, "t") { }
        assertEquals(2, cost.turns)
        assertEquals(350_000L to 3.5, cost.all.tokens to cost.all.worth)
        assertEquals("the helper's name for the model has its memory in it", 50_000L to 0.5, cost.helpers!!.tokens to cost.helpers!!.worth)
        assertFalse(cost.all.unpriced)
        store.loadTurns(host, now - 7 * 86_400_000L)
        val page = store.turns.value.getValue(mac.id).threads.values.filter { it.root == "t" }
        assertEquals(page.sumOf { thread -> thread.turns.sumOf { it.tokens!!.total } }, cost.all.tokens)
    }

    @Test
    fun `a model without a price has none, and is not free`() = runBlocking {
        val cost = UsageStore.of(graph).costOf(host, "free") { }
        assertEquals(5_000L, cost.all.tokens)
        assertEquals(null, cost.all.worth)
        assertTrue(cost.all.unpriced)
        assertEquals(null, cost.helpers)
    }

    @Test
    fun `a partly known price says that it is only part of it`() {
        val some = Costs(10, 2.0) + Costs(5, null, unpriced = true)
        assertEquals(Costs(15, 2.0, unpriced = true), some)
    }
}

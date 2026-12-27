package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class YearHistoryTest {
    private val now = Instant.parse("2026-12-01T14:00:00Z").toEpochMilli()
    private fun history(
        prompts: String = "",
        settled: String = "",
        turns: String = "",
        tasks: String = "",
        spend: String = "null",
        threads: String = "\"a\",\"b\"",
    ): JsonObject = WireJson.parseToJsonElement("""{"threads":[$threads],"models":[{"name":"Small","family":"codex"},{"name":"Large","family":"claude"}],
        "prompts":[$prompts],"settled":[$settled],"turns":[$turns],"tasks":[$tasks],"spend":$spend}""").obj()!!
    private fun prompt(at: Long = now, thread: Int = 0, other: String = "") = """{"t":$thread,"at":$at,"f":"codex","m":0$other}"""
    private fun report(vararg input: JsonObject): YearReport = YearHistory().apply { input.forEach(::add) }.report(ZoneOffset.UTC)

    @Test fun `copies of moved chats count once but simultaneous tasks on a machine can be distinct`() {
        val prompts = listOf(prompt(), prompt(thread = 1), prompt(now + 2100)).joinToString()
        val task = """{"t":0,"at":$now,"from":1,"to":0}"""
        val first = history(prompts, "[0,$now]", tasks = "$task,$task")
        val second = history(prompt(thread = 1), "[1,$now]", tasks = task.replace("\"t\":0", "\"t\":1"), threads = "\"b\",\"a\"")
        val recap = report(first, second)
        assertEquals(3, recap.prompts)
        assertEquals(2, recap.conversations)
        assertEquals(1, recap.settled)
        assertEquals(2, recap.longest)
        assertEquals(mapOf("Small" to 3), recap.models)
        assertEquals(2, recap.handoffs)
        assertEquals(mapOf(("Large" to "Small") to 2), recap.pairs)
    }

    @Test fun `count bursts by thread, always in order, and ignore commands and invalid indices`() {
        val prompts = listOf(
            prompt(now + 5_000), prompt(), prompt(now + 1_900), prompt(now + 3_000), prompt(now + 3_100, other = ",\"untyped\":1"),
            prompt(now + 1, 1, ",\"phone\":1"), prompt(thread = 22), prompt(RecapYear.start - 1), prompt(RecapYear.end),
            """{"t":4294967296,"at":$now}""", """{"t":0,"at":1.5}""",
        ).joinToString()
        val recap = report(history(prompts))
        assertEquals(3, recap.prompts)
        assertEquals(1, recap.phone)
        assertEquals(14, recap.busiestHour)
        assertTrue(recap.highlights.isEmpty())
    }

    @Test fun `only overlapping intervals contribute to the peak and each one contributes at most one day`() {
        val turns = "[0,$now,${now + 4000}],[1,${now + 1000},${now + 2000}],[1,${now + 2000},${now + 3000}]," +
            "[0,${now + 8000},${now + 8000}],[1,${now + 7000},${now + 172800000}]"
        val recap = report(history(turns = turns), history(turns = turns))
        assertEquals(2, recap.peak)
        assertEquals(now + 1000, recap.peakAt)
        assertEquals(86_406_000L, recap.recentWorkMs)
    }

    @Test fun `six in the morning starts a local day and the first day stays in the reporting year`() {
        val times = listOf("2026-01-01T00:01:00Z", "2026-03-29T03:59:00Z", "2026-03-29T04:00:00Z", "2026-03-30T04:00:00Z")
        val recap = YearHistory().apply { add(history(times.joinToString { prompt(Instant.parse(it).toEpochMilli()) })) }
            .report(ZoneId.of("Europe/Berlin"))
        assertEquals(listOf("2026-01-01", "2026-03-28", "2026-03-29", "2026-03-30"), recap.daily.keys.map { it.toString() })
        assertEquals(3, recap.streak)
        assertEquals(6, recap.busiestHour)
        assertEquals(3, recap.months[2])
    }

    @Test fun `price estimates keep the largest copy per chat and model without double charging a move`() {
        fun prices(amount: Int) = """{"since":$now,"items":[{"t":0,"m":0,"usd":$amount},{"t":1,"usd":2.5},{"t":1,"m":1,"usd":-20}],
            "byDay":[[0,$now,$amount],[1,$now,2.5]]}"""
        val costs = report(history(spend = prices(3)), history(spend = prices(8))).spend!!
        assertEquals(10.5, costs.usd, 0.0)
        assertEquals(mapOf("Small" to 8.0), costs.models)
        assertEquals(LocalDate.of(2026, 12, 1), costs.peakDay)
        assertEquals(10.5, costs.peakUsd!!, 0.0)
        assertNull(report(history()).spend)
    }

    @Test fun `comparisons need enough prompts and are limited to the thirty day window`() {
        fun sample(n: Int, at: Long = now) = report(history((0 until n).joinToString { prompt(at + 5_000 * it, 1, ",\"phone\":1") }))
        assertTrue(sample(49).highlights.isEmpty())
        assertTrue(sample(100, RecapYear.start).highlights.isEmpty())
        assertEquals(1, sample(50).highlights.single { it.measure == YearHighlight.Measure.Phone }.top)
        // Commands count among the fifty that are compared, but not among the prompts it takes to compare at all.
        fun typed(n: Int) = report(history((0 until 60).joinToString { prompt(now + 5_000 * it, 1, ",\"phone\":1" + if (it < n) "" else ",\"untyped\":1") }))
        assertEquals(19, typed(19).prompts)
        assertTrue(typed(19).highlights.isEmpty())
        assertEquals(1, typed(20).highlights.single { it.measure == YearHighlight.Measure.Phone }.top)
    }

    @Test
    fun `a narrow projection excludes automatic turns, private names and unrelated tasks`() {
        val history = YearProjection(ServerConfig())
        val chat = ThreadShell("first", "private-project", "private-title", ModelSelection("work", "private-model"), createdAt = now, settledAt = now)
        val rows = WireJson.parseToJsonElement("""{
            "runs":[
             {"id":"auto","userMessageId":"automation:42","requestedAt":"2026-12-01T14:00:00Z"},
             {"id":"hand","userMessageId":"9e6d0166-9017-4a2d-b1ab-dedf0a1c12ca","requestedAt":"2026-12-01T14:01:00Z",
              "startedAt":"2026-12-01T14:01:00Z","completedAt":"2026-12-01T14:01:19Z",
              "providerInstanceId":"work","modelSelection":{"model":"private-model"}}],
            "subagents":[{"origin":"app_owned","runId":"hand","completedAt":"2026-12-01T14:01:27Z"},
                         {"origin":"provider","completedAt":"2026-12-01T14:01:28Z"}]
        }""").obj()!!
        history.read(chat, rows)
        history.read(chat.copy(id = "secondary", latestRunStartedAt = now + 60_000, latestRunCompletedAt = now + 80_000), null)
        val data = history.history()
        assertTrue("private-" !in data.toString())
        val report = YearHistory().apply { add(data) }.report(ZoneOffset.UTC)
        assertEquals(1, report.prompts)
        assertEquals(1, report.settled)
        assertEquals(1, report.handoffs)
        assertEquals(2, report.peak)
        assertEquals(39_000L, report.recentWorkMs)
    }

    @Test
    fun `older hosts returning message bodies or no runs are rejected before accumulating anything`() {
        val history = YearProjection(ServerConfig())
        val chat = ThreadShell("first", "p", "chat", ModelSelection("work", "small"), createdAt = now)
        for (row in listOf("""{"runs":[],"turnItems":[{}]}""", """{"runs":[],"visibleTurnItems":[{}]}""", "{}")) {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                history.read(chat, WireJson.parseToJsonElement(row).obj()!!)
            }
        }
        assertTrue(history.history()["threads"].arr()!!.isEmpty())
    }

    @Test
    fun `the UTC end is exclusive even where the last working day is already December 22`() {
        val history = history(listOf(prompt(RecapYear.end - 3000), prompt(RecapYear.end)).joinToString())
        val result = YearHistory().apply { add(history) }.report(ZoneId.of("Pacific/Kiritimati"))
        assertEquals(1, result.prompts)
        assertEquals(LocalDate.of(2026, 12, 22), result.busiest)
    }
}

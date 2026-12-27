package dev.mako.vita.protocol

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A small log written by hand. Every sum here was added up on paper. */
class UsageLedgerTest {
    @Test fun helperPricesRequireEveryUsedCategory() {
        val bucket = UsageBucket("2026-01-01", provider = "codex", model = "m", totals = TokenCounts(100, outputTokens = 20),
            categoryCostUsd = CostByType(input = 0.1, output = 0.2))
        val price = TokenPrices.of(listOf(UsageEntry("s", "f", UsageAgent.Codex, bucket))).getValue("m")
        assertEquals(0.06, price.coveredWorth(TokenCounts(10, outputTokens = 5))!!, 0.000001)
        org.junit.Assert.assertNull(price.coveredWorth(TokenCounts(10, cachedInputTokens = 5)))
    }

    private val utc = ZoneId.of("UTC")
    private val noon = Instant.parse("2026-12-22T12:00:00Z")

    private fun bucket(day: String, model: String, cost: Double, tokens: TokenCounts, path: String, provider: String = "claude", hour: String? = null, split: CostByType? = null) =
        UsageBucket(day, hour, provider, model, path, tokens, cost, records = 1, categoryCostUsd = split)

    private fun report(id: String, vararg buckets: UsageBucket, host: String = id, at: String = "2026-12-22T11:00:00Z") = UsageReport(
        id, id, UsageSummary(6, at, buckets.toList(), buckets.map { it.provider to it.sourcePath!! }.distinct().map { (provider, path) -> UsageScan(UsageFingerprint(host, provider, path, "1:1"), distinctSessions = 1) }),
    )

    private fun login(id: String, home: String?, email: String?, driver: String = "claudeAgent", endpoint: String? = null, name: String? = null) = ServerProvider(
        id, driver, name, auth = ServerProvider.Auth("authenticated", email = email, endpoint = endpoint), continuation = home?.let { "claude:home:$it" },
        limits = if (endpoint == null) LimitReport("2026-12-22T11:00:00Z", listOf(LimitWindow("five_hour", "session", "5 hours", 40.0))) else null,
    )

    private fun hub(vararg emails: String) = LimitHub("h", "cliproxy", "Hub", "http://127.0.0.1:1/x", "http://127.0.0.1:1", "2026-12-22T11:00:00Z", emails.map {
        HubAccount(it, "claudeAgent", it, "Max", null, null, LimitReport("2026-12-22T11:00:00Z", listOf(LimitWindow("five_hour", "session", "5 hours", 10.0))))
    }, emptyList(), emptyList(), null)

    private fun source(id: String, vararg logins: ServerProvider, hubs: List<LimitHub> = emptyList()) = LimitSource(id, id, LimitFacts(logins.toList(), hubs))

    @Test
    fun `one account on two computers is one, and all together are the sum of the parts`() {
        val book = usageBook(listOf(
            report("mac", bucket("2026-12-21", "opus", 2.0, TokenCounts(100, 1000, 50, 30), "/u/.claude/projects"), bucket("2026-12-22", "opus", 1.0, TokenCounts(outputTokens = 10), "/u/.claude-two/projects")),
            report("box", bucket("2026-12-22", "sonnet", 0.5, TokenCounts(outputTokens = 7), "/home/u/.claude/projects")),
        ))
        val accounts = usageAccounts(listOf(source("mac", login("a", "/u/.claude", "sam@x.dev"), login("b", "/u/.claude-two", "kim@x.dev")), source("box", login("c", "/home/u/.claude", "sam@x.dev"))), book)
        assertEquals(listOf("Claude · sam", "Claude · kim"), accounts.map { it.name })
        fun cost(account: UsageAccount) = book.only({ it.folder in account.folders }).totals.spent.cost
        assertEquals(listOf(2.5, 1.0), accounts.map(::cost))
        assertEquals(3.5, book.totals.spent.cost, 1e-9)
        assertEquals(1180L + 10 + 7, book.totals.spent.tokens)
        assertTrue(accounts.all { it.sharesWith.isEmpty() })
        assertEquals(setOf("mac" to "a", "box" to "c"), accounts[0].logins)
    }

    @Test
    fun `a folder that begins like another is not its own`() {
        val book = usageBook(listOf(report("mac", bucket("2026-12-22", "opus", 1.0, TokenCounts(outputTokens = 1), "/u/.claude-two/projects"))))
        val accounts = usageAccounts(listOf(source("mac", login("a", "/u/.claude", "sam@x.dev"), login("b", "/u/.claude-two", "kim@x.dev"))), book)
        assertEquals(listOf(0, 1), accounts.map { it.folders.size })
    }

    @Test
    fun `accounts behind a hub have one log, which counts once and says so`() {
        val book = usageBook(listOf(report("mac", bucket("2026-12-22", "opus", 4.0, TokenCounts(outputTokens = 9), "/u/.claude/projects"))))
        val accounts = usageAccounts(listOf(source("mac", login("a", "/u/.claude", null, endpoint = "http://127.0.0.1:1"), hubs = listOf(hub("one@x.dev", "two@x.dev")))), book)
        assertEquals(listOf("Claude · one", "Claude · two"), accounts.map { it.name })
        assertEquals(listOf(setOf(accounts[1].key), setOf(accounts[0].key)), accounts.map { it.sharesWith })
        val owners = usageOwners(accounts, book)
        assertEquals(2, owners.single().accounts.size)
        assertEquals("never twice", 4.0, owners.sumOf { owner -> book.only({ it.folder in owner.folders }).totals.spent.cost }, 1e-9)
    }

    @Test
    fun `what an account used stays when it is gone, and names differ`() {
        val book = usageBook(listOf(report("mac", bucket("2026-12-22", "gpt", 1.0, TokenCounts(outputTokens = 1), "/u/.codex/sessions", "codex"))))
        assertEquals(listOf("Codex"), usageAccounts(listOf(source("mac")), book).map { it.name })
        val alike = listOf(source("mac", login("a", "/a", "sam@one.dev"), login("b", "/b", "sam@two.dev"), login("c", "/c", "kim@x.dev", name = "Work")))
        assertEquals(listOf("Claude · sam@one", "Claude · sam@two", "Work"), usageAccounts(alike, UsageBook()).map { it.name })
    }

    @Test
    fun `a turn is priced by the list its computer uses`() {
        val split = CostByType(input = 1.0, cacheRead = 0.2, cacheWrite = 0.5, output = 3.0)
        val book = usageBook(listOf(report("mac", bucket("2026-12-22", "opus", 4.7, TokenCounts(1000, 2000, 400, 200), "/p", split = split), bucket("2026-12-22", "free", 0.0, TokenCounts(outputTokens = 5), "/p").let { it.copy(unpricedRecords = 1) })))
        val prices = TokenPrices.of(book.entries)
        assertEquals(setOf("opus"), prices.keys)
        assertEquals("the whole gives the whole", 4.7, prices.getValue("opus").worth(TokenCounts(1000, 2000, 400, 200)), 1e-9)
        assertEquals(0.1 + 0.015, prices.getValue("opus").worth(TokenCounts(uncachedInputTokens = 100, outputTokens = 1)), 1e-9)
    }

    @Test
    fun `turns are read with the cache taken out of the input`() {
        val turns = readTurns(WireJson.parseToJsonElement(
            """{"providerThreads":[{"id":"t","providerInstanceId":"claude-two"}],"providerTurns":[
            {"providerThreadId":"t","startedAt":"2026-12-22T10:00:00.000Z","completedAt":"2026-12-22T10:05:00.000Z","model":"old","turnTokenUsage":{"usageStatus":"complete","inputTokens":1000,"cachedInputTokens":700,"cacheCreationTokens":100,"outputTokens":50,"reasoningTokens":20,"models":["opus"]}},
            {"providerThreadId":"t","startedAt":"2026-12-22T11:00:00.000Z","completedAt":null,"model":"opus","turnTokenUsage":{"usageStatus":"unavailable"}},
            {"providerThreadId":"t","startedAt":"2026-12-22T11:30:00.000Z","turnTokenUsage":{"usageStatus":"complete","inputTokens":0,"outputTokens":0,"localCommand":true}},
            {"providerThreadId":"t","startedAt":null}]}""",
        ).obj()!!)
        assertEquals(2, turns.size)
        assertEquals(TokenCounts(200, 700, 100, 50, 20), turns[0].tokens)
        assertEquals("opus", turns[0].model)
        assertEquals("claude-two", turns[0].instanceId)
        assertEquals(300_000L, turns[0].lasted)
        assertNull(turns[1].tokens)
        assertNull(turns[1].lasted)
    }

    @Test
    fun `helpers count for the thread and not as turns`() {
        fun turn(thread: String, tokens: Long?, worth: Double?, helper: Boolean = false, minutes: Int = 1) =
            PlacedTurn("mac", thread, "p", TurnUse("a", "opus", 0, minutes * 60_000L, tokens?.let { TokenCounts(outputTokens = it) }), worth, helper)
        val facts = TurnFacts.of(listOf(turn("one", 100, 1.0), turn("one", 300, 3.0, helper = true, minutes = 90), turn("two", 200, 2.0, minutes = 7), turn("two", null, null)))
        assertEquals(3, facts.turns)
        assertEquals(mapOf("one" to 4.0, "two" to 2.0), facts.threads.associate { it.threadId to it.spent.cost })
        assertEquals("a turn nobody measured is not zero", 150L, facts.average!!.tokens)
        assertEquals(7 * 60_000L, facts.longest!!.use.lasted)
        assertEquals(1.5, facts.perModel.getValue("opus").cost, 1e-9)
    }

    @Test
    fun `a turn over midnight counts for both days by its time, and as a turn for the day it began`() {
        val use = TurnUse("a", "opus", startedAt = 1_000, endedAt = 5_000, tokens = TokenCounts(outputTokens = 400))
        assertEquals(0.75, use.inside(2_000, 9_000), 1e-9)
        assertEquals(0.25, use.inside(0, 2_000), 1e-9)
        assertEquals(0.0, use.inside(6_000, 9_000), 1e-9)
        assertEquals("one that still runs is where it began", 1.0, use.copy(endedAt = null).inside(0, 2_000), 1e-9)
        val later = TurnFacts.of(listOf(PlacedTurn("mac", "t", "p", use, 4.0, helper = false, inside = 0.75, began = false)))
        assertEquals(0, later.turns)
        assertEquals(300L, later.threads.single().spent.tokens)
        assertEquals(3.0, later.threads.single().spent.cost, 1e-9)
    }

    @Test
    fun `hours begin at midnight where the user is, also on a half hour`() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        val asked = UsageWindow.hoursOf(LocalDate.parse("2026-12-22"), noon, kolkata)
        assertEquals("2026-12-21T18:30:00Z", asked.slots.first())
        val stretch = UsageStretch.of(UsageSpan.Today, noon, kolkata, null)
        assertEquals(24, stretch.slots.size)
        val book = usageBook(listOf(report("mac", bucket("2026-12-22", "opus", 1.0, TokenCounts(outputTokens = 1), "/p", hour = "2026-12-21T18:30:00.000Z"))))
        assertTrue("an hour is found however a server writes it", book.entries.single().slot in stretch.keys)
    }

    @Test
    fun `days the clocks change have 23 and 25 hours, and no request more than 24`() {
        val berlin = ZoneId.of("Europe/Berlin")
        fun hours(at: String) = UsageStretch.of(UsageSpan.Today, Instant.parse(at), berlin, null).slots.size
        assertEquals(23, hours("2026-03-29T12:00:00Z"))
        assertEquals(25, hours("2026-10-25T12:00:00Z"))
        assertEquals(24, UsageWindow.hoursOf(LocalDate.parse("2026-10-25"), Instant.parse("2026-10-26T12:00:00Z"), berlin).slots.size)
        // The same moment is another day elsewhere.
        assertEquals("2026-12-23", UsageWindow.last(7, Instant.parse("2026-12-22T20:00:00Z"), ZoneId.of("Asia/Tokyo")).slots.last())
    }

    @Test
    fun `a week is compared with the week before, and today with yesterday by now`() {
        val entries = (0..13).map { back -> bucket(LocalDate.parse("2026-12-22").minusDays(back.toLong()).toString(), "opus", if (back < 7) 2.0 else 1.0, TokenCounts(outputTokens = 100), "/p") }
        val book = usageBook(listOf(report("mac", *entries.toTypedArray())))
        val week = UsageStretch.of(UsageSpan.Week, noon, utc, book.first)
        assertEquals(listOf("2026-12-16", "2026-12-22"), listOf(week.slots.first().keys.single(), week.slots.last().keys.single()))
        val before = book.before(week)!!
        assertEquals("six days and the half of the seventh that has passed today", 6.5, before.cost, 1e-9)
        assertEquals(14 / 6.5 - 1, changeOf(book.only({ it.slot in week.keys }).totals.spent.cost, before.cost)!!, 1e-9)

        val hours = usageBook(listOf(report("mac", *(0..23).map { bucket("2026-12-21", "opus", 1.0, TokenCounts(outputTokens = 1), "/p", hour = "2026-12-21T%02d:00:00.000Z".format(it)) }.toTypedArray())))
        assertEquals(12.5, hours.before(UsageStretch.of(UsageSpan.Today, Instant.parse("2026-12-22T12:30:00Z"), utc, null))!!.cost, 1e-9)
    }

    @Test
    fun `nothing is compared with days nobody knows, nor with nothing`() {
        val young = LocalDate.parse("2026-12-12")
        assertNull(UsageBook().before(UsageStretch.of(UsageSpan.Week, noon, utc, young)))
        assertNotNull(UsageBook().before(UsageStretch.of(UsageSpan.Week, noon, utc, LocalDate.parse("2026-12-10"))))
        assertNull(UsageBook().before(UsageStretch.of(UsageSpan.All, noon, utc, young)))
        assertNull(changeOf(5.0, 0.0))
        assertNull("nobody reads eleven thousand percent", changeOf(120.0, 1.0))
    }

    @Test
    fun `all there is stands by day for a while and then by week`() {
        val short = UsageStretch.of(UsageSpan.All, noon, utc, LocalDate.parse("2026-11-22"))
        assertEquals(31, short.slots.size)
        assertEquals("ninety days stand by day", 90, UsageStretch.of(UsageSpan.Quarter, noon, utc, LocalDate.parse("2026-01-01")).slots.size)
        val long = UsageStretch.of(UsageSpan.All, noon, utc, LocalDate.parse("2026-01-01"))
        assertEquals(51, long.slots.size)
        assertEquals("2026-12-22", long.slots.last().keys.last())
        assertEquals("no day is lost", 356, long.keys.size)
        assertEquals("nothing known yet is still a week wide", 7, UsageStretch.of(UsageSpan.All, noon, utc, null).slots.size)
    }
}

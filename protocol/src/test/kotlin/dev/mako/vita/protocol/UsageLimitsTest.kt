package dev.mako.vita.protocol

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageLimitsTest {
    private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()

    private fun window(id: String, kind: String, used: Int, resets: String?, minutes: Int? = null) =
        """{"id":"$id","kind":"$kind","label":"$kind","usedPercent":$used${resets?.let { ""","resetsAt":"$it"""" }.orEmpty()}${minutes?.let { ""","windowDurationMins":$it""" }.orEmpty()}}"""

    private fun login(id: String, driver: String, email: String?, plan: String?, windows: List<String>, checked: String = "2026-12-22T11:59:00Z", extra: String = "") =
        """{"instanceId":"$id","driver":"$driver","auth":{"status":"authenticated"${email?.let { ""","email":"$it"""" }.orEmpty()}${plan?.let { ""","label":"$it"""" }.orEmpty()}},
            "usageLimits":{"checkedAt":"$checked","windows":[${windows.joinToString(",")}]$extra}}"""

    private fun source(id: String, vararg logins: String) =
        LimitSource(id, id, ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${logins.joinToString(",")}]}""").obj()!!).limits)

    @Test
    fun `one account on two computers counts once, with the fresher numbers`() {
        val old = login("claude", "claudeAgent", "A@x.dev", "Max", listOf(window("five_hour", "session", 10, null)), "2026-12-22T10:00:00Z")
        val new = login("claude", "claudeAgent", "a@x.dev ", "Max", listOf(window("five_hour", "session", 40, null)))
        val accounts = collectLimitAccounts(listOf(source("mac", old), source("vps", new)))
        assertEquals(1, accounts.size)
        assertEquals(listOf("mac", "vps"), accounts[0].environments.map { it.environmentId })
        assertEquals(60, collectLimitPools(accounts, now)[0].windows[0].remainingPercent)
    }

    @Test
    fun `accounts are weighed by plan until one plan is unknown`() {
        fun remaining(second: String) = collectLimitPools(
            collectLimitAccounts(
                listOf(
                    source(
                        "mac",
                        login("a", "codex", "a@x.dev", "ChatGPT Plus Subscription", listOf(window("primary", "session", 100, null))),
                        login("b", "codex", "b@x.dev", second, listOf(window("primary", "session", 0, null))),
                    ),
                ),
            ),
            now,
        )[0].windows[0].remainingPercent
        assertEquals(95, remaining("ChatGPT Pro 200 Subscription"))
        assertEquals(50, remaining("Something new"))
    }

    @Test
    fun `a spent week blocks the session until the later reset`() {
        val windows = listOf(
            window("five_hour", "session", 20, "2026-12-22T14:00:00Z", 300),
            window("seven_day", "weekly", 100, "2026-12-24T12:00:00Z", 10_080),
        )
        val session = collectLimitPools(collectLimitAccounts(listOf(source("mac", login("c", "claudeAgent", "a@x.dev", "Max", windows)))), now)[0].windows[0]
        assertEquals(0, session.remainingPercent)
        assertNull(session.pace)
        assertEquals(Instant.parse("2026-12-24T12:00:00Z").toEpochMilli(), session.resets.single().at)
        assertEquals(100, session.resets.single().restoresPercent)
    }

    @Test
    fun `a session without a time of its own comes back with the spent week`() {
        val week = Instant.parse("2026-12-24T12:00:00Z").toEpochMilli()
        fun back(session: String?, at: Long = now) = collectLimitPools(collectLimitAccounts(listOf(source("mac", login("c", "claudeAgent", "a@x.dev", "Max", listOf(
            window("five_hour", "session", 20, session, 300), window("seven_day", "weekly", 100, "2026-12-24T12:00:00Z", 10_080),
        ))))), at)[0].windows[0].let { it.remainingPercent to it.resets.map { reset -> reset.at to reset.restoresPercent } }
        assertEquals("none has begun", 0 to listOf(week to 100), back(null))
        assertEquals("the last one is over", 0 to listOf(week to 100), back("2026-12-22T11:00:00Z"))
        assertEquals("nobody has read it since the week opened", 0 to listOf(week to 100), back(null, at = week + 3_600_000))
        assertEquals("the week was over when it was read", 0 to listOf(Instant.parse("2026-12-22T09:00:00Z").toEpochMilli() to 100), collectLimitPools(collectLimitAccounts(listOf(source("mac", login("c", "claudeAgent", "a@x.dev", "Max", listOf(
            window("five_hour", "session", 20, null, 300), window("seven_day", "weekly", 100, "2026-12-22T09:00:00Z", 10_080),
        ))))), now)[0].windows[0].let { it.remainingPercent to it.resets.map { reset -> reset.at to reset.restoresPercent } })
    }

    @Test
    fun `pace compares what is spent with the time that has passed`() {
        fun pace(used: Int) = collectLimitPools(
            collectLimitAccounts(listOf(source("mac", login("c", "claudeAgent", "a@x.dev", null, listOf(window("seven_day", "weekly", used, "2026-12-26T00:00:00Z", 10_080)))))), now,
        )[0].windows[0]
        assertEquals(50, pace(50).evenRemainingPercent)
        assertEquals(LimitPace.On, pace(54).pace)
        assertEquals(LimitPace.Ahead, pace(60).pace)
        assertEquals(LimitPace.Under, pace(40).pace)
    }

    @Test
    fun `a failed read is not shown as an account`() {
        val failed = login("c", "claudeAgent", "a@x.dev", null, listOf(window("five_hour", "session", 20, null)), extra = ""","unavailable":{"reason":"probeFailed"}""")
        assertEquals(emptyList<LimitAccount>(), collectLimitAccounts(listOf(source("mac", failed))))
    }

    @Test
    fun `agents and hubs without numbers say why`() {
        fun agent(id: String, more: String) = login(id, id, null, null, emptyList(), extra = ",$more")
        val config = """{"providers":[
            ${agent("locked", "\"needsUsageAccess\":true")},${agent("free", "\"unavailable\":{\"reason\":\"unsupported\"}")},${agent("told", "\"unavailable\":{\"reason\":\"unsupported\",\"message\":\"Pays by use.\"}")},
            ${agent("linked", "\"unavailable\":{\"reason\":\"unsupported\",\"message\":\"See the page.\"},\"externalUsage\":{\"label\":\"Page\",\"url\":\"https://x.dev\"}")},${agent("broken", "\"unavailable\":{\"reason\":\"probeFailed\"}")},
            ${login("silent", "silent", null, null, emptyList())},${login("fine", "fine", null, null, listOf(window("w", "weekly", 1, null)))}],
            "usageLimitSources":[{"id":"1","kind":"cliproxy","label":"Hub","checkedAt":"","accounts":[],"unreadProviders":["qwen","kimi"]},{"id":"2","kind":"http","label":"Quota","checkedAt":"","accounts":[],"quotaAccounts":[]},{"id":"3","kind":"http","label":"Down","checkedAt":"","accounts":[],"error":"No answer."}]}"""
        val one = LimitSource("mac", "Mac", ServerConfig.of(WireJson.parseToJsonElement(config).obj()!!).limits)
        val expected = listOf(
            "Locked NeedsAccess null", "Told Said Pays by use.", "Broken Unread null", "Silent NoLimits null", "Hub Skipped qwen, kimi", "Quota NoAccounts null", "Down Said No answer.",
        )
        assertEquals(expected, limitNotices(listOf(one)).map { "${it.subject} ${it.reason} ${it.detail}" })
        assertEquals("Mac · Down", limitNotices(listOf(one, source("vps"))).last().subject)
    }
}

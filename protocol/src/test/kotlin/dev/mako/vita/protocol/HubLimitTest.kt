package dev.mako.vita.protocol

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is left for an agent that a hub sends through several accounts, as T3's thread card shows it. */
class HubLimitTest {
    private val now = Instant.parse("2026-12-22T16:00:00Z").toEpochMilli()

    private fun window(id: String, used: Int, resets: String = "2026-12-27T00:00:00.000Z") = """{"id":"$id","kind":"weekly","label":"$id","usedPercent":$used,"resetsAt":"$resets","windowDurationMins":10080}"""
    private fun account(id: String, windows: String, more: String = "") = """{"id":"$id","driver":"claudeAgent","email":"$id@example.com"$more,"usageLimits":{"checkedAt":"2026-12-22T15:59:00.000Z","windows":[$windows]}}"""
    private val refused = """{"id":"c","driver":"claudeAgent","email":"c@example.com","usageLimits":{"checkedAt":"2026-12-22T15:59:00.000Z","windows":[],"unavailable":{"reason":"probeFailed","message":"HTTP 403"}}}"""

    private fun left(model: String, accounts: String, at: Long = now, own: String = """{"checkedAt":"2026-12-22T15:59:00.000Z","windows":[],"unavailable":{"reason":"unsupported"}}""", origin: String = "http://127.0.0.1:8317"): Int? {
        val config = WireJson.parseToJsonElement(
            """{"providers":[{"instanceId":"claudeAgent","driver":"claudeAgent","auth":{"status":"authenticated","endpoint":"http://127.0.0.1:8317"},"models":[{"slug":"$model","name":"$model"}],"usageLimits":$own}],
            "usageLimitSources":[{"id":"hub","kind":"cliproxy","label":"Hub","origin":"$origin","checkedAt":"2026-12-22T15:59:00.000Z","accounts":[$accounts]}]}""",
        ).obj()!!
        return ModelCatalog.of(ServerConfig.of(config), null, null).provider("claudeAgent")!!.left(model, at)?.let { Math.round(it.left * 100) }
    }

    private val two = account("a", window("seven_day", 67) + "," + window("seven_day_fable", 80)) + "," + account("b", window("seven_day", 11) + "," + window("seven_day_fable", 60)) + "," + refused

    @Test
    fun `it is what its accounts have left together, without those that cannot be read`() = assertEquals(61, left("claude-opus-5-6", two))

    @Test
    fun `an allowance for one model counts for that model alone`() = assertEquals(30, left("claude-fable-5-2", two))

    @Test
    fun `a hub counts only the accounts it sends this model to`() =
        assertEquals(89, left("claude-opus-5-6", account("a", window("seven_day", 67), ""","models":["other"]""") + "," + account("b", window("seven_day", 11), ""","models":["claude-opus-5-6"]""")))

    @Test
    fun `what was given back since the hub was read is not spent any more`() {
        val session = """{"id":"five_hour","kind":"session","label":"Session","usedPercent":30,"resetsAt":"2026-12-28T02:00:00.000Z","windowDurationMins":300}"""
        val monthly = """{"id":"monthly_spend","kind":"spend","label":"Extra","usedPercent":100}"""
        val later = Instant.parse("2026-12-27T01:00:00Z").toEpochMilli()
        assertEquals(0, left("claude-opus-5-6", account("a", window("seven_day", 100) + "," + session)))
        assertEquals("nor does the week block the session", 70, left("claude-opus-5-6", account("a", window("seven_day", 100) + "," + session), at = later))
        val other = account("b", window("seven_day", 100, resets = "2026-12-29T00:00:00.000Z"))
        assertEquals("one of two is whole again", 50, left("claude-opus-5-6", account("a", window("seven_day", 100)) + "," + other, at = later))
        assertNull("nobody knows", left("claude-opus-5-6", account("a", window("seven_day", 100) + "," + monthly), at = later))
    }

    @Test
    fun `limits of its own come first, and a hub it does not use says nothing`() {
        assertEquals(40, left("claude-opus-5-6", two, own = """{"checkedAt":"2026-12-22T15:59:00.000Z","windows":[${window("seven_day", 60)}]}"""))
        assertNull(left("claude-opus-5-6", two, origin = "http://127.0.0.1:9999"))
    }
}

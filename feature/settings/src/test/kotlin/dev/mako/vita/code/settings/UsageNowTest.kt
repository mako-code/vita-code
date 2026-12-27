package dev.mako.vita.code.settings

import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageNowTest {
    private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()

    private fun computer(vararg logins: String) = LimitSource("mac", "Mac", ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${logins.joinToString(",")}]}""").obj()!!).limits)
    private fun login(id: String, driver: String, vararg used: Int) = """{"instanceId":"$id","driver":"$driver","auth":{"status":"authenticated","email":"$id@x.dev"},
        "usageLimits":{"checkedAt":"2026-12-22T11:59:00Z","windows":[${used.withIndex().joinToString(",") { (at, it) -> """{"id":"w$at","kind":"session","label":"Limit $at","usedPercent":$it}""" }}]}}"""

    @Test
    fun `the limit that ends first is told, of any agent`() = assertEquals(39, leastLeft(listOf(computer(login("claude", "claudeAgent", 12, 40), login("codex", "codex", 61))), now))

    @Test
    fun `without limits there is nothing to tell`() {
        assertNull(leastLeft(emptyList(), now))
        assertNull(leastLeft(listOf(LimitSource("mac", "Mac", null)), now))
        assertNull(leastLeft(listOf(computer()), now))
    }
}

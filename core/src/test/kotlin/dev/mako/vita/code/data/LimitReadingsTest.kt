package dev.mako.vita.code.data

import dev.mako.vita.protocol.LimitAccount
import dev.mako.vita.protocol.LimitMember
import dev.mako.vita.protocol.LimitReport
import dev.mako.vita.protocol.LimitWindow
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LimitReadingsTest {
    private val hour = 3_600_000L
    private val start = Instant.parse("2026-12-20T08:00:00Z").toEpochMilli()

    private fun account(used: Double, at: Long, resets: Long, email: String = "sam@example.com") = LimitAccount(
        "mac:codex", "codex", null, email, null, null, emptyList(), null, null,
        LimitReport(Instant.ofEpochMilli(at).toString(), listOf(LimitWindow("weekly", "weekly", "Weekly", used, Instant.ofEpochMilli(resets).toString(), 10_080))),
    )
    private fun LimitReadings.of(account: LimitAccount) = of(LimitMember(account, account.limits.windows.single(), 0.0))

    @Test
    fun `it keeps what changed, for as long as the window lasts`() {
        val readings = LimitReadings(File.createTempFile("limits", ".json"))
        val resets = start + 48 * hour
        fun see(used: Double, at: Long, until: Long = resets) = readings.note(listOf(account(used, at, until)), at)
        see(10.0, start)
        see(10.0, start + 60_000)
        see(12.0, start + 120_000)
        see(12.0, start + 120_000)
        assertEquals("the same again is left out", listOf(10.0, 12.0), readings.of(account(0.0, start, resets)).map { it.usedPercent })
        see(12.0, start + hour)
        assertEquals("after a while it tells that nothing was used", 3, readings.of(account(0.0, start, resets)).size)
        assertTrue("another account has its own", readings.of(account(0.0, start, resets, "kim@example.com")).isEmpty())
        see(1.0, resets + hour, resets + 100 * hour)
        assertEquals("a new window begins anew", listOf(1.0), readings.of(account(0.0, start, resets)).map { it.usedPercent })
    }

    @Test
    fun `what is saved is read again and names nobody`() {
        val file = File.createTempFile("limits", ".json")
        val account = account(10.0, start, start + 48 * hour)
        val first = LimitReadings(file).apply { note(listOf(account), start); save(all.value) }
        assertFalse("sam" in file.readText() || "codex" in file.readText())
        assertEquals(first.of(account), LimitReadings(file).apply { load() }.of(account))
    }
}

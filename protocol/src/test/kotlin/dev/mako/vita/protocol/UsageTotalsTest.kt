package dev.mako.vita.protocol

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageTotalsTest {
    private fun scan(host: String, path: String = "/home/.codex", status: String = "ok", sessions: Long = 2, physical: String? = null) =
        UsageScan(UsageFingerprint(host, "codex", path, "1:2", physical), status, distinctSessions = sessions)

    private fun bucket(day: String, cost: Double, path: String? = "/home/.codex", provider: String = "codex") =
        UsageBucket(day, provider = provider, model = "m", sourcePath = path, totals = TokenCounts(outputTokens = 100), costUsd = cost, records = 1)

    private fun report(id: String, readAt: String, scans: List<UsageScan>, buckets: List<UsageBucket>, version: Int = 6) =
        UsageReport(id, id, UsageSummary(version, readAt, buckets, scans))

    @Test
    fun `a folder two computers can read counts once`() {
        val one = report("a", "2026-12-22T10:00:00Z", listOf(scan("host")), listOf(bucket("2026-12-22", 1.0)))
        val two = report("b", "2026-12-22T11:00:00Z", listOf(scan("host")), listOf(bucket("2026-12-22", 1.5)))
        val total = addUsage(listOf(one, two))
        assertEquals(1.5, total.spent.cost, 1e-9)
        assertEquals(2, total.sessions)
        assertEquals(listOf("a: /home/.codex"), total.sharedFolders)
        assertEquals("nor when both say word for word the same", 1.0, addUsage(listOf(one, one.copy(environmentId = "c"))).spent.cost, 1e-9)
    }

    @Test
    fun `one physical folder seen under two paths counts once`() {
        val native = report("a", "2026-12-22T11:00:00Z", listOf(scan("win", "C:\\x", physical = "p")), listOf(bucket("2026-12-22", 1.0, "C:\\x")))
        val mounted = report("b", "2026-12-22T10:00:00Z", listOf(scan("wsl", "/mnt/c/x", physical = "p")), listOf(bucket("2026-12-22", 1.0, "/mnt/c/x")))
        assertEquals(1.0, addUsage(listOf(native, mounted)).spent.cost, 1e-9)
    }

    @Test
    fun `a newer partial reading only adds days the complete one lacks`() {
        val whole = report("a", "2026-12-21T10:00:00Z", listOf(scan("host")), listOf(bucket("2026-12-21", 1.0)))
        val part = report("b", "2026-12-22T10:00:00Z", listOf(scan("host", status = "partial", sessions = 3)), listOf(bucket("2026-12-21", 9.0), bucket("2026-12-22", 2.0)))
        val total = addUsage(listOf(whole, part))
        assertEquals(3.0, total.spent.cost, 1e-9)
        assertEquals(3, total.sessions)
    }

    @Test
    fun `hidden agents and unknown versions are left out`() {
        val old = report("old", "2026-12-22T10:00:00Z", listOf(scan("h1")), listOf(bucket("2026-12-22", 5.0)), version = 3)
        val now = report("now", "2026-12-22T10:00:00Z", listOf(scan("h2")), listOf(bucket("2026-12-22", 1.0)))
        assertEquals(listOf("old" to true), addUsage(listOf(old, now)).mismatched)
        assertEquals(1.0, addUsage(listOf(old, now)).spent.cost, 1e-9)
        assertEquals(0.0, addUsage(listOf(now), setOf(UsageAgent.Codex)).spent.cost, 1e-9)
    }

    @Test
    fun `windows cover whole days and the last 24 hours`() {
        val now = Instant.parse("2026-12-22T10:30:20Z")
        val month = UsageWindow.last(30, now, ZoneId.of("Europe/Istanbul"))
        assertEquals(30, month.slots.size)
        assertEquals("2026-12-22", month.slots.last())
        val day = UsageWindow.last(1, now, ZoneId.of("UTC"))
        assertEquals("2026-12-21T10:30:00.000Z", day.input(null)["sinceTime"].str())
        assertEquals(24, day.slots.size)
        assertTrue("an empty filter is left out", "modelFilter" !in day.input(kotlinx.serialization.json.JsonNull))
        assertTrue(day.slots.contains("2026-12-22T09:30:00Z"))
    }

    @Test
    fun `an unchanged answer keeps the buckets already here`() {
        val base = UsageSummary(6, buckets = listOf(bucket("2026-12-22", 1.0)), revision = "r")
        assertEquals(1, UsageSummary(6, revision = "r", notModified = true).over(base).buckets.size)
        assertEquals(0, UsageSummary(6, revision = "s", notModified = true).over(base).buckets.size)
    }
}

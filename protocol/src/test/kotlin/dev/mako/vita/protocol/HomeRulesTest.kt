package dev.mako.vita.protocol

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Now = 1_800_000_000_000L
private const val Minute = 60_000L

internal fun shell(id: String, title: String = id, created: Long = Now - 60 * Minute, edit: ThreadShell.() -> ThreadShell = { this }) =
    ThreadShell(id = id, projectId = "p", title = title, modelSelection = ModelSelection("codex", "m"), createdAt = created).edit()

internal fun row(id: String, created: Long = Now - 60 * Minute, environment: String = "a", edit: ThreadShell.() -> ThreadShell = { this }) =
    HomeThread(environment, shell(id, created = created, edit = edit))

class HomeRulesTest {
    private fun ThreadShell.now(connected: Boolean = true) = status(connected, connecting = false)
    private fun ran(state: String, completed: Long? = null) = shell("t") { copy(status = state, latestRunId = "r", latestRunCompletedAt = completed) }

    @Test
    fun `only threads at work show that their machine is gone`() {
        assertEquals(ThreadStatus.Offline, ran("running").now(connected = false))
        assertEquals(ThreadStatus.Ready, ran("completed", Now).now(connected = false))
        assertEquals(ThreadStatus.Ready, shell("t").now(connected = false))
    }

    @Test
    fun `failures and results go quiet once seen`() {
        assertEquals(ThreadStatus.Failed, ran("failed", Now).now())
        assertEquals(ThreadStatus.Ready, ran("failed", Now).copy(lastVisitedAt = Now + 1).now())
        assertEquals(ThreadStatus.Limited, ran("failed", Now).copy(lastVisitedAt = Now + 1, lastErrorClass = "usage_limit").now())
        assertEquals(ThreadStatus.Ready, ran("completed", Now).now())
        assertEquals(ThreadStatus.Done, ran("completed", Now).copy(lastVisitedAt = Now - 1).now())
        assertEquals(ThreadStatus.Ready, ran("interrupted", Now).copy(lastVisitedAt = Now - 1).now())
        assertEquals(ThreadStatus.Ready, ran("completed", Now).copy(lastVisitedAt = Now - 1, latestRunQuiet = true).now())
    }

    @Test
    fun `background work parks a finished run, a dev server does not`() {
        val done = ran("completed", Now)
        assertEquals(ThreadStatus.Waiting, done.copy(pendingBackgroundTasks = listOf(BackgroundTask("1", "subagent"))).now())
        assertEquals(ThreadStatus.Ready, done.copy(pendingBackgroundTasks = listOf(BackgroundTask("1", "command"))).now())
        assertEquals(ThreadStatus.Action, done.copy(pendingBackgroundTasks = listOf(BackgroundTask("1", "command", needsUserAction = true))).now())
    }

    @Test
    fun `a sign-in renewal is no approval`() {
        assertEquals(ThreadStatus.Working, ran("running").copy(pendingRuntimeRequest = PendingRequest("q", "auth_refresh", Now)).now())
        assertEquals(ThreadStatus.Approval, ran("running").copy(pendingRuntimeRequest = PendingRequest("q", "command", Now)).now())
    }

    @Test
    fun `only a request or a fresh failure ends a snooze`() {
        val asleep = ran("completed", Now).copy(snoozedAt = Now - 10, snoozedUntil = Now + 10)
        assertTrue(asleep.isSnoozed(Now))
        assertFalse(asleep.isSnoozed(Now + 10))
        assertTrue(asleep.copy(pendingRuntimeRequest = PendingRequest("q", "user_input", Now - 20)).isSnoozed(Now))
        val asked = asleep.copy(pendingRuntimeRequest = PendingRequest("q", "user_input", Now - 5))
        assertFalse(asked.isSnoozed(Now))
        assertEquals(Now - 5, asked.wokeAt(Now))
        assertFalse(asleep.isSnoozed(Now, ChildRequest.Input))
        assertFalse(asleep.copy(status = "failed").isSnoozed(Now))
        assertTrue(asleep.copy(status = "failed", latestRunCompletedAt = Now - 30).isSnoozed(Now))
    }

    @Test
    fun `woke shows until the thread is opened`() {
        val awake = shell("t") { copy(snoozedAt = Now - 20, snoozedUntil = Now - 10) }
        assertTrue(awake.showsWoke(Now))
        assertFalse(awake.copy(lastVisitedAt = Now - 5).showsWoke(Now))
        assertFalse(awake.copy(settledOverride = "settled").showsWoke(Now))
    }

    @Test
    fun `an idle parent shows its subagent's question, a running one answers it`() {
        val child = shell("c") {
            copy(lineage = Lineage("p", "subagent"), status = "waiting", pendingRuntimeRequest = PendingRequest("q", "user_input", Now))
        }
        fun parent(state: String) = shell("p") { copy(status = state, latestRunRequestedAt = Now + 1) }
        assertEquals(mapOf("p" to ChildRequest.Input), childRequests(mapOf("c" to child, "p" to parent("completed"))))
        assertEquals(emptyMap<String, ChildRequest>(), childRequests(mapOf("c" to child, "p" to parent("running"))))
        val approval = child.copy(pendingRuntimeRequest = PendingRequest("q", "command", Now))
        assertEquals(ChildRequest.Approval, childRequests(mapOf("c" to approval, "p" to parent("running")))["p"])
    }

    @Test
    fun `lists leave out children, hidden tags and moved copies`() {
        val moved = shell("old") { copy(handoff = ThreadHandoff("departed", environmentId = "b", threadId = "new")) }
        val task = shell("task") { copy(delegatedFrom = ThreadRef("a", "main")) }
        val rows = homeThreads(
            listOf(
                HomeMachine(
                    "a",
                    listOf(shell("main"), shell("sub") { copy(lineage = Lineage("main", "subagent")) }, shell("secret") { copy(tags = listOf("private")) }, moved).associateBy { it.id },
                    hiddenTags = setOf("private"),
                ),
                HomeMachine("b", listOf(shell("new"), task).associateBy { it.id }),
            ),
        )
        assertEquals(listOf("a:main", "a:old", "b:new"), rows.map { it.key }.sorted())
        assertEquals(listOf("a:main", "b:new"), withoutMovedCopies(rows).map { it.key }.sorted())
        assertEquals(listOf("a:old"), withoutMovedCopies(rows.filter { it.key == "a:old" }).map { it.key })
    }

    @Test
    fun `undoing a settle restores place, pin and snooze in the server's order`() {
        val before = shell("t") {
            copy(unsettledAt = 5, activeOrderKey = "m", pinnedAt = 6, pinOrderKey = "c", snoozedAt = Now - 1, snoozedUntil = Now + 9 * Minute)
        }
        val plan = undoPlan(Undoable.Settle, before, Now)
        assertEquals(
            listOf(ThreadChange.Unsettle(ThreadChange.Unsettle.Restore(5)), ThreadChange.ReorderActive("m"), ThreadChange.Pin("c"), ThreadChange.Snooze(Now + 9 * Minute)),
            plan,
        )
        val settled = ThreadChange.Settle.apply(before, Now)
        val restored = plan.fold(settled) { row, change -> change.apply(row, Now) }
        assertEquals(listOf(before.unsettledAt, "m", "c", before.snoozedUntil), listOf(restored.unsettledAt, restored.activeOrderKey, restored.pinOrderKey, restored.snoozedUntil))
        assertEquals(listOf(ThreadChange.Snooze(before.snoozedUntil!!)), undoPlan(Undoable.Snooze, before, Now))
        assertEquals(listOf(ThreadChange.Unsnooze), undoPlan(Undoable.Snooze, shell("t"), Now))
    }

    @Test
    fun `a settle waits for the server while the thread is at work`() {
        val busy = ran("running")
        assertEquals(busy, ThreadChange.Settle.apply(busy, Now))
        assertEquals("settled", ThreadChange.Settle.apply(busy, Now, accepted = true).settledOverride)
    }

    @Test
    fun `a change made offline is dropped once the thread has moved on`() {
        val seen = shell("t")
        val payload = buildJsonObject { put("type", "thread.settle") }
        assertTrue(stillApplies(payload, seen.seenState(), seen.copy(title = "renamed", lastVisitedAt = 3), Now))
        assertFalse(stillApplies(payload, seen.seenState(), seen.copy(itemCount = 4), Now))
        assertFalse(stillApplies(payload, seen.seenState(), null, Now))
    }

    @Test
    fun `changes keep an explicit null on the wire`() {
        val fields = ThreadChange.Unsettle(ThreadChange.Unsettle.Restore(null)).fields
        assertEquals(JsonNull, fields["restoreUnsettledAt"])
        assertEquals(JsonNull, ThreadChange.SetGroup(null, null).fields["expectedGroup"])
        assertEquals(JsonPrimitive("9999-12-31T23:59:59.000Z"), ThreadChange.Snooze(IndefiniteSnooze).fields["snoozedUntil"])
    }

    @Test
    fun `presets are soonest first and leave out what has passed`() {
        val zone = ZoneId.of("Europe/Berlin")
        fun labels(at: ZonedDateTime) = snoozeChoices(SnoozeSetting.Default, at, { it.toString() }, Locale.ENGLISH).map { "${it.label} ${it.detail}".trim() }
        // A Tuesday.
        assertEquals(
            listOf("In 1 hour 17:30", "This evening 18:00", "In 3 hours 19:30", "Tomorrow 09:00", "Next week Mon 09:00", "Until you wake it"),
            labels(ZonedDateTime.of(2026, 12, 22, 16, 30, 0, 0, zone)),
        )
        // On a Sunday evening Monday is tomorrow, and both rows name the same minute.
        assertEquals(
            listOf("In 1 hour 20:00", "In 3 hours 22:00", "Tomorrow 09:00", "Until you wake it"),
            labels(ZonedDateTime.of(2026, 12, 20, 19, 0, 0, 0, zone)),
        )
    }

    @Test
    fun `wake labels round up`() {
        assertEquals("1m", wakeLabel(Now + 5_000, Now))
        assertEquals("2h", wakeLabel(Now + 61 * Minute, Now))
        assertEquals("2d", wakeLabel(Now + 25 * 60 * Minute, Now))
        assertEquals("∞", wakeLabel(IndefiniteSnooze, Now))
    }

    @Test
    fun `a pressure warning stays hidden for one episode`() {
        fun pressure(since: Long) = HostPressure.of(buildJsonObject {
            put("memory", "severe")
            putJsonObject("severeSince") { put("memory", since) }
        })!!
        val hidden = hidePressure(emptyList(), listOf(Triple("a", pressure(1), listOf(PressureKind.Memory))), HidePressure.UntilClear, Now)
        assertEquals(emptyList<PressureKind>(), shownPressure(hidden, "a", pressure(1), Now))
        assertEquals(listOf(PressureKind.Memory), shownPressure(hidden, "a", pressure(2), Now))
        assertEquals(listOf(PressureKind.Memory), shownPressure(hidden, "b", pressure(1), Now))
        val calmMac = HostPressure.of(buildJsonObject { put("memory", "severe"); put("macOSMemory", JsonNull) })!!
        assertEquals(emptyList<PressureKind>(), calmMac.warnings)
    }

    @Test
    fun `several open pull requests of one stack show as a stack`() {
        fun link(number: Int, state: String = "open") = PullRequestLink(
            repository = "o/r", number = number, url = "u$number", host = "github.com", linkedAt = number.toLong(),
            snapshot = PullRequestSnapshot(state, "t"), stack = PullRequestStack("s", 1, layers = listOf(PullRequestStack.Layer(1), PullRequestStack.Layer(2))),
        )
        val badge = shell("t") { copy(pullRequests = listOf(link(1), link(2))) }.pullBadge()!!
        assertTrue(badge.stack)
        assertEquals(2, badge.link.number)
        assertEquals("merged", shell("t") { copy(pullRequests = listOf(link(1, "merged").copy(stack = null))) }.pullBadge()!!.state)
        assertNull(shell("t") { copy(pullRequests = listOf(link(1).copy(source = "stack-dismissed"))) }.pullBadge())
    }

    @Test
    fun `rows hold still until every machine is back, or time runs out`() {
        val steady = SteadyRows()
        fun shells(live: Boolean, vararg ids: String) = Shell(1, threads = ids.associateWith { shell(it) }, live = live)
        fun step(a: Shell, b: Shell, at: Long) = steady.step(mapOf("a" to SteadyRows.Machine(a, true), "b" to SteadyRows.Machine(b, true)), at)
        val a0 = shells(false, "1")
        val b0 = shells(false, "2")
        step(a0, b0, 0)
        val a1 = shells(true, "1", "3")
        val b1 = shells(false, "2", "4")
        assertEquals(setOf("1"), step(a1, b1, 100).shells.getValue("a").threads.keys)
        val released = step(a1, b1, 3_200)
        assertEquals(setOf("1", "3"), released.shells.getValue("a").threads.keys)
        assertEquals(setOf("2"), released.shells.getValue("b").threads.keys)
        assertEquals(setOf("2", "4"), step(a1, shells(true, "2", "4"), 3_300).shells.getValue("b").threads.keys)
    }
}

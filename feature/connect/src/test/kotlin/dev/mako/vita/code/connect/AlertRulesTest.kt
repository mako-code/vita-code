package dev.mako.vita.code.connect

import dev.mako.vita.code.data.AlertChoice
import dev.mako.vita.code.data.ThreadAlerts
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.protocol.BackgroundTask
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlertRulesTest {
    private val text get() = RuntimeEnvironment.getApplication().resources
    private val now = 100_000_000L
    private fun thread(id: String, status: String, doneAt: Long? = null, request: PendingRequest? = null, lineage: Lineage = Lineage()) = ThreadShell(
        id = id, projectId = "p", title = "Thread $id", modelSelection = ModelSelection("i", "m"), status = status,
        latestRunCompletedAt = doneAt, pendingRuntimeRequest = request, createdAt = 0, lineage = lineage,
    )
    private fun shell(vararg threads: ThreadShell, live: Boolean = true) = Shell(1, emptyMap(), threads.associateBy { it.id }, live)
    private fun ask(id: String, kind: String = "command") = PendingRequest(id, kind, now)
    private fun List<AlertChange>.posts() = filterIsInstance<AlertChange.Post>().map { it.alert }

    @Test
    fun `a chat goes by its own choice, then by that of its project`() {
        fun alert(thread: String, phase: Phase, project: String? = "p") = Alert("1", "e", thread, phase, "T", "P", now, projectId = project)
        val choice = AlertChoice(
            threads = mapOf(threadKey("e", "loud") to ThreadAlerts.All),
            projects = mapOf(threadKey("e", "p") to ThreadAlerts.None, threadKey("other", "q") to ThreadAlerts.None),
        )
        assertFalse("the project is quiet", alert("a", Phase.Approval).allowed(choice))
        assertTrue("this chat is not", alert("loud", Phase.Completed).allowed(choice))
        assertTrue("the same id on another computer is another project", alert("a", Phase.Completed, "q").allowed(choice))
        assertTrue("a server that names no project changes nothing", alert("a", Phase.Completed, null).allowed(choice))
        assertTrue(alert("a", Phase.Completed).allowed(AlertChoice()))
    }

    @Test
    fun `finished work has a sound of its own, and what failed or waits has the other`() {
        fun channel(phase: Phase) = Alert("1", "e", "a", phase, "T", "P", now).channel
        assertEquals(FinishedChannel, channel(Phase.Completed))
        assertEquals(setOf(AlertChannel), listOf(Phase.Failed, Phase.Approval, Phase.Input).map(::channel).toSet())
    }

    @Test
    fun `what was already so is not news`() {
        val rules = AlertRules()
        assertTrue(rules.update("e", shell(thread("a", "running", request = ask("r1"))), now, false).isEmpty())
        assertTrue(rules.update("e", shell(thread("a", "running", request = ask("r1"))), now, false).isEmpty())
        assertEquals("r2", rules.update("e", shell(thread("a", "running", request = ask("r2"))), now, false).posts().single().requestId)
    }

    @Test
    fun `a finished turn is told once, unless only needed or long ago`() {
        fun finish(onlyNeeded: Boolean, doneAt: Long): List<Alert> {
            val rules = AlertRules()
            rules.update("e", shell(thread("a", "running")), now, onlyNeeded)
            return rules.update("e", shell(thread("a", "completed", doneAt)), now, onlyNeeded).posts() +
                rules.update("e", shell(thread("a", "completed", doneAt)), now, onlyNeeded).posts()
        }
        assertEquals(Phase.Completed, finish(false, now - 1_000).single().phase)
        assertTrue(finish(true, now - 1_000).isEmpty())
        assertTrue(finish(false, now - 13 * 3_600_000L).isEmpty())
    }

    @Test
    fun `what ended while the phone was away is told once it is back, unless it was read meanwhile`() {
        fun back(readAt: Long?) = AlertRules().run {
            update("e", shell(thread("a", "running")), now - 4 * 3_600_000L, false)
            update("e", shell(thread("a", "completed", now - 3 * 3_600_000L).copy(lastVisitedAt = readAt)), now, false).posts()
        }
        assertEquals(now - 3 * 3_600_000L, back(readAt = null).single().at)
        assertEquals(1, back(readAt = now - 5 * 3_600_000L).size)
        assertTrue(back(readAt = now - 3_600_000L).isEmpty())
    }

    @Test
    fun `the main session is done while its subagents still run, for whoever asked for that`() {
        val helper = BackgroundTask(taskId = "t", kind = "subagent")
        fun main(status: String, doneAt: Long? = null, vararg tasks: BackgroundTask) = shell(thread("a", status, doneAt).copy(pendingBackgroundTasks = tasks.toList()))
        fun told(mainSession: Boolean) = AlertRules().run {
            fun hears(now: Shell, at: Long) = update("e", now, at, onlyWhenNeeded = false, mainSession = mainSession).posts().map { it.phase to it.at }
            hears(main("running"), now)
            listOf(
                hears(main("completed", now + 1, helper), now + 1),
                // They end later, and nothing more is said about the same turn.
                hears(main("completed", now + 1), now + 60_000),
                // What they brought starts a turn of its own.
                hears(main("running", now + 1), now + 61_000) + hears(main("completed", now + 90_000), now + 90_000),
            )
        }
        val first = Phase.Completed to now + 1; val second = Phase.Completed to now + 90_000
        assertEquals(listOf(listOf(first), emptyList(), listOf(second)), told(mainSession = true))
        assertEquals(listOf(emptyList(), listOf(first), listOf(second)), told(mainSession = false))
    }

    @Test
    fun `a restart does not repeat an alert and a stale list says nothing`() {
        val first = AlertRules()
        first.update("e", shell(thread("a", "running")), now, false)
        first.update("e", shell(thread("a", "running", request = ask("r1"))), now, false)
        val second = AlertRules(first.shown)
        second.update("e", shell(thread("a", "running")), now, false)
        assertTrue(second.update("e", shell(thread("a", "running", request = ask("r1")), live = false), now, false).isEmpty())
        assertTrue(second.update("e", shell(thread("a", "running", request = ask("r1"))), now, false).posts().isEmpty())
    }

    @Test
    fun `somebody who only wants to hear of what is done hears no question`() {
        val rules = AlertRules()
        rules.update("e", shell(thread("a", "running")), now, onlyWhenNeeded = false, whenNeeded = false)
        assertTrue(rules.update("e", shell(thread("a", "running", request = ask("r1"))), now, onlyWhenNeeded = false, whenNeeded = false).posts().isEmpty())
        assertEquals(Phase.Completed, rules.update("e", shell(thread("a", "completed", now)), now, onlyWhenNeeded = false, whenNeeded = false).posts().single().phase)
    }

    @Test
    fun `answering elsewhere takes the alert away`() {
        val rules = AlertRules()
        rules.update("e", shell(thread("a", "running", request = ask("r1"))), now, false)
        assertEquals(listOf(AlertChange.Clear("e", "a")), rules.update("e", shell(thread("a", "running")), now, false))
    }

    @Test
    fun `a started agent's question belongs to the thread that started it`() {
        val child = thread("c", "running", request = ask("r9", "user_input"), lineage = Lineage(parentThreadId = "a", relationshipToParent = "subagent", rootThreadId = "a"))
        val rules = AlertRules()
        rules.update("e", shell(thread("a", "completed", now)), now, false)
        val alert = rules.update("e", shell(thread("a", "completed", now), child), now, false).posts().single()
        assertEquals(listOf("a", "c", "r9"), listOf(alert.threadId, alert.requestThreadId, alert.requestId))
        assertEquals(Phase.Input, alert.phase)
    }

    @Test
    fun `the card leads with who needs the user and goes when all is done`() {
        val card = activityCard(mapOf("e" to shell(thread("a", "running"), thread("b", "running", request = ask("r")), thread("c", "failed", now))), now)!!
        assertEquals(listOf("b", "a", "c"), card.rows.map { it.threadId })
        assertEquals("1 needs you", card.summary(text))
        assertEquals("Approve", card.chip(text))
        assertEquals("2 live", activityCard(mapOf("e" to shell(thread("a", "running"), thread("b", "running"))), now)!!.chip(text))
        assertNull(activityCard(mapOf("e" to shell(thread("a", "completed", now))), now))
    }

    @Test
    fun `woken by a push, the first list is read for what is new since then`() {
        fun first(newsSince: Long?, vararg threads: ThreadShell, shown: List<String> = emptyList()) =
            AlertRules(shown).run { update("e", shell(*threads), now, false, newsSince = newsSince).posts() to this.shown }
        val done = thread("a", "completed", now - 1_000)
        val asks = thread("b", "running", request = ask("r1"))
        val old = thread("c", "completed", now - 300_000)
        assertEquals("without a push it is history", emptyList<Alert>(), first(null, done, asks).first)
        val (told, shown) = first(now - 60_000, done, asks, old, thread("d", "running"))
        assertEquals(listOf("a" to Phase.Completed, "b" to Phase.Approval), told.map { it.threadId to it.phase })
        assertEquals("told before", emptyList<Alert>(), first(now - 60_000, done, asks, shown = shown).first)
        assertEquals("read on another device", emptyList<Alert>(), first(now - 60_000, done.copy(lastVisitedAt = now - 500)).first)
    }

    @Test
    fun `what a push has announced is told however late the computer is reached`() {
        val ended = now - 13 * 3_600_000L
        val done = thread("a", "completed", ended)
        val pushed = ended - 1_000
        fun told(before: ThreadShell?, after: ThreadShell, newsSince: Long?) = AlertRules().run {
            if (before != null) update("e", shell(before), now, false)
            update("e", shell(after), now, false, newsSince = newsSince).posts().map { it.phase }
        }
        assertEquals("after a start", listOf(Phase.Completed), told(null, done, pushed))
        assertEquals("on a list that goes on", listOf(Phase.Failed), told(thread("a", "running"), thread("a", "failed", ended), pushed))
        assertEquals("nobody announced it", emptyList<Phase>(), told(thread("a", "running"), done, null))
        assertEquals("the push was about something later", emptyList<Phase>(), told(thread("a", "running"), done, ended + 1_000))
        assertEquals("read at the computer", emptyList<Phase>(), told(thread("a", "running"), done.copy(lastVisitedAt = ended + 1_000), pushed))
    }

    @Test
    fun `after a start, an alert from before gives way to what its agent asks or did since`() {
        val asked = StandingAlert("a", Phase.Approval, "r1", now - 60_000)
        fun first(thread: ThreadShell, standing: StandingAlert = asked, newsSince: Long? = null) =
            AlertRules(listOf("e/a/Approval/r1")).update("e", shell(thread), now, false, newsSince = newsSince) { listOf(standing) }.map { if (it is AlertChange.Post) it.alert.requestId ?: it.alert.phase else "clear" }
        assertEquals("it still asks", emptyList<Any>(), first(thread("a", "running", request = ask("r1"))))
        assertEquals("answered", listOf("clear"), first(thread("a", "running")))
        assertEquals("answered, and it asks something else", listOf("clear", "r2"), first(thread("a", "running", request = ask("r2"))))
        assertEquals("also when the push was about something later", listOf("clear", "r2"), first(thread("a", "running", request = ask("r2")), newsSince = now + 60_000))
        assertEquals("answered, and finished since", listOf("clear", Phase.Completed), first(thread("a", "completed", now - 1_000)))
        assertEquals("which was read", listOf("clear"), first(thread("a", "completed", now - 1_000).copy(lastVisitedAt = now)))
        assertEquals("the turn it told of", emptyList<Any>(), first(thread("a", "completed", now - 60_000), StandingAlert("a", Phase.Completed, null, now - 60_000)))
        assertEquals("and one that never said when it ended", emptyList<Any>(), first(thread("a", "failed"), StandingAlert("a", Phase.Failed, null, now - 60_000)))
    }

    @Test
    fun `a push changes nothing for lists that go on`() {
        val rules = AlertRules()
        rules.update("e", shell(thread("a", "running"), thread("old", "completed", now - 1_000)), now, false)
        assertEquals(listOf("a"), rules.update("e", shell(thread("a", "completed", now), thread("old", "completed", now - 1_000)), now, false, newsSince = now - 60_000).posts().map { it.threadId })
    }

    @Test
    fun `whether an agent moved is known also where no alert is wanted`() {
        val rules = AlertRules()
        fun hears(vararg threads: ThreadShell, newsSince: Long? = null) = rules.update("e", shell(*threads), now, onlyWhenNeeded = true, newsSince = newsSince).let { it.posts().size to rules.moved("e") }
        assertEquals("the first list", 0 to false, hears(thread("a", "running")))
        assertEquals("the same again", 0 to false, hears(thread("a", "running")))
        assertEquals("finished, which is not told", 0 to true, hears(thread("a", "completed", now)))
        assertEquals("a push about nothing", 0 to false, hears(thread("a", "completed", now), newsSince = now))
        rules.forget("e")
        assertEquals("a new start of the app, for something true", 0 to true, hears(thread("a", "completed", now), newsSince = now - 1_000))
        rules.forget("e")
        assertEquals("and for nothing", 0 to false, hears(thread("a", "completed", now - 60_000), newsSince = now - 1_000))
    }

    @Test
    fun `what a push tells of counts as something that happened wherever it was, and nothing else does`() {
        val rules = AlertRules()
        val side = Lineage(parentThreadId = "a", rootThreadId = "a", sideChat = true)
        val helper = Lineage(parentThreadId = "a", relationshipToParent = "subagent", rootThreadId = "a")
        fun moved(vararg threads: ThreadShell) = rules.update("e", shell(*threads), now, onlyWhenNeeded = false).let { it.posts().size to rules.moved("e") }
        moved(thread("a", "running"), thread("s", "running", lineage = side), thread("h", "running", lineage = helper))
        assertEquals("a side chat is in no list", 0 to true, moved(thread("a", "running"), thread("s", "completed", now, lineage = side), thread("h", "running", lineage = helper)))
        assertEquals("T3 Code sends no push for a helper", 0 to false, moved(thread("a", "running"), thread("s", "completed", now, lineage = side), thread("h", "completed", now, lineage = helper)))
        assertEquals("nor for a thread that was read at the computer", 0 to false, moved(thread("a", "running").copy(lastVisitedAt = now), thread("s", "completed", now, lineage = side), thread("h", "completed", now, lineage = helper)))
        assertEquals("nor for a new thread", 0 to false, moved(thread("a", "running"), thread("b", "starting"), thread("s", "completed", now, lineage = side), thread("h", "completed", now, lineage = helper)))
        assertEquals("an answer given at the computer", 1 to true, moved(thread("a", "running", request = ask("r1")), thread("b", "starting"))).also { assertEquals(0 to true, moved(thread("a", "running"), thread("b", "starting"))) }
        assertEquals("a turn the user stopped", 0 to true, moved(thread("a", "interrupted", now), thread("b", "starting")))
    }

    @Test
    fun `quiet hours may go past midnight`() {
        fun quiet(at: String, from: String, until: String) = listOf(at, from, until).map { java.time.LocalTime.parse(it).let { time -> time.hour * 60 + time.minute } }.let { (now, begins, ends) -> isQuiet(now, begins, ends) }
        assertEquals(listOf(false, true, true, true, false), listOf("21:59", "22:00", "00:00", "06:59", "07:00").map { quiet(it, "22:00", "07:00") })
        assertEquals(listOf(false, true, false), listOf("12:59", "13:00", "14:00").map { quiet(it, "13:00", "14:00") })
        assertEquals("the same time twice is all day", listOf(true, true), listOf("03:00", "12:00").map { quiet(it, "12:00", "12:00") })
    }

    @Test
    fun `an alert that never got into the shade is told after a restart, and only once`() {
        val first = AlertRules()
        first.update("e", shell(thread("a", "running"), thread("b", "running"), thread("c", "running")), now, false)
        val asked = shell(thread("a", "running", request = ask("r1")), thread("b", "completed", now), thread("c", "running", request = ask("r3")))
        val given = first.update("e", asked, now, false).posts()
        assertEquals(given.map { it.id }, first.untold)
        assertTrue("one of them stands there", first.told(given.single { it.threadId == "c" }.id))
        val second = AlertRules(first.shown, first.untold)
        assertEquals("no list that is only kept", emptyList<AlertChange>(), second.update("e", asked.copy(live = false), now, false))
        val again = second.update("e", asked, now + 1_000, false).posts()
        assertEquals(listOf("a", "b"), again.map { it.threadId })
        assertTrue("not with every list", second.update("e", asked, now + 2_000, false).isEmpty())
        again.forEach { second.told(it.id) }
        assertEquals(emptyList<String>(), second.untold)
        assertTrue("nor after the next start", AlertRules(second.shown, second.untold).update("e", asked, now + 3_000, false).isEmpty())
    }

    @Test
    fun `an alert that never got into the shade is let go when it was answered or read meanwhile`() {
        val waiting = listOf("e/a/Approval/r1", "e/b/Completed/$now", "other/a/Approval/r1")
        val rules = AlertRules(waiting, waiting)
        assertTrue(rules.update("e", shell(thread("a", "running"), thread("b", "completed", now).copy(lastVisitedAt = now + 1)), now + 2_000, false).posts().isEmpty())
        assertEquals("another computer was not heard yet", listOf("other/a/Approval/r1"), rules.untold)
    }

    @Test
    fun `after a start the saved list tells what is new, and old turns stay quiet`() {
        fun first(kept: Shell?, vararg threads: ThreadShell) = AlertRules().run {
            if (kept != null) assertTrue(update("e", kept, now, false).isEmpty())
            update("e", shell(*threads), now, false).posts().map { it.threadId to it.phase }
        }
        val worked = shell(thread("a", "running"), thread("old", "completed", now - 60_000), live = false)
        val old = thread("old", "completed", now - 60_000)
        val asks = thread("a", "running", request = ask("r1").copy(createdAt = now - 3 * 3_600_000L))
        assertEquals("asked meanwhile, however long ago", listOf("a" to Phase.Approval), first(worked, asks, old))
        assertEquals("ended a moment ago", listOf("a" to Phase.Completed), first(worked, thread("a", "completed", now - 60_000), old))
        assertTrue("ended long ago", first(worked, thread("a", "completed", now - 3_600_000L), old).isEmpty())
        assertTrue("ended and read", first(worked, thread("a", "completed", now - 60_000).copy(lastVisitedAt = now), old).isEmpty())
        assertTrue("it asked that before", first(shell(asks, live = false), asks).isEmpty())
        assertEquals("another agent began and asks", listOf("a" to Phase.Approval), first(shell(old, live = false), asks, old))
        assertTrue("one that began and ended", first(shell(old, live = false), thread("a", "completed", now), old).isEmpty())
        assertTrue("a computer nobody has heard before", first(null, asks, old).isEmpty())
        assertTrue("nor with an empty list", first(Shell(), asks, old).isEmpty())
    }

    @Test
    fun `a turn that was read while its helpers still ran is told when they are done`() {
        val helper = BackgroundTask(taskId = "t", kind = "subagent")
        val ended = now + 11 * 60_000L
        fun told(readBefore: Long?, readAfter: Long?) = AlertRules().run {
            val done = thread("a", "completed", now)
            update("e", shell(thread("a", "running")), now - 1, false)
            update("e", shell(done.copy(pendingBackgroundTasks = listOf(helper))), now, false)
            update("e", shell(done.copy(pendingBackgroundTasks = listOf(helper), lastVisitedAt = readBefore)), now + 60_000, false)
            update("e", shell(done.copy(lastVisitedAt = readAfter)), ended, false).posts().map { it.phase } to
                update("e", shell(done.copy(lastVisitedAt = readAfter)), ended + 1_000, false).posts().size
        }
        assertEquals("read before they were done", listOf(Phase.Completed) to 0, told(now + 30_000, now + 30_000))
        assertEquals("read again since, perhaps after that", emptyList<Phase>() to 0, told(now + 30_000, ended - 1_000))
    }

    @Test
    fun `nobody waits any more for what a finished subagent asked`() {
        fun child(status: String, kind: String) = thread("c", status, request = ask("r1", kind), lineage = Lineage(parentThreadId = "a", relationshipToParent = "subagent", rootThreadId = "a"))
        fun told(status: String, kind: String) = AlertRules().run { update("e", shell(thread("a", "completed", now)), now, false); update("e", shell(thread("a", "completed", now), child(status, kind)), now, false).posts().map { it.requestId } }
        assertEquals(listOf("r1"), told("running", "user_input")); assertEquals(listOf("r1"), told("running", "command"))
        assertEquals(emptyList<String?>(), told("completed", "user_input"))
    }

    private val asChild = Lineage(parentThreadId = "a", relationshipToParent = "subagent", rootThreadId = "a")
    private fun signIn(id: String, at: Long? = now) = BackgroundTask(taskId = id, needsUserAction = true, needsUserActionAt = at)

    @Test
    fun `a subagent that waits for a sign-in is told on its parent, once, and goes when that is done`() {
        val rules = AlertRules()
        val parent = thread("a", "running")
        val child = thread("c", "running", lineage = asChild)
        val waits = child.copy(pendingBackgroundTasks = listOf(signIn("t")))
        rules.update("e", shell(parent, child), now, false)
        val alert = rules.update("e", shell(parent, waits), now, false).posts().single()
        assertEquals(listOf("a", "c", null, "task/t"), listOf(alert.threadId, alert.requestThreadId, alert.requestId, alert.asks))
        assertEquals(Phase.Input, alert.phase)
        assertTrue(rules.update("e", shell(parent, waits), now + 1, false).isEmpty())
        assertEquals(Phase.Input, activityCard(mapOf("e" to shell(parent, waits)), now)!!.lead.phase)
        assertEquals(listOf(AlertChange.Clear("e", "a")), rules.update("e", shell(parent, child), now + 2, false))
    }

    @Test
    fun `each task that needs the user is told, also one after the other and the same one again`() {
        val rules = AlertRules()
        fun hears(at: Long, vararg tasks: BackgroundTask) = rules.update("e", shell(thread("a", "running").copy(pendingBackgroundTasks = tasks.toList())), at, false).posts().map { it.asks }
        assertEquals(emptyList<String?>(), hears(now))
        assertEquals(listOf("task/one"), hears(now + 1, signIn("one", now + 1)))
        assertEquals("the first still waits", emptyList<String?>(), hears(now + 2, signIn("two", now + 2), signIn("one", now + 1)))
        assertEquals(listOf("task/two"), hears(now + 3, signIn("two", now + 2)))
        assertEquals(emptyList<String?>(), hears(now + 4))
        assertEquals("again, by a computer that names no time", listOf("task/two"), hears(now + 5, signIn("two", null)))
        assertEquals(emptyList<String?>(), hears(now + 6, signIn("two", null)))
    }

    @Test
    fun `after a start, a task that still waits is not told again, also when an earlier version told of it`() {
        val waits = thread("a", "running").copy(pendingBackgroundTasks = listOf(signIn("t")))
        for (asked in listOf("task/t", null)) {
            assertEquals("$asked", emptyList<AlertChange>(), AlertRules().update("e", shell(waits), now, false) { listOf(StandingAlert("a", Phase.Input, asked, now)) })
        }
        assertEquals("another one", 1, AlertRules().update("e", shell(waits), now, false) { listOf(StandingAlert("a", Phase.Input, "task/before", now)) }.posts().size)
    }

    @Test
    fun `a turn that was read a moment ago at the computer is not told when the phone is back`() {
        val rules = AlertRules()
        rules.update("e", shell(thread("a", "running")), now - 5 * 60_000L, false)
        rules.update("e", shell(thread("a", "running"), live = false), now - 4 * 60_000L, false)
        assertTrue(rules.update("e", shell(thread("a", "completed", now - 60_000).copy(lastVisitedAt = now - 30_000)), now, false).posts().isEmpty())
    }

    @Test
    fun `only reading what is over takes its alert away`() {
        val rules = AlertRules()
        val done = thread("a", "completed", now)
        rules.update("e", shell(thread("a", "running")), now - 1, false)
        rules.update("e", shell(done), now, false)
        assertTrue("a visit from before it ended", rules.update("e", shell(done.copy(lastVisitedAt = now - 1)), now + 1, false).isEmpty())
        assertEquals(listOf(AlertChange.Clear("e", "a")), rules.update("e", shell(done.copy(lastVisitedAt = now + 1)), now + 2, false))
    }

    @Test
    fun `a thread that began and ended while the phone was away is told, one that came back from the archive is not`() {
        fun back(thread: ThreadShell, onlyWhenNeeded: Boolean = false) = AlertRules().run {
            update("e", shell(thread("a", "running")), now, onlyWhenNeeded)
            update("e", shell(thread("a", "running"), live = false), now + 1_000, onlyWhenNeeded)
            val told = update("e", shell(thread("a", "running"), thread), now + 60_000, onlyWhenNeeded).posts().map { it.phase }
            told to update("e", shell(thread("a", "running"), thread), now + 61_000, onlyWhenNeeded).posts().size
        }
        val none = emptyList<Phase>() to 0
        assertEquals(listOf(Phase.Completed) to 0, back(thread("b", "completed", now + 30_000)))
        assertEquals(none, back(thread("b", "completed", now - 30_000)))
        assertEquals("read there", none, back(thread("b", "completed", now + 30_000).copy(lastVisitedAt = now + 40_000)))
        assertEquals("only what needs the user", none, back(thread("b", "completed", now + 30_000), onlyWhenNeeded = true))
        assertEquals(listOf(Phase.Failed) to 0, back(thread("b", "failed", now + 30_000), onlyWhenNeeded = true))
    }

    @Test
    fun `an answered question does not bring an old end back`() {
        val rules = AlertRules()
        val old = thread("a", "completed", now - 3_600_000L)
        val child = thread("c", "running", lineage = asChild)
        rules.update("e", shell(old, child), now, false)
        assertEquals(1, rules.update("e", shell(old, child.copy(pendingRuntimeRequest = ask("r1"))), now + 1, false).posts().size)
        assertEquals(listOf(AlertChange.Clear("e", "a")), rules.update("e", shell(old, child), now + 2, false))
        rules.update("e", shell(thread("a", "running", now - 3_600_000L), child), now + 3, false)
        assertEquals("the next turn is", 1, rules.update("e", shell(thread("a", "completed", now + 4)), now + 4, false).posts().size)
    }

    @Test
    fun `helpers that end after a restart complete their turn, however long they took`() {
        val done = thread("a", "completed", now - 3_600_000L).copy(lastVisitedAt = now - 3_000_000L)
        val helped = done.copy(pendingBackgroundTasks = listOf(BackgroundTask(taskId = "t", kind = "subagent")))
        val rules = AlertRules()
        rules.update("e", shell(helped, live = false), now, false)
        assertEquals(listOf(Phase.Completed), rules.update("e", shell(done), now, false).posts().map { it.phase })
        assertTrue(rules.update("e", shell(done), now + 1, false).isEmpty())
    }

    @Test
    fun `cycles of asking, answering and finishing are each told once, through every reconnect`() {
        val rules = AlertRules()
        val told = ArrayList<String>()
        fun hears(at: Long, thread: ThreadShell) = repeat(2) {
            rules.update("e", shell(thread, live = false), at, false)
            rules.update("e", shell(thread), at, false).posts().forEach { told += "${it.phase} ${it.requestId ?: it.at}" }
        }
        var ended: Long? = null
        val expected = (1..3).flatMap { round ->
            val at = now + round * 60_000L
            hears(at, thread("a", "running", ended))
            hears(at + 1, thread("a", "running", ended, ask("r$round")))
            hears(at + 2, thread("a", "running", ended))
            ended = at + 3
            hears(at + 3, thread("a", "completed", ended))
            listOf("Approval r$round", "Completed ${at + 3}")
        }
        assertEquals(expected, told)
    }
}

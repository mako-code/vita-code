package dev.mako.vita.code

import dev.mako.vita.code.watch.HeldAlerts
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a question that was on screen is told after all. No time passes here but the one the test lets pass. */
class HeldAlertsTest {
    /** Runs what is due only when asked to, so a test can put something between a timer that is over and what follows it. */
    private class Clock : CoroutineDispatcher() {
        private val due = ArrayDeque<Runnable>()
        private val sleepers = ArrayList<Pair<Long, CompletableDeferred<Unit>>>()
        private var now = 0L
        val waits get() = sleepers.size

        override fun dispatch(context: CoroutineContext, block: Runnable) { due += block }

        suspend fun sleep(ms: Long) = CompletableDeferred<Unit>().let { gate ->
            val sleeper = now + ms to gate
            sleepers += sleeper
            try { gate.await() } finally { sleepers -= sleeper }
        }

        fun run() { while (true) (due.removeFirstOrNull() ?: return).run() }

        /** The time is over, but nobody has noticed yet. */
        fun elapse(ms: Long) {
            run()
            now += ms
            sleepers.filter { it.first <= now }.forEach { it.second.complete(Unit) }
        }

        fun pass(ms: Long) { elapse(ms); run() }
    }

    private val clock = Clock()
    private val told = ArrayList<String>()
    private var whileTelling: suspend (String) -> Unit = {}
    private val held = HeldAlerts<String>(CoroutineScope(SupervisorJob() + clock), 4_000, clock::sleep) { whileTelling(it); told += it }
    private val one = "mac" to "one"
    private val two = "mac" to "two"

    @Test
    fun `a glance back starts the whole wait anew`() {
        held.inFront(true)
        assertTrue(held.hold(one, "q1"))
        held.inFront(false); clock.pass(3_000)
        held.inFront(true); clock.pass(500)
        held.inFront(false); clock.pass(3_999)
        assertEquals("the first wait is long over", emptyList<String>(), told)
        clock.pass(1)
        assertEquals(listOf("q1"), told)
        clock.pass(20_000)
        assertEquals("and only once", listOf("q1"), told)
    }

    @Test
    fun `a wait that is over but was not noticed before a glance back tells nothing`() {
        held.inFront(true); held.hold(one, "q1")
        held.inFront(false); clock.elapse(4_000)
        held.inFront(true); held.inFront(false); clock.pass(3_999)
        assertEquals(emptyList<String>(), told)
        clock.pass(1)
        assertEquals(listOf("q1"), told)
    }

    @Test
    fun `held just before somebody leaves, it is told after the wait`() {
        held.inFront(true)
        assertTrue(held.hold(one, "q1"))
        held.inFront(false); clock.pass(3_999)
        assertEquals(emptyList<String>(), told)
        clock.pass(1)
        assertEquals(listOf("q1"), told)
    }

    @Test
    fun `just after somebody left nothing is held, so it is told at once`() {
        held.inFront(true); held.inFront(false)
        assertFalse(held.hold(one, "q1"))
        assertEquals("it is not kept as well", null, held.remove(one))
        clock.pass(20_000)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun `on screen nothing is told, and without a question nobody waits`() {
        held.inFront(true); held.inFront(false); clock.run()
        assertEquals(0, clock.waits)
        held.inFront(true); held.hold(one, "q1"); clock.pass(60_000)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun `an answer and a newer question count also during the wait`() {
        held.inFront(true); held.hold(one, "q1"); held.hold(two, "q2"); held.hold(two, "q3")
        held.inFront(false); clock.pass(2_000)
        assertEquals("q1", held.remove(one))
        clock.pass(2_000)
        assertEquals(listOf("q3"), told)
    }

    @Test
    fun `leaving twice does not make the wait longer`() {
        held.inFront(true); held.hold(one, "q1")
        held.inFront(false); clock.pass(3_000)
        held.inFront(false); clock.pass(1_000)
        assertEquals(listOf("q1"), told)
    }

    @Test
    fun `whoever is back while one is told gets that one whole and the next not yet`() {
        val words = CompletableDeferred<Unit>()
        whileTelling = { if (it == "q1") words.await() }
        held.inFront(true); held.hold(one, "q1"); held.hold(two, "q2")
        held.inFront(false); clock.pass(4_000)
        held.inFront(true); words.complete(Unit); clock.pass(20_000)
        assertEquals(listOf("q1"), told)
        held.inFront(false); clock.pass(4_000)
        assertEquals(listOf("q1", "q2"), told)
    }

    @Test
    fun `what a removed computer asked is told to nobody`() {
        held.inFront(true)
        held.hold(one, "q1"); held.hold("other" to "one", "q2")
        held.forget("mac")
        held.inFront(false)
        clock.pass(4_000)
        assertEquals(listOf("q2"), told)
    }
}

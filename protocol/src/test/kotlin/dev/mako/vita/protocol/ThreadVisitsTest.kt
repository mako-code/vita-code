package dev.mako.vita.protocol

import org.junit.Test
import org.junit.Assert.assertEquals

class ThreadVisitsTest {
    private data class Visit(val at: Long, val opened: Boolean = false)

    private class Desk(var thread: VisitedThread?) {
        var time = 1_000_000L
        var session = 1
        var online = true
        var viewing = true
        val attempts = ArrayList<Visit>()
        val visits = ArrayList<Visit>()
        var held: ((Boolean) -> Unit)? = null
        var hold = false
        private var timer: Pair<Long, () -> Unit>? = null
        val tracker = VisitTracker(
            now = { time },
            schedule = { delay, run ->
                val mine = time + delay to run
                timer = mine
                ({ if (timer === mine) timer = null })
            },
            thread = { thread },
            session = { session },
            viewing = { viewing },
            send = { at, opened, done ->
                attempts += Visit(at, opened)
                if (hold) held = done else {
                    if (online) visits += Visit(at, opened)
                    done(online)
                }
            },
        )

        fun set(change: VisitedThread.() -> VisitedThread) {
            thread = thread!!.change()
            tracker.update()
        }

        fun pass(ms: Long) {
            val end = time + ms
            while (true) {
                val (at, run) = timer?.takeIf { it.first <= end } ?: break
                timer = null
                time = at
                run()
            }
            time = end
        }
    }

    private fun thread(updated: Long, visited: Long? = 0, completed: Long? = null, woke: Long? = null) = VisitedThread(updated, visited, null, completed, woke)
    private fun open(thread: VisitedThread?, before: Desk.() -> Unit = {}) = Desk(thread).apply { before(); tracker.update() }

    @Test fun `an open is sent once and streaming is held back`() {
        val desk = open(thread(10_000))
        assertEquals(listOf(Visit(10_000, true)), desk.visits)
        desk.pass(1_000)
        desk.set { copy(updatedAt = 11_000) }
        desk.set { copy(updatedAt = 12_000) }
        assertEquals(1, desk.visits.size)
        desk.pass(VisitTracker.StreamingMs - 1_000)
        assertEquals(listOf(Visit(12_000)), desk.visits.drop(1))
    }

    @Test fun `a result that was not seen is sent at once`() {
        val desk = open(thread(10_000))
        desk.set { copy(updatedAt = 20_000, completedAt = 20_000) }
        assertEquals(listOf(Visit(20_000)), desk.visits.drop(1))
    }

    @Test fun `a wake is sent at once and once`() {
        val desk = open(thread(10_000))
        desk.set { copy(wokeAt = 15_000) }
        desk.set { copy(updatedAt = 16_000) }
        assertEquals(listOf(Visit(15_000)), desk.visits.drop(1))
    }

    @Test fun `marking the open thread unread lasts until something new happens`() {
        val desk = open(thread(10_000))
        desk.set { copy(lastVisitedAt = 10_000) }
        desk.set { copy(lastVisitedAt = 5_000) }
        desk.pass(VisitTracker.StreamingMs)
        assertEquals(1, desk.visits.size)
        desk.set { copy(updatedAt = 30_000) }
        assertEquals(listOf(Visit(30_000)), desk.visits.drop(1))
    }

    @Test fun `a thread that is not on screen is not visited`() {
        val desk = open(thread(10_000)) { viewing = false }
        desk.set { copy(updatedAt = 20_000) }
        assertEquals(emptyList<Visit>(), desk.attempts)
        desk.viewing = true
        desk.tracker.update()
        assertEquals(listOf(Visit(20_000, true)), desk.visits)
    }

    @Test fun `the open waits for the thread to arrive`() {
        val desk = open(null)
        assertEquals(emptyList<Visit>(), desk.attempts)
        desk.thread = thread(10_000, visited = null)
        desk.tracker.update()
        assertEquals(listOf(Visit(10_000, true)), desk.visits)
    }

    @Test fun `leaving drops the visit that was waiting`() {
        val desk = open(thread(10_000))
        desk.set { copy(updatedAt = 11_000) }
        desk.tracker.stop()
        desk.pass(VisitTracker.StreamingMs)
        assertEquals(1, desk.visits.size)
    }

    @Test fun `what failed is tried once per connection`() {
        val desk = open(thread(10_000)) { online = false }
        repeat(20) { desk.pass(1_000); desk.tracker.update() }
        desk.set { copy(updatedAt = 20_000, completedAt = 20_000) }
        assertEquals(1, desk.attempts.size)
        desk.session++
        desk.tracker.update()
        assertEquals(2, desk.attempts.size)
        desk.online = true
        desk.session++
        desk.tracker.update()
        desk.pass(VisitTracker.RetryMs)
        assertEquals(listOf(Visit(20_000, true)), desk.visits)
    }

    @Test fun `a lost answer is not sent again over a later mark unread`() {
        val desk = open(thread(10_000, completed = 10_000)) { hold = true }
        desk.thread = desk.thread!!.copy(openedAt = 5.0, lastVisitedAt = 9_999)
        desk.held!!(false)
        desk.session++
        desk.tracker.update()
        desk.pass(VisitTracker.StreamingMs)
        assertEquals(1, desk.attempts.size)
    }

    @Test fun `opening a thread that was already seen does not move the visit`() {
        val desk = open(thread(10_000, visited = 12_000))
        assertEquals(listOf(Visit(12_000, true)), desk.visits)
    }
}

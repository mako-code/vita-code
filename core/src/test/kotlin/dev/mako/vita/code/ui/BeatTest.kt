package dev.mako.vita.code.ui

import androidx.compose.runtime.BroadcastFrameClock
import dev.mako.vita.code.ui.motion.Beat
import java.util.PriorityQueue
import java.util.TreeSet
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A screen and its main thread, whose time goes on only when the test says so. */
@OptIn(InternalCoroutinesApi::class)
private class Screen(val hertz: Double) : CoroutineDispatcher(), Delay {
    var now = 1_000_000_000L
    private var order = 0
    private val due = PriorityQueue<Triple<Long, Int, Runnable>>(compareBy({ it.first }, { it.second }))
    private val asked = TreeSet<Long>()
    private var next = 0L
    private val clock = BroadcastFrameClock { next = ((now / (1e9 / hertz)).toLong() + 1).let { (it * (1e9 / hertz)).toLong() + 1 } }
    val scope = CoroutineScope(this + clock)

    /** Whoever is woken next is woken so many milliseconds too late, as by a phone that is busy. */
    var late = 0L

    /** The moments at which something was drawn. */
    val drawn = asked

    override fun dispatch(context: CoroutineContext, block: Runnable) { due += Triple(now, order++, block) }
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        due += Triple(now + (timeMillis + late.also { late = 0 }) * 1_000_000, order++, Runnable { with(continuation) { resumeUndispatched(Unit) } })
    }

    fun run(ms: Long) {
        val end = now + ms * 1_000_000
        while (true) {
            val frame = if (clock.hasAwaiters) next else Long.MAX_VALUE
            val task = due.peek()?.first ?: Long.MAX_VALUE
            val at = minOf(frame, task)
            if (at > end) break
            now = maxOf(now, at)
            if (task <= frame) due.poll()!!.third.run() else {
                asked += frame
                clock.sendFrame(frame)
            }
        }
        now = end
    }
}

class BeatTest {
    private fun rest(hertz: Double, many: Int = 9, before: Screen.(Beat) -> Unit = {}): Pair<Int, List<Int>> {
        val screen = Screen(hertz)
        val beat = Beat { screen.now }.apply { this.hertz = hertz.toFloat() }
        val steps = IntArray(many)
        repeat(many) { one ->
            screen.scope.launch {
                // They begin at any moment.
                delay(one * 37L % 101)
                while (true) beat.frame { steps[one]++ }
            }
        }
        screen.run(500)
        screen.before(beat)
        screen.drawn.clear()
        steps.fill(0)
        screen.run(1_000)
        screen.scope.cancel()
        return screen.drawn.size to steps.toList()
    }

    @Test
    fun `the resting surface shares one callback then hands every frame back to the window`() {
        val screen = Screen(120.0)
        val beat = Beat { screen.now }.apply { hertz = 120f; choose(0, saving = true) }
        var calls = 0
        var draws = 0
        val steps = IntArray(3)
        beat.surface = Beat.SurfaceFrames(screen) { wait ->
            delay(wait)
            androidx.compose.runtime.withFrameNanos { calls++; it }
        }
        beat.moved = { draws++ }
        for (i in steps.indices) screen.scope.launch { beat.go { steps[i]++; true } }
        screen.run(1_000)
        assertTrue("surface asked for $calls frames", calls in 29..31)
        assertTrue(steps.all { it == draws })
        assertEquals(calls, draws)
        val rested = draws
        beat.touch()
        beat.surface = null
        screen.run(9)
        assertTrue("the first vsync after a touch belongs to the window", draws > rested)
        screen.run(991)
        assertTrue("the window drew ${draws - rested}", draws - rested in 119..121)
        assertEquals("no late callback", rested, calls)
        assertTrue(steps.all { it == draws })
        screen.scope.cancel()
        screen.run(200)
        val stopped = draws
        screen.run(500)
        assertEquals(stopped, draws)
    }

    @Test
    fun `at rest everything draws in the same sixty frames`() {
        val (frames, steps) = rest(120.0)
        assertTrue("$frames frames", frames in 59..61)
        assertTrue("$steps", steps.all { it in 59..61 })
    }

    @Test
    fun `a touch brings every frame back, and one and a half seconds later they rest again`() {
        assertTrue(rest(120.0) { it.touch() }.first in 119..121)
        assertTrue(rest(120.0) { it.touch(); run(1_600) }.first in 59..61)
    }

    @Test
    fun `only automatic motion slows down after a long pause and responds to the next touch`() {
        val screen = Screen(120.0)
        val beat = Beat { screen.now }.apply { hertz = 120f }
        var frames = 0
        screen.scope.launch { beat.go { frames++; true } }
        fun oneSecond() = run { frames = 0; screen.run(1_000); frames }
        try {
            screen.run(8_500)
            assertTrue("the page is still", oneSecond() in 29..31)
            assertEquals(60f, beat.displayRest, 0f)
            beat.touch()
            assertTrue("the next gesture gets every frame", oneSecond() in 116..121)
            screen.run(8_500)
            beat.resume()
            assertTrue("coming back", oneSecond() in 58..61)
            beat.choose(60, saving = false)
            screen.run(8_500)
            assertTrue("an explicit choice lasts", oneSecond() in 59..61)
        } finally {
            screen.scope.cancel()
        }
    }

    @Test
    fun `whoever is woken too late falls in with the others again`() {
        val (frames, steps) = rest(120.0, many = 3) { late = 6; run(300) }
        assertTrue("$frames frames", frames in 59..61)
        assertTrue("$steps", steps.all { it in 59..61 })
    }

    @Test
    fun `all go along with the first one, and go on when that one leaves`() {
        val screen = Screen(120.0)
        val beat = Beat { screen.now }.apply { hertz = 120f }
        val steps = IntArray(3)
        val jobs = List(3) { one -> screen.scope.launch { beat.go { ++steps[one] < if (one == 2) 5 else Int.MAX_VALUE } } }
        screen.run(500)
        assertEquals("it said that it had arrived", 5, steps[2])
        assertTrue(jobs[2].isCompleted)
        val before = steps[1]
        jobs[0].cancel()
        screen.run(1_000)
        assertTrue("${steps[1] - before}", steps[1] - before in 58..61)
        jobs[1].cancel()
        screen.run(100)
        screen.drawn.clear()
        screen.run(1_000)
        assertEquals("nobody is left who wants a frame", 0, screen.drawn.size)
        screen.scope.cancel()
    }

    @Test
    fun `when several stop at once, those that are left go on`() {
        val screen = Screen(120.0)
        val beat = Beat { screen.now }.apply { hertz = 120f }
        var steps = 0
        val page = List(3) { screen.scope.launch { beat.go { true } } }
        screen.scope.launch { beat.go { steps++; true } }
        screen.run(500)
        page.forEach { it.cancel() }
        steps = 0
        screen.run(1_000)
        screen.scope.cancel()
        assertTrue("$steps", steps in 58..61)
    }

    @Test
    fun `a quiet wave settles until a touch, new work or a return while manual rates stay on`() {
        var time = 0L
        val beat = Beat { time }
        fun quiet(after: Long): Float {
            time += after * 1_000_000
            return beat.waveSpeed(quiet = true)
        }
        assertEquals(1f, quiet(29_000), 0f)
        assertEquals(0.5f, quiet(500), 0.001f)
        assertEquals(0f, quiet(500), 0f)
        assertTrue(beat.wavePaused)
        beat.choose(0, saving = false)
        assertTrue(beat.wavePaused)
        beat.touch()
        assertTrue(!beat.wavePaused)
        assertEquals(1f, quiet(10_000), 0f)
        assertEquals(0f, quiet(20_000), 0f)
        assertEquals(1f, beat.waveSpeed(quiet = false), 0f)
        assertTrue(!beat.wavePaused)
        assertEquals(1f, quiet(15_000), 0f)
        assertEquals(0f, quiet(15_000), 0f)
        beat.resume()
        assertTrue(!beat.wavePaused)
        assertEquals(0f, quiet(30_000), 0f)
        beat.choose(30, saving = true)
        assertTrue(!beat.wavePaused)
        assertEquals(1f, quiet(120_000), 0f)
        beat.choose(0, saving = true)
        assertEquals(1f, quiet(1_000), 0f)
        assertEquals(0f, quiet(29_000), 0f)
    }

    @Test
    fun `while a page is built a touch does not bring every frame back`() {
        val screen = Screen(120.0)
        val beat = Beat { screen.now }.apply { hertz = 120f }
        screen.scope.launch { beat.go { true } }
        screen.run(500)
        beat.touch()
        screen.scope.launch { beat.calmly { delay(300) } }
        screen.drawn.clear()
        screen.run(300)
        assertTrue("${screen.drawn.size}", screen.drawn.size in 17..19)
        screen.drawn.clear()
        screen.run(300)
        assertTrue("then it does: ${screen.drawn.size}", screen.drawn.size in 34..37)
        screen.scope.cancel()
    }

    @Test
    fun `a slower screen shows all it can`() {
        for (hertz in listOf(60.0, 90.0)) assertEquals("$hertz", hertz, rest(hertz).first.toDouble(), 1.0)
        assertEquals(72.0, rest(144.0).first.toDouble(), 1.0)
    }

    @Test
    fun `a spring beside them has every frame, and they stay at theirs`() {
        val screen = Screen(120.0)
        val beat = Beat { screen.now }.apply { hertz = 120f }
        var calm = 0
        var quick = 0
        repeat(3) { screen.scope.launch { while (true) beat.frame { calm++ } } }
        screen.scope.launch { while (true) androidx.compose.runtime.withFrameNanos { quick++ } }
        screen.run(1_000)
        screen.scope.cancel()
        assertTrue("$quick", quick in 119..121)
        assertTrue("$calm", calm in 3 * 59..3 * 61)
    }

    @Test
    fun `a screen offers what it can show evenly`() {
        assertEquals(listOf(30, 40, 60, 120), Beat.rates(120.00001f))
        assertEquals(listOf(30, 45, 90), Beat.rates(90f))
        assertEquals(listOf(30, 60), Beat.rates(60.000004f))
    }

    private fun chosen(hertz: Double, rate: Int, saving: Boolean = false, touched: Boolean = false): Int {
        val screen = Screen(hertz)
        val beat = Beat { screen.now }.apply { this.hertz = hertz.toFloat(); choose(rate, saving) }
        var steps = 0
        screen.scope.launch { beat.go { steps++; true } }
        screen.run(500)
        if (touched) beat.touch()
        steps = 0
        screen.run(1_000)
        screen.scope.cancel()
        return steps
    }

    @Test
    fun `it has as many frames at rest as were chosen, and all of them under a hand`() {
        for (hertz in listOf(60, 90, 120)) for (rate in Beat.rates(hertz.toFloat())) {
            assertEquals("$rate of $hertz", rate.toDouble(), chosen(hertz.toDouble(), rate).toDouble(), 1.0)
            assertEquals("$rate of $hertz, touched", hertz.toDouble(), chosen(hertz.toDouble(), rate, touched = true).toDouble(), 1.0)
        }
    }

    @Test
    fun `by itself it has sixty, thirty while the phone saves power, and a choice counts more than that`() {
        assertEquals(60.0, chosen(120.0, 0).toDouble(), 1.0)
        assertEquals(30.0, chosen(120.0, 0, saving = true).toDouble(), 1.0)
        assertEquals(120.0, chosen(120.0, 120, saving = true).toDouble(), 1.0)
    }
}

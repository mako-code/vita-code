package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.strand.Course
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Threads
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.strand.particles
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveColors
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.code.ui.theme.apart
import dev.mako.vita.code.ui.theme.dayColors
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.wave
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.WireJson
import java.lang.management.ManagementFactory
import kotlinx.serialization.encodeToString
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaveTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun look(set: WaveSet, dark: Boolean) = waveLook(context, WaveChoice(set), dark)

    @Test
    fun `whoever waits has a place of their own along the wave`() {
        for (count in 1..12) { val places = List(count) { wavePlace(it, count) }; assertEquals(places.sorted().distinct(), places); assertTrue("$places", places.all { it in 0.06f..0.94f }) }
        assertTrue("more of them stay on it", wavePlace(0, 40) in 0f..1f)
    }

    @Test
    fun `a point of the screen is a share of the wave, from the right where people read that way`() {
        val touch = WaveTouch().apply { left = 80f; width = 400f }
        assertEquals(0.25f, touch.share(180f), 0.001f)
        assertEquals("nothing is known of a list yet", 0.4f, touch.overList(0.4f), 0.001f)
        touch.listLeft = 180f; touch.listWidth = 300f
        assertEquals("a list beside a rail begins later than the wave", 0.25f, touch.overList(0f), 0.001f)
        touch.mirrored = true
        assertEquals(0.75f, touch.share(180f), 0.001f)
        assertEquals(0f, touch.overList(0f), 0.001f)
        assertEquals(0.75f, touch.overList(1f), 0.001f)
    }

    @Test
    fun `each agent lifts the wave and brings particles, and nobody brings none`() {
        val lifts = (0..12).map(::waveEnergy)
        assertTrue("$lifts", lifts.zipWithNext().all { (less, more) -> more > less } && lifts.first() == 0f && lifts.last() <= 1f)
        val counts = lifts.map(::particles)
        assertTrue("$counts", counts.zipWithNext().all { (less, more) -> more > less })
        val full = counts[3]
        assertTrue("three agents: $full, twelve: ${counts[12]}", full in 780..900 && counts[12] <= 1_000)
        assertEquals("nobody: half as many", 0.5f, counts[0] / full.toFloat(), 0.06f)
    }

    private val stage = StrandStage().apply { width = 1_440f; height = 740f; dp = 3.5f }
    private fun pose(lift: Float = 1f, at: Double = 8.0) = WavePose().apply { begin(at); this.lift = lift; WavePose.dye(look(WaveSet.Mako, true).colors, dyes) }

    @Test
    fun `the mesh keeps within its limits at its fullest, and turns round for people who read from the right`() {
        val ribbon = Ribbon()
        for (second in 0 until 600 step 7) {
            ribbon.build(pose(at = second.toDouble()).apply { call = 1f; touch = 1f; touchAt = 0.2f; dust = 1.55f; high = 1.5f; wide = 1.8f; repeat(6) { surge(1f) }; flow(1f) }, stage)
            assertTrue("a short can name every vertex: ${ribbon.size}", ribbon.size <= 65_536)
            for (i in 0 until ribbon.size * 2 step 2) {
                val x = ribbon.places[i]
                val y = ribbon.places[i + 1]
                assertTrue("vertex $i at $x, $y", x.isFinite() && y.isFinite() && x in -200f..1_640f)
            }
        }
        ribbon.build(pose(), stage)
        val ahead = FloatArray(200) { ribbon.places[it] }
        stage.mirrored = true
        ribbon.build(pose(), stage)
        for (i in 0 until 200 step 2) {
            assertEquals(1_440f - ahead[i], ribbon.places[i], 0.01f)
            assertEquals(ahead[i + 1], ribbon.places[i + 1], 0.01f)
        }
        stage.mirrored = false
    }

    /** The axis of the stream and how wide it is, at 24 places, in dp. */
    private fun shape(pose: WavePose, course: Course = Course(24)): FloatArray {
        course.lay(pose, stage)
        return FloatArray(48) { (if (it < 24) course.axis[it] else course.round[it - 24]) / stage.dp }
    }

    private fun apart(a: FloatArray, b: FloatArray) = sqrt(a.indices.sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() } / a.size)

    @Test
    fun `each agent makes the stream higher and wider, and at rest it has two thirds of both`() {
        fun much(agents: Int) = (0 until 600 step 5).map { shape(pose(waveEnergy(agents), it.toDouble())).let { one -> one.take(24).max() - one.take(24).min() + one.takeLast(24).average() } }.average()
        val means = (0..8).map(::much)
        assertTrue("$means", means.zipWithNext().all { (less, more) -> more > less + 0.1 })
        assertTrue("${means[0]} of ${means[4]} dp", means[0] / means[4] in 0.55..0.75)
    }

    @Test
    fun `its movement does not come back in ten minutes`() {
        val course = Course(24)
        // Three moments, a second apart each, make a movement.
        val now = pose(0.69f)
        val shapes = List(600) { repeat(20) { now.flow(0.05f) }; shape(now, course) }
        val nearest = (0 until 597).minOf { a -> (a + 6 until 597).minOfOrNull { b -> (0..2).maxOf { apart(shapes[a + it], shapes[b + it]) } } ?: 99.0 }
        val usual = (0 until 597).map { apart(shapes[it], shapes[(it + 300) % 597]) }.average()
        println("~~ two movements are $usual dp apart, the two most alike ones of ten minutes $nearest dp")
        assertTrue("two of them are only $nearest dp apart", nearest > 1.2)
    }

    @Test
    fun `it hurries and lingers and never turns round`() {
        val now = pose()
        var least = 9.0
        var most = 0.0
        repeat(40_000) { val from = now.flowed; now.flow(0.05f); val pace = (now.flowed - from) / 0.05; least = minOf(least, pace); most = maxOf(most, pace) }
        println("~~ it flows $least to $most widths a second")
        assertTrue("$least", least > 0.03)
        assertTrue("it varies: $least to $most", most > 4 * least)
    }

    @Test
    fun `nothing jumps from frame to frame, also after days, where its circles join and when a step comes`() {
        val ribbon = Ribbon()
        // 6400 seconds are once round in time, and after 6826 it has flowed once round along the width.
        for (start in listOf(3.0, 6_399.5, 6_826.0, 360_000.0, 2_000_000.0)) {
            val now = pose(0.69f, start).apply { dust = 0f }
            fun built(): FloatArray { ribbon.build(now, stage); return ribbon.places.copyOf(ribbon.size * 2) }
            var before = built()
            var last = 0f
            for (frame in 0 until 90) {
                if (frame == 40) now.surge(1f)
                now.flow(1 / 60f)
                val next = built()
                // Down is what moves. How far a line reaches changes with its light, not with its place, so the middles count.
                val moved = (0 until Threads.Many * Ribbon.Columns).maxOf { i -> ((13 * Ribbon.Columns + i * 7 + 3) * 2 + 1).let { abs(next[it] - before[it]) } } / stage.dp
                assertTrue("from $start, frame $frame: $moved dp", moved < 2f)
                if (frame > 1) assertTrue("from $start, frame $frame: $last, then $moved dp", abs(moved - last) < 0.12f)
                last = moved
                before = next
            }
        }
    }

    @Test
    fun `at rest everything drifts`() {
        val moved = ArrayList<Double>()
        val gone = ArrayList<Float>()
        for (start in 0 until 300 step 5) {
            val now = pose(0f, start.toDouble())
            val ribbon = Ribbon().apply { build(now, stage) }
            val (from, dust) = shape(now) to FloatArray(60) { ribbon.particleNow(it) }
            repeat(40) { now.flow(0.05f) }
            ribbon.build(now, stage)
            moved += apart(from, shape(now))
            gone += dust.indices.map { abs(dust[it] - ribbon.particleNow(it)) * stage.width / stage.dp }.sorted()[30]
        }
        println("~~ at rest, in 2 s: the stream ${moved.min()} to ${moved.max()} dp, particles ${gone.min()} to ${gone.max()} dp")
        assertTrue("the stream moves by ${moved.min()} dp", moved.min() >= 1.2)
        assertTrue("half of the particles move by at least ${gone.min()} dp", gone.min() >= 4f)
    }

    @Test
    fun `a step is a soft light that goes along once, and without one there is none`() {
        val course = Course(Ribbon.Columns)
        val now = pose(0.69f)
        fun light(): FloatArray { course.lay(now, stage); return course.surge.copyOf() }
        assertTrue("nobody took a step", light().all { it == 0f })
        assertTrue(now.surge(1f))
        var before = light()
        val heads = ArrayList<Int>()
        repeat(330) { frame ->
            now.flow(1 / 60f)
            val next = light()
            assertTrue("frame $frame: it comes up softly", next.indices.maxOf { abs(next[it] - before[it]) } < 0.06f)
            assertTrue("frame $frame: it has no edge", next.toList().zipWithNext().maxOf { (a, b) -> abs(a - b) } < 0.08f)
            if (next.max() > 0.2f) heads += next.indices.maxBy { next[it] }
            before = next
        }
        assertTrue("it goes along: $heads", heads.first() < 20 && heads.last() == Ribbon.Columns - 1 && heads.zipWithNext().all { (a, b) -> b >= a - 1 })
        assertTrue("and is gone", light().all { it == 0f })
        repeat(6) { assertTrue(now.surge(1f)) }
        assertTrue("no more than six are on their way", !now.surge(1f))
        now.flow(1f)
        assertTrue("many are not brighter than one", light().max() <= 1f)
    }

    @Test
    fun `old words are gone before new ones come`() {
        for (hand in listOf(Handover(), Handover(quick = true))) {
            val old = TargetBasedAnimation(hand.leaving, Float.VectorConverter, 1f, 0f)
            val new = TargetBasedAnimation(hand.coming, Float.VectorConverter, 0f, 1f)
            for (ms in 0..400) assertTrue("at $ms ms", minOf(old.getValueFromNanos(ms * 1_000_000L), new.getValueFromNanos(ms * 1_000_000L)) <= 0.001f)
            assertEquals(1f, new.getValueFromNanos(400_000_000), 0f)
        }
    }

    @Test
    fun `somebody who wants no particles sees none, and a wider stream is wider`() {
        val ribbon = Ribbon()
        ribbon.build(pose().apply { dust = 0f }, stage)
        assertEquals(0, ribbon.shown)
        val bare = ribbon.size
        assertEquals(Ribbon.Columns * 13 + Threads.Many * Ribbon.Columns * 7, bare)
        fun low(wide: Float): Double { val course = Course(24).apply { lay(pose().apply { this.wide = wide }, stage) }; return course.round.average() }
        assertTrue(low(1.8f) > low(1f) + 20f && low(1f) > low(0.3f) + 20f)
        ribbon.build(pose(), stage)
        assertTrue("${ribbon.shown}", ribbon.shown in 400..1_120)
    }

    @Test
    fun `a frame takes well under a millisecond and makes nothing new`() {
        val ribbon = Ribbon()
        val full = pose().apply { call = 1f; touch = 1f; repeat(6) { surge(1f) } }
        val canvas = Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        ribbon.draw(canvas, full, stage)
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        assertTrue(threads.isThreadAllocatedMemoryEnabled && threads.isThreadCpuTimeEnabled)

        fun advance(at: Int) {
            full.flow(1 / 120f)
            if (at % 60 == 0) full.surge(1f)
        }

        // Budget the mesh builder's CPU work. Wall time on a shared worker also includes
        // time the JVM spends waiting for other test processes to give up a core.
        repeat(2_500) { advance(it); ribbon.build(full, stage) }
        // Replay the same busy stretch so a brief change in host CPU speed or JIT compilation
        // does not decide the result. Every frame from every pass counts toward the median.
        val initial = WavePose().apply { take(full) }
        val frames = 400
        val times = LongArray(5 * frames) { index ->
            val frame = index % frames
            if (frame == 0) full.take(initial)
            advance(frame)
            val start = threads.currentThreadCpuTime
            ribbon.build(full, stage)
            threads.currentThreadCpuTime - start
        }
        times.sort()
        val median = times[times.size / 2]
        val p95 = times[times.size * 95 / 100]
        val before = threads.currentThreadAllocatedBytes
        repeat(500) { full.flow(1 / 60f); ribbon.build(full, stage) }
        val each = (threads.currentThreadAllocatedBytes - before) / 500
        val report = "Ribbon CPU ns median $median p95 $p95 over ${times.size} frames, $each bytes/frame, ${ribbon.size} vertices"
        println(report)
        assertTrue("$report (limit 600000 ns)", median in 1L until 600_000L)
        assertTrue("$report (limit 64 bytes/frame)", each < 64)
    }

    @Test
    fun `whoever waits stands out from every wave, as light and as ink`() {
        val faint = buildList {
            for (dark in listOf(true, false)) for (set in WaveSet.entries) {
                val colors = look(set, dark).colors
                val away = (0..8).minOf { apart(colors.at(it / 8f), colors.waiting) }
                if (away < 0.1f) add("$set, dark $dark: ${"%.3f".format(away)}")
            }
        }
        assertEquals(emptyList<String>(), faint)
    }

    @Test
    fun `as ink every set can be seen on every paper, and as light on every ground`() {
        fun contrast(a: Color, b: Color): Float { val (light, low) = listOf(a.luminance(), b.luminance()).sortedDescending(); return (light + 0.05f) / (low + 0.05f) }
        for (tint in Tint.entries) for (dark in listOf(true, false)) {
            val ground = vitaColors(context, tint, dark).ground
            for (set in WaveSet.entries) {
                val colors = look(set, dark).colors
                assertTrue("$set on $tint, dark $dark: body ${contrast(colors.body, ground)}", contrast(colors.body, ground) >= 2.6f)
                assertTrue("$set on $tint, dark $dark: crest ${contrast(colors.light, ground)}", contrast(colors.light, ground) >= 6f)
            }
        }
    }

    @Test
    fun `two, three and four colors of one's own run from the first to the last`() {
        for (own in listOf(listOf(0xFF0000, 0x0000FF), listOf(0xFF0000, 0x00FF00, 0x0000FF), listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF))) {
            val colors = waveLook(context, WaveChoice(WaveSet.Own, own), true).colors
            val dyes = FloatArray(WavePose.Dyes).also { WavePose.dye(colors, it) }
            own.forEachIndexed { index, rgb ->
                val step = index * (WavePose.Steps - 1) / (own.size - 1)
                for (channel in 0..2) assertEquals("$own, color $index", (rgb shr (16 - 8 * channel) and 255) / 255f, dyes[step * 3 + channel], 0.02f)
            }
        }
        // Whatever stands in the file, there is a wave.
        for (broken in listOf(emptyList(), listOf(0x123456), List(9) { it * 1_000 })) assertTrue(waveLook(context, WaveChoice(WaveSet.Own, broken), true).colors.stops.size in 2..4)
    }

    @Test
    fun `the day has no leap and no gray hour`() {
        fun far(a: WaveColors, b: WaveColors) = a.stops.indices.maxOf { apart(a.stops[it], b.stops[it]) }
        val day = (0 until 1_440).map(::dayColors)
        assertTrue("from minute to minute", (day + day.first()).zipWithNext().all { (a, b) -> far(a, b) < 0.01f })
        val pale = day.indices.filter { minute -> day[minute].stops.maxOf { apart(it, Color.Gray) } < 0.05f }
        assertEquals(emptyList<Int>(), pale)
        assertTrue("morning is not evening", far(day[600], day[1_260]) > 0.15f)
        assertTrue("and someone who waits stands out all day", day.all { colors -> (0..4).minOf { apart(colors.at(it / 4f), colors.waiting) } >= 0.09f })
        assertTrue(wave(listOf(Color.Red, Color.Blue)).waiting !in listOf(Color.Red, Color.Blue))
    }

    @Test
    fun `one wave for all places, or each its own, and what was set is kept`() {
        val rose = WaveChoice(WaveSet.Rose, height = 16)
        val one = WaveSettings().with(WavePlace.Issues, rose)
        assertTrue(WavePlace.entries.all { one.at(it) == rose } && one.at(null) == rose)
        val apart = one.copy(apart = true).with(WavePlace.Threads, WaveChoice(WaveSet.Gold))
        assertEquals(listOf(WaveSet.Rose, WaveSet.Gold, WaveSet.Rose, WaveSet.Rose), WavePlace.entries.map { apart.at(it).set })
        assertEquals("together again, the common one is back", WaveSet.Rose, apart.copy(apart = false).at(WavePlace.Threads).set)
        assertEquals(apart, WireJson.decodeFromString<WaveSettings>(WireJson.encodeToString(apart)))
        val natural = waveLook(context, WaveChoice(), true)
        assertEquals(listOf(1f, 1f, 1f, 1f), listOf(natural.height, natural.speed, natural.particles, natural.ribbon))
        assertEquals(0f, waveLook(context, WaveChoice(particles = 0), true).particles)
    }
}

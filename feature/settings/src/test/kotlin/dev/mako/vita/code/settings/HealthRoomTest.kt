package dev.mako.vita.code.settings

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Nothing leaps, is cut or lies on anything else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthRoomTest {
    @Before fun english() { Locale.setDefault(Locale.US); Nowhere.opened.clear() }

    /** Where what stands below them is in every frame. */
    private fun StrandPage.film(frames: Int) = List(frames) { turn(1); top("Ways to reach it") }

    @Test fun `the first numbers come in as one movement, and later ones move nothing`() = StandInMac().use { mac ->
        val numbers = Numbers(cpu = 0.08, used = 9)
        val hold = CountDownLatch(1)
        mac.answers[Asking] = { hold.await(20, TimeUnit.SECONDS); numbers.next() }
        val page = healthPage(mac)
        page.await("a question") { mac.askedHealth == 1 }
        page.turn(20)
        val from = page.top("Ways to reach it")
        hold.countDown()
        val film = buildList { while (size < 300 && (size < 60 || last() == from || this[size - 2] != last())) { addAll(page.film(1)); Thread.sleep(2) } }
        val to = film.last()
        assertTrue("there is room for them now", to > from + 100)
        val steps = film.zipWithNext { a, b -> b - a }
        assertTrue("it turned round: $steps", steps.all { it >= -1f })
        assertTrue("it leapt: $steps", steps.max() < (to - from) * 0.3f)
        numbers.cpu = 0.97; numbers.used = 60
        page.await("the next numbers") { page.says("Processor, 97%") }
        assertTrue(page.film(40).all { it == to })
        page.end()
    }

    /** Lets [seconds] go by, and looks at every frame that is drawn meanwhile. */
    private fun StrandPage.watch(seconds: Int, look: () -> Unit) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        repeat(6) { turn(1); look() }
    }

    @Test fun `a minute of peaks, strains and lost disks moves nothing below`() = StandInMac().use { mac ->
        val numbers = Numbers(cpu = 0.4, disks = listOf(MainDisk, Archive))
        mac.says(numbers)
        mac.thread("t", """{"title":"Fix the cart"}""")
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        page.pass(1.0)
        val then = page.top("Ways to reach it")
        val tops = mutableSetOf<Float>()
        val heard = mutableSetOf<String>()
        fun look() { tops += page.top("Ways to reach it"); heard += page.spoken().filter { it in listOf("Low on memory", "Overloaded", "Has room to work again") } }
        val agents = """"heaviestAgents":[{"threadId":"t","agent":"claude","memoryBytes":32212254720},{"threadId":null,"agent":"codex","memoryBytes":5368709120}]"""
        for (peak in 0 until 10) {
            val up = peak % 2 == 0
            numbers.cpu = if (up) 0.99 else 0.08
            numbers.disks = if (peak % 3 == 1) listOf(MainDisk) else listOf(MainDisk, Archive)
            mac.strained(if (peak in 3..6) """{"cpu":"${if (up) "severe" else "none"}","memory":"severe",$agents}""" else if (up) """{"cpu":"severe",$agents}""" else """{"cpu":"none","heaviestAgents":[]}""")
            page.watch(6, ::look)
        }
        mac.strained("""{"cpu":"severe",$agents}""")
        page.watch(45, ::look)
        assertEquals("it said all of it", setOf("Low on memory", "Overloaded", "Has room to work again"), heard)
        assertEquals("and never moved", setOf(then), tops)
        page.end()
    }

    @Test @Config(qualifiers = "en-rUS-w411dp-h760dp-mdpi") fun `scrolled away and back it is as it was, at once`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        page.pass(1.0)
        fun scroll(by: Float) { page.nodes().first { it.config.getOrNull(SemanticsActions.ScrollBy) != null }.config[SemanticsActions.ScrollBy].action!!(0f, by); page.pass(1.0) }
        val high = page.top("Ways to reach it") - page.top("Studio Mac is right here")
        scroll(1_200f)
        assertFalse("it is out of sight", page.says(Memory41))
        scroll(-1_200f)
        assertEquals(high, page.top("Ways to reach it") - page.top("Studio Mac is right here"), 0.5f)
        page.end()
    }

    @Test fun `now is always at the end of the curve, which grows away from it and never leaps`() = StandInMac().use { mac ->
        val numbers = Numbers().apply { step = 6_100 }
        mac.says(numbers)
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        page.pass(1.0)
        val cell = page.nodes().first { it.config.getOrNull(HealthKey) != null }.boundsInRoot
        /** Where the curve begins and ends, in pixels. Null while there is none. */
        fun curve(): IntRange? {
            val picture = page.picture()
            val left = cell.left.toInt(); val wide = cell.right.toInt() - left
            val foot = IntArray(wide * 24).also { picture.getPixels(it, 0, wide, left, cell.bottom.toInt() - 24, wide, 24) }
            val seen = (0 until wide).filter { x -> (0 until 24).any { y -> foot[y * wide + x].let { android.graphics.Color.green(it) - android.graphics.Color.red(it) > 90 } } }.map { left + it }
            return if (seen.isEmpty()) null else seen.first()..seen.last()
        }
        assertEquals("one measurement is no curve", null, curve())
        val curves = mutableListOf<IntRange>()
        while (mac.askedHealth < 15) page.watch(1) { curve()?.let { curves += it } }
        assertTrue("it ends at now: $curves", curves.all { abs(it.last - (cell.right - 1)) <= 4 } && abs(curves.last().last - (cell.right - 1)) <= 1)
        val steps = curves.map { it.first }.zipWithNext { a, b -> a - b }
        assertTrue("it never goes back: $steps", steps.all { it >= 0 })
        assertTrue("nor leaps: $steps", steps.max() <= 5)
        assertEquals("and is full in the end", cell.left, curves.last().first.toFloat(), 3f)
        page.end()
    }

    @Test fun `with animations off they are there at once`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac, still = true)
        page.await("the first numbers") { page.says(Memory41) }
        page.turn(3)
        val then = page.top("Ways to reach it")
        assertTrue(page.film(30).all { it == then })
        page.end()
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h3000dp-mdpi") fun `on a small phone with large text nothing is cut or lies on anything else`() = whole(2f)
    @Test @Config(qualifiers = "en-rUS-w360dp-h2400dp-mdpi") fun `nor on a narrow one`() = whole(1f)
    @Test @Config(qualifiers = "ru-rRU-w360dp-h2400dp-mdpi") fun `nor in a language with long words`() = whole(1.3f, Locale.forLanguageTag("ru-RU"))

    private fun whole(font: Float, locale: Locale = Locale.US) = StandInMac().says(Numbers()).use { mac ->
        Locale.setDefault(locale)
        val page = healthPage(mac, font = font)
        page.await("the first numbers") { page.nodes().count { it.config.getOrNull(HealthKey) != null } == 4 }
        page.pass(1.0)
        val cells = page.nodes().filter { it.config.getOrNull(HealthKey) != null }.map { it.boundsInRoot }
        assertTrue("$cells", cells.all { it.left >= 24f && it.right <= page.root.width - 23f && it.height > 40 })
        for (one in cells) for (other in cells) if (one !== other) assertFalse("$one lies on $other", one.overlaps(other))
        val rows = cells.groupBy { it.top }.values
        assertTrue("those beside each other end on one line", rows.all { row -> row.all { abs(it.bottom - row[0].bottom) < 1f } })
        assertEquals(if (font > 1f) 4 else 2, rows.size)
        // Each ends with its line, which is drawn on the ground to its very end.
        val picture = page.picture()
        for (cell in cells) assertNotEquals("no line at the foot of $cell", picture.getPixel(4, cell.bottom.toInt()), picture.getPixel(cell.right.toInt() - 6, cell.bottom.toInt() - 1))
        page.end()
    }

    @Test @Config(qualifiers = "en-rUS-w1000dp-h1800dp-mdpi") fun `beside the list of settings there is one page that asks`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac) { SettingsScreen(Route.Settings()) }
        page.await("the list of computers") { page.says("${StandInMac.Label}, 23% busy") }
        page.press(StandInMac.Label)
        page.await("its page, with the numbers there are") { page.says(Memory41) }
        val before = mac.askedHealth
        page.pass(5.5)
        assertTrue("${mac.askedHealth} after $before", mac.askedHealth - before in 1..2)
        page.end()
    }
}

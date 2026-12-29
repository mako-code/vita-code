package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.first.film.Film
import dev.mako.vita.code.first.film.FilmClock
import dev.mako.vita.code.first.film.FilmMoment
import dev.mako.vita.code.first.film.FilmPrefs
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.light.WaveThreads
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The film of the first start: when it runs, how it ends, and that time alone decides what it shows. Each test with
 * the whole app has an Android of its own, because Compose draws once per process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmTest {
    @Before fun dark() { (RuntimeEnvironment.getApplication() as VitaApp).graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark }

    @Test fun `the introduction finishes in just over six seconds and skips in under half a second`() {
        val clock = FilmClock(plays = true)
        repeat(720) { clock.go(1f / 120) }
        assertFalse(clock.over)
        repeat(48) { clock.go(1f / 120) }
        assertTrue(clock.over)
        val skip = FilmClock(plays = true)
        skip.skip()
        repeat(55) { skip.go(1f / 120) }
        assertTrue(skip.over)
    }

    private fun FilmMoment.all() = listOf(written, caret, near, whole, computers, code, pulled, wave, settled, waveTime, lift, edge, edgeLight, pill, grown, headline, about, button, second)

    /** How white the button of the first page is. It is there only at the end, and unlike words it is white over its whole width. */
    private fun Phone.white(): Float {
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        return ((root.height * 0.8f).toInt() until (root.height * 0.95f).toInt() step 6).maxOf { y -> listOf(0.12f, 0.2f, 0.8f, 0.88f).minOf { android.graphics.Color.luminance(picture.getPixel((root.width * it).toInt(), y)) } }
    }

    private fun Phone.touch() {
        val now = SystemClock.uptimeMillis()
        for (what in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(now, now, what, 500f, 700f, 0).let { activity.dispatchTouchEvent(it); it.recycle() }
    }

    @Test fun `it runs once, a touch leads to its end, and it never comes back by itself`() = with(Phone(fresh = true, film = true)) {
        turn(400)
        assertTrue("the film is on: ${white()}", white() < 0.2f)
        assertTrue(graph.prefs[FilmPrefs.seen])
        touch(); turn(1_500)
        assertTrue("the first page is there: ${white()}", white() > 0.9f)
        tap("Connect a computer", wait = 900); assertTrue(hears("Sharing & access"))
        back(900)
        recreate(); turn(500)
        assertTrue("no film the second time: ${white()}", white() > 0.9f)
        end()
    }

    @Test @Config(sdk = [33]) fun `the touch that ends it presses nothing`() = with(Phone(fresh = true, film = true)) {
        turn(300)
        val now = SystemClock.uptimeMillis()
        val low = activity.window.decorView.height * 0.88f
        for (what in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(now, now, what, 500f, low, 0).let { activity.dispatchTouchEvent(it); it.recycle() }
        turn(1_500)
        assertEquals("still the first page", null, workspace.front)
        assertTrue(white() > 0.9f)
        end()
    }

    @Test @Config(sdk = [34]) fun `with animations off its last picture is there at once`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        with(Phone(fresh = true, film = true)) {
            turn(100)
            assertTrue("${white()}", white() > 0.9f)
            end()
        }
    }

    @Test @Config(sdk = [35]) fun `it can be seen again, and its button closes it`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home") { on("Home") }
            workspace.fromOutside.open(Route.Film)
            until("its page is open") { workspace.front == Route.Film && workspace.main.layers.singleOrNull()?.progress?.value == 1f }
            assertTrue("it runs: ${white()}", white() < 0.2f)
            assertFalse(hears(activity.getString(R.string.first_welcome_about)))
            touch(); turn(1_500)
            assertTrue("${white()}", white() > 0.9f)
            tap("Close", wait = 900)
            assertEquals(null, workspace.front)
            end()
        }
    }

    @Test @Config(sdk = [31]) fun `whoever comes with a link is not shown a film behind the page it opens`() =
        with(Phone("vitacode://connections?pairingUrl=${android.net.Uri.encode("http://192.168.0.5:3773/pair#token=GOODCODE")}", fresh = true, film = true)) {
            until("the page with the address") { hears("192.168.0.5") }
            turn(1_500)
            back(900)
            assertEquals(null, workspace.front)
            assertTrue("the first page is there: ${white()}", white() > 0.9f)
            end()
        }

    @Test fun `time decides and not the count of frames`() {
        fun after(frame: Float, seconds: Float): List<Float> {
            val clock = FilmClock(plays = true)
            repeat((seconds / frame + 0.5f).toInt()) { clock.go(frame) }
            return FilmMoment().also { clock.lay(it) }.all()
        }
        for (second in 1..10) after(1 / 128f, second.toFloat()).zip(after(1 / 16f, second.toFloat())).forEach { (fine, coarse) -> assertEquals("second $second", fine, coarse, 0.001f) }
        val felt = ArrayList<Float>()
        FilmClock(plays = true).run { while (!over) go(0.2f) { felt += it } }
        assertEquals("two moments for the hand, each once", listOf(Film.Loosens, Film.Arrives), felt)
    }

    @Test fun `nothing in it jumps, and a touch at any moment leads on without a cut`() {
        val moment = FilmMoment()
        var before = listOf<Float>()
        for (frame in 0..1_200) {
            Film.at(frame / 120f, moment)
            val now = moment.all()
            if (before.isNotEmpty()) now.zip(before).forEachIndexed { at, (new, old) -> assertTrue("number $at at ${frame / 120f}: $old, $new", kotlin.math.abs(new - old) < if (at == 9 || at == 1) 0.16f else 0.09f) }
            before = now
        }
        val end = FilmMoment().also { Film.at(Film.Ends, it) }.all()
        for (at in listOf(0.4f, 2f, 4.6f, 5.8f, 7.6f, 8.9f)) {
            val clock = FilmClock(plays = true).apply { put(at) }
            val here = FilmMoment().also { clock.lay(it) }.all()
            clock.skip(); clock.go(1 / 120f)
            FilmMoment().also { clock.lay(it) }.all().zip(here).forEach { (new, old) -> assertEquals("touched at $at", old, new, 0.03f) }
            repeat(100) { clock.go(1 / 120f) }
            assertTrue(clock.over)
            // The wave alone goes on from where it is.
            FilmMoment().also { clock.lay(it) }.all().zip(end).forEachIndexed { n, (new, last) -> if (n != 9) assertEquals("touched at $at, number $n", last, new, 0.001f) }
        }
    }

    /** The lines of code end as threads of the real wave. How `Ribbon` makes a line of its numbers is written twice, so a change there has to show here. */
    @Test fun `the threads run where the wave has them`() {
        val wide = 1_000
        val tall = 700
        val threads = WaveThreads()
        val stage = StrandStage().apply { width = wide.toFloat(); height = tall.toFloat(); dp = 2.6f; crest = Color.White }
        fun pose(moment: Float) = WavePose().apply {
            begin(moment.toDouble()); lift = 0.9f; dust = 0f
            for (i in dyes.indices) dyes[i] = 1f
        }
        fun picture(moment: Float): Bitmap {
            val pose = pose(moment)
            return Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888).also { Ribbon().draw(Canvas(it), pose, stage) }
        }
        fun light(of: Bitmap, x: Int, y: Int) = if (y in 0 until tall) android.graphics.Color.alpha(of.getPixel(x, y)) else 0
        for (moment in listOf(12f, 31.4f, 46f)) {
            val of = picture(moment)
            threads.lay(pose(moment), stage)
            var on = 0f
            var beside = 0f
            for (thread in 0 until WaveThreads.Many) for (x in 200..800 step 25) {
                threads.take(thread)
                threads.find(x / (wide - 1f))
                if (threads.front < 0.6f) continue
                val y = threads.y.toInt()
                on += (-1..1).maxOf { light(of, x, y + it) }
                beside += (light(of, x, y - 9) + light(of, x, y + 9)) / 2f
            }
            assertTrue("at $moment the threads are brighter than what lies beside them: $on, $beside", on > beside * 1.25f)
        }
    }

    @Test @Config(sdk = [31]) fun `somebody who is past it never sees it`() = with(Phone(film = true)) {
        turn(400)
        assertFalse("the first start is over, so nothing is welcomed", hears(activity.getString(R.string.first_welcome_about)))
        end()
    }
}

package dev.mako.vita.code.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.strand.LiveLight
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.strand.lightOf
import dev.mako.vita.code.ui.strand.polish
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveLook
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The light that comes out of the button while Send is held, and what may color it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h260dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoldLightTest {
    private fun contrast(a: Color, b: Color): Float = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    private fun moment(charge: Float = 0f, glow: Float = 0f, time: Float = 0f, gather: Float = 0f, still: Boolean = false) = EdgeMoment().apply { set(500f, charge, glow, time, gather, 1f, still) }
    private fun EdgeMoment.width(way: Float): Float { at(way); return width }
    private fun EdgeMoment.bright(way: Float): Float { at(way); return bright }

    @Test
    fun `the edge is thick at the button and thin on the far side`() {
        val half = moment(charge = 0.5f)
        val full = moment(charge = 1f)
        assertTrue("half: ${half.width(0f)}", half.width(0f) in 3f..5f)
        assertTrue("full: ${full.width(0f)}", full.width(0f) in 5f..6.5f)
        for (held in listOf(half, full)) assertEquals("nothing on the far side", 0f, held.bright(1f), 0f)
        assertTrue("the fuller it is the further it reaches", full.bright(0.2f) > 0.3f && half.bright(0.2f) < 0.05f)
        for (time in 100..400) moment(glow = 1f, time = time / 100f).let { works ->
            assertTrue("at $time: ${works.width(0f)} and ${works.width(1f)}", works.width(0f) > 2f * works.width(1f) && works.width(1f) in 0.6f..1.6f)
            assertTrue("it is seen all the way round", works.bright(1f) > 0.1f)
        }
        // Without motion it is thicker at the button all the same, and nothing of it changes.
        val still = moment(glow = 1f, time = 0f, still = true)
        assertTrue(still.width(0f) > 2f * still.width(1f) && still.bright(1f) > 0.1f)
        assertEquals(still.width(0.1f), moment(glow = 1f, time = 3f, still = true).width(0.1f), 0f)
    }

    @Test
    fun `it shoots round the box in about 600 ms, and goes back at the end`() {
        fun reaches(time: Float, gather: Float = 0f, least: Float = 0.2f) = moment(glow = 1f, time = time, gather = gather).let { now -> (100 downTo 0).first { now.bright(it / 100f) > least || it == 0 } }
        val out = (0..62 step 2).map { reaches(it / 100f) }
        assertTrue("$out", out.zipWithNext().all { (a, b) -> b >= a - 2 } && out.first() < 45 && out.last() == 100)
        val back = (0..70 step 2).map { reaches(3f, it / 100f, least = 0.1f) }
        assertTrue("$back", back.last() < 25 && back.zipWithNext().all { (a, b) -> b <= a + 2 })
        assertEquals("it is in the button", 0f, moment(glow = 1f, time = 3f, gather = 1f).bright(0f), 0f)
    }

    private class Box(rtl: Boolean = false, dark: Boolean = true, still: Boolean = false, words: String = "make it fast pls") {
        val state = PolishState { words }
        val room = Showroom(still) { CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) { Stand(dark) { PolishBox(TextFieldState(words), state, Modifier.padding(24.dp)) } } }

        fun pixels(): IntArray = room.picture().let { seen: Bitmap -> IntArray(seen.width * seen.height).also { seen.getPixels(it, 0, seen.width, 0, 0, seen.width, seen.height) } }
        fun hold(share: Float) { room.scope.launch { state.charge.snapTo(share) }; room.frames(2) }
    }

    private fun light(now: IntArray, rest: IntArray, where: (Int) -> Boolean = { true }): Long = now.indices.sumOf { if (now[it] == rest[it] || !where(it)) 0L else (abs((now[it] shr 8 and 255) - (rest[it] shr 8 and 255))).toLong() }

    @Test
    fun `at rest nothing is drawn and no frame is asked for, and let go early it flows back`() {
        val box = Box()
        val rest = box.pixels()
        box.room.frames(2)
        assertFalse("at rest", box.room.asks || box.state.shines)
        val press = box.room.scope.launch { box.state.fill(60, 520) }
        box.room.millis(400)
        press.cancel()
        val held = box.state.charge.value
        assertTrue("$held", held in 0.6f..0.85f)
        val way = arrayListOf(light(box.pixels(), rest))
        box.room.scope.launch { box.state.empty() }
        val dust = arrayListOf(box.state.drawn)
        repeat(60) { box.room.frames(2); way += light(box.pixels(), rest); dust += box.state.drawn }
        assertTrue("it only gets less: $way", way.first() > 10_000 && way.zipWithNext().all { (a, b) -> b <= a * 1.02 + 200 })
        assertTrue("no leap: $way", way.zipWithNext().all { (a, b) -> a - b < way.first() * 0.3 })
        assertTrue("the dust goes on to the button", dust.dropLastWhile { it == 0f }.zipWithNext().all { (a, b) -> b >= a })
        assertTrue("as it was before", box.pixels().contentEquals(rest))
        assertFalse(box.room.asks || box.state.shines)
        box.room.end()
    }

    @Test
    fun `the light is where the button is, also on the left`() {
        for (rtl in listOf(false, true)) {
            val box = Box(rtl)
            val rest = box.pixels()
            box.hold(1f)
            val wide = box.room.picture().width
            val now = box.pixels()
            val left = light(now, rest) { it % wide < wide / 3 }
            val right = light(now, rest) { it % wide > wide * 2 / 3 }
            assertTrue("rtl $rtl: $left and $right", if (rtl) left > 3 * right else right > 3 * left)
            box.room.end()
        }
    }

    @Test
    fun `without motion the edge stands still and no frame is asked for`() {
        val box = Box(still = true)
        val rest = box.pixels()
        box.state.start(); box.room.frames(3)
        val works = box.pixels()
        assertTrue(light(works, rest) > 5_000)
        box.room.millis(300)
        assertTrue("nothing moves", works.contentEquals(box.pixels()))
        assertFalse(box.room.asks)
        box.state.stop(); box.room.frames(3)
        assertTrue(box.pixels().contentEquals(rest))
        box.room.end()
    }

    @Test
    fun `every word can be read on the flooded box`() {
        val context = RuntimeEnvironment.getApplication()
        for (tint in Tint.entries) for (dark in listOf(true, false)) for (set in WaveSet.entries) {
            val colors = vitaColors(context, tint, dark)
            val paints = PolishColors(colors, lightOf(waveLook(context, WaveChoice(set), dark).colors, dark), colors.sheet)
            val most = androidx.compose.ui.graphics.lerp(colors.sheet, paints.body, 0.28f)
            for (word in with(paints.words) { listOf(start, body, end, crest) } + paints.rest + colors.ink) assertTrue("$set on $tint, dark $dark: ${contrast(word, most)}", contrast(word, most) >= 4.5f)
        }
        // And the box is never flooded more than that. What is measured lies where the words are, which are left out here.
        for (dark in listOf(true, false)) {
            val box = Box(dark = dark, words = "")
            val wide = box.room.picture().width
            var paints: PolishColors? = null
            Showroom { Stand(dark) { paints = PolishColors(Vita.colors, Vita.polish, Vita.colors.raised) } }.end()
            fun check(moment: String) {
                val seen = box.pixels()
                val row = seen.size / wide
                val ground = ArrayList<Color>()
                for (y in 0 until row step 3) for (x in 0 until wide step 3) if (x in wide / 8..wide * 7 / 8 && y in row * 17 / 100..row * 25 / 100) ground += Color(seen[y * wide + x])
                // Up to an eighth of it may be grains of dust.
                val worst = ground.map { minOf(contrast(it, paints!!.rest), contrast(it, paints!!.words.start), contrast(it, paints!!.words.body)) }.sorted()[ground.size / 8]
                assertTrue("dark $dark, $moment: $worst", worst >= 4.5f)
            }
            box.hold(1f); check("full")
            box.state.start(); box.room.scope.launch { box.state.empty() }
            repeat(40) { box.room.frames(2); check("${it * 2} frames after") }
            box.room.end()
        }
    }

    @Test
    fun `its colors are the wave's until somebody chooses others, and those change nothing else`() {
        val prefs = Prefs(File.createTempFile("polish", ".json"), CoroutineScope(Dispatchers.Unconfined))
        var polish: LiveLight? = null
        var light: LiveLight? = null
        var wave: WaveLook? = null
        val room = Showroom { VitaTheme(prefs) { polish = Vita.polish; light = Vita.light; wave = Vita.wave } }
        fun set(waves: WaveSettings) { prefs[WavePrefs.waves] = waves; room.frames(4) }
        assertEquals(light, polish)
        for (waves in listOf(WaveSettings(WaveChoice(WaveSet.Gold)), WaveSettings(byDay = true), WaveSettings(apart = true, places = mapOf(WavePlace.Home to WaveChoice(WaveSet.Rose))))) {
            val before = light
            set(waves)
            assertEquals("like the wave", light, polish)
            assertNotEquals("$waves", before, light)
        }
        for (waves in listOf(WaveSettings(WaveChoice(WaveSet.Gold)), WaveSettings(byDay = true))) {
            set(waves)
            val shines = light
            val looks = wave
            set(waves.copy(polishApart = true, polish = WaveChoice(WaveSet.Dusk)))
            assertNotEquals(light, polish)
            assertEquals("what works and waits", shines, light)
            assertEquals("the wave", looks, wave)
            val own = polish
            set(waves.copy(all = WaveChoice(WaveSet.Moss), byDay = false, polishApart = true, polish = WaveChoice(WaveSet.Dusk)))
            assertEquals("another wave is not its concern", own, polish)
            set(waves.copy(polish = WaveChoice(WaveSet.Dusk)))
            assertEquals(light, polish)
        }
        room.end()
    }
}

package dev.mako.vita.code.ui

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.UsualSaturation
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.vitaColors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SaturationTest {
    private fun look(tint: Tint, dark: Boolean, share: Float) = vitaColors(RuntimeEnvironment.getApplication(), tint, dark, share)
    private fun VitaColors.grays() = listOf(ground, raised, lifted, line, muted, faint, sheet)
    private fun chroma(color: Color) = color.convert(ColorSpaces.Oklab).let { (_, a, b) -> hypot(a, b) }
    private fun contrast(a: Color, b: Color): Float = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
    private val looks = Tint.entries.flatMap { listOf(it to true, it to false) }

    @Test fun usualIsTheLookAsItWasDrawn() = looks.forEach { (tint, dark) ->
        assertEquals("$tint", vitaColors(RuntimeEnvironment.getApplication(), tint, dark).grays().map { it.toArgb() }, look(tint, dark, UsualSaturation).grays().map { it.toArgb() })
    }

    @Test fun noneIsNeutralAndMoreIsNeverLess() = looks.forEach { (tint, dark) ->
        look(tint, dark, 0f).grays().forEach { assertTrue("$tint $dark ${chroma(it)}", chroma(it) < 0.003f) }
        val steps = (0..20).map { look(tint, dark, it / 20f) }
        for (at in 1..20) steps[at].grays().zip(steps[at - 1].grays()).forEach { (now, before) -> assertTrue("$tint $dark at $at", chroma(now) >= chroma(before) - 0.003f) }
    }

    @Test fun wordsStayAsReadableAsTheyWereDrawn() = looks.forEach { (tint, dark) ->
        fun VitaColors.pairs() = listOf(ink to ground, ink to raised, muted to ground, muted to raised, muted to sheet, faint to raised, iris to raised, rose to raised, amber to raised, mint to raised, teal to raised).map { (words, under) -> contrast(words, under) }
        val usual = look(tint, dark, UsualSaturation).pairs()
        for (at in 0..20) look(tint, dark, at / 20f).pairs().forEachIndexed { pair, now -> assertTrue("$tint $dark at $at, pair $pair: $now, was ${usual[pair]}", now >= minOf(usual[pair] * 0.9f, 7f)) }
    }

    @Test fun aSchemeDoesNotTurnToAnotherColorOnTheWay() = listOf(Tint.Steel, Tint.Lagoon, Tint.Moss, Tint.Clay, Tint.Dusk).forEach { tint ->
        fun hue(share: Float) = look(tint, true, share).lifted.convert(ColorSpaces.Oklab).let { (_, a, b) -> Math.toDegrees(atan2(b, a).toDouble()) }
        val whole = hue(1f)
        for (at in 10..20) assertTrue("$tint at $at: ${hue(at / 20f)} and $whole", abs((hue(at / 20f) - whole + 540) % 360 - 180) < 25)
    }

    @Test fun anthraciteIsGrayHoweverMuchColorThereIs() = listOf(true, false).forEach { dark ->
        for (at in 0..20) look(Tint.Anthracite, dark, at / 20f).let { colors -> (colors.grays() + colors.ink + colors.onAccent).forEach { gray -> assertTrue("$dark at $at: $gray", gray.toArgb().let { (it shr 16 and 255) == (it shr 8 and 255) && (it and 255) == (it shr 8 and 255) }) } }
        fun strength(share: Float) = look(Tint.Anthracite, dark, share).let { listOf(it.iris, it.teal, it.mint, it.rose, it.amber) }.map(::chroma).average()
        assertTrue("colors that mean something grow", strength(0f) < strength(UsualSaturation) && strength(UsualSaturation) < strength(1f))
    }

    @Test fun theQuietestWordsCanBeReadInEveryLook() = looks.forEach { (tint, dark) ->
        for (at in 0..20) {
            val colors = look(tint, dark, at / 20f)
            fun worst(color: Color) = minOf(contrast(color, colors.ground), contrast(color, colors.raised))
            assertTrue("$tint $dark at $at: ${worst(colors.faint)}", worst(colors.faint) >= 4.5f)
            assertTrue("$tint $dark at $at: a step to muted", worst(colors.muted) >= worst(colors.faint) * 1.4f)
        }
        fun plain(dark: Boolean) = look(Tint.Anthracite, dark, UsualSaturation).faint.toArgb() and 0xFFFFFF
        assertEquals("the least that works, neutral", listOf(0x8B8B8B, 0x707070), listOf(plain(true), plain(false)))
    }

    @Test fun whatWasSavedAsSilverIsAnthracite() = assertEquals(Tint.Anthracite, kotlinx.serialization.json.Json.decodeFromString<Tint>("\"silver\""))
}

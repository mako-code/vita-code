package dev.mako.vita.code.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.util.lerp
import kotlin.math.hypot

/** The share of color with which every scheme was drawn. */
const val UsualSaturation = 0.25f

/** The most color each gray may carry, as chroma in Oklab, and how much darker white has to be to carry any. */
private class Most(val ground: Float, val raised: Float, val lifted: Float, val line: Float, val muted: Float, val faint: Float, val shade: Float)

private val AtNight = Most(ground = 0.030f, raised = 0.038f, lifted = 0.048f, line = 0.056f, muted = 0.045f, faint = 0.055f, shade = 0f)
private val ByDay = Most(ground = 0.012f, raised = 0.020f, lifted = 0.030f, line = 0.040f, muted = 0.050f, faint = 0.050f, shade = 0.016f)

/**
 * The same look with more or less color in it, from 0, where all grays are neutral, to 1. Every gray keeps its
 * lightness, so words stay as readable as they were. The color goes toward [hue], or stays with that of the look itself.
 * In a [plain] look the grays have none, whatever [share] says. There it is the colors that mean something which grow.
 */
internal fun VitaColors.saturated(share: Float, hue: Color?, plain: Boolean = false): VitaColors {
    if (share == UsualSaturation) return this
    val less = (share / UsualSaturation).coerceIn(0f, 1f)
    val more = ((share - UsualSaturation) / (1 - UsualSaturation)).coerceIn(0f, 1f)
    val most = if (dark) AtNight else ByDay
    val (_, hueA, hueB) = (hue ?: lifted).convert(ColorSpaces.Oklab)
    val strength = hypot(hueA, hueB).coerceAtLeast(0.0001f)
    // Words go down with the ground they stand on.
    val darker = if (plain) 0f else most.shade * more

    fun gray(color: Color, most: Float): Color {
        if (plain) return color
        val (light, a, b) = color.convert(ColorSpaces.Oklab)
        val chroma = maxOf(most, hypot(a, b))
        return oklab(light - darker, lerp(a * less, hueA / strength * chroma, more), lerp(b * less, hueB / strength * chroma, more))
    }

    // What means something never turns gray.
    val vivid = if (plain) 0.55f + 0.45f * less + 0.4f * more else 0.8f + 0.2f * less + 0.18f * more
    fun meaning(color: Color): Color {
        val (light, a, b) = color.convert(ColorSpaces.Oklab)
        val turned = oklab(light - darker, a * vivid, b * vivid)
        return if (plain) turned.asBrightAs(color) else turned
    }

    return VitaColors(
        dark = dark,
        ground = gray(ground, most.ground), raised = gray(raised, most.raised), lifted = gray(lifted, most.lifted), line = gray(line, most.line),
        ink = ink, muted = gray(muted, most.muted), faint = gray(faint, most.faint),
        accent = accent, onAccent = onAccent,
        amber = meaning(amber), iris = meaning(iris), mint = meaning(mint), rose = meaning(rose), violet = meaning(violet), silver = meaning(silver), teal = meaning(teal),
    )
}

/** More color makes the same lightness darker on a screen, so it is made up for until words in it read as well as before. */
private fun Color.asBrightAs(other: Color): Color {
    val (light, a, b) = convert(ColorSpaces.Oklab)
    val wanted = other.luminance()
    var low = light - 0.1f
    var high = light + 0.1f
    repeat(12) { ((low + high) / 2).let { if (oklab(it, a, b).luminance() < wanted) low = it else high = it } }
    return oklab(high, a, b)
}

/** What words need to be read, and how much stronger than `faint` `muted` has to be for the two to be told apart. */
private const val Readable = 4.5f
private const val Apart = 1.45f

/** The same look with the quietest `faint` that can be read on [VitaColors.ground] and [VitaColors.raised], and `muted` a step above it. */
internal fun VitaColors.readable(): VitaColors {
    fun Color.on(under: Color) = (maxOf(luminance(), under.luminance()) + 0.05f) / (minOf(luminance(), under.luminance()) + 0.05f)

    /** As little lighter or darker as it takes, in the same color. */
    fun Color.until(share: Float): Color {
        val (light, a, b) = convert(ColorSpaces.Oklab)
        return generateSequence(0) { it + 1 }.map { if (it == 0) this else oklab(light + it * if (dark) 0.001f else -0.001f, a, b) }.first { minOf(it.on(ground), it.on(raised)) >= share }
    }
    val words = faint.until(Readable)
    return VitaColors(
        dark, ground, raised, lifted, line, ink, muted.until(minOf(words.on(ground), words.on(raised)) * Apart), words,
        accent, onAccent, amber, iris, mint, rose, violet, silver, teal, sheet,
    )
}

private fun oklab(light: Float, a: Float, b: Float) = Color(light, a, b, 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)

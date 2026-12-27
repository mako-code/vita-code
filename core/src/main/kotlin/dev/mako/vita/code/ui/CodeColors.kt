package dev.mako.vita.code.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.CodeToken

fun contrastOf(a: Color, b: Color): Float {
    val high = maxOf(a.luminance(), b.luminance())
    val low = minOf(a.luminance(), b.luminance())
    return (high + 0.05f) / (low + 0.05f)
}

/** Small text needs this much to be read by most people. */
const val ReadableContrast = 4.5f

/** This color, moved toward [ink] only as far as it takes to be read on each of [grounds]. */
fun Color.readableOn(ink: Color, grounds: List<Color>): Color {
    for (step in 0..20) {
        val color = lerp(this, ink, step / 20f)
        if (grounds.all { contrastOf(color, it) >= ReadableContrast }) return color
    }
    return ink
}

/** The colors of code on [ground], each of them readable there and on the lines and words a change tints. */
@Immutable
class CodeColors(private val colors: VitaColors, val ground: Color) {
    private val strength = if (colors.dark) 1f else 0.8f
    val addedLine: Color = colors.mint.copy(alpha = 0.10f * strength).compositeOver(ground)
    val removedLine: Color = colors.rose.copy(alpha = 0.11f * strength).compositeOver(ground)

    /** Lies on top of the line, so it is given as it is laid over it. */
    val addedWord: Color = colors.mint.copy(alpha = 0.20f * strength)
    val removedWord: Color = colors.rose.copy(alpha = 0.22f * strength)
    private val grounds = listOf(ground, addedLine, removedLine, addedWord.compositeOver(addedLine), removedWord.compositeOver(removedLine))

    private fun read(color: Color) = color.readableOn(colors.ink, grounds)
    val ink: Color = colors.ink
    val quiet: Color = colors.muted.readableOn(colors.ink, listOf(ground, addedLine, removedLine))
    val comment: Color = read(colors.muted)
    val number: Color = colors.faint.readableOn(colors.ink, listOf(ground, addedLine, removedLine))
    val violet: Color = read(colors.violet)
    val iris: Color = read(colors.iris)
    val mint: Color = read(colors.mint)
    val amber: Color = read(colors.amber)
    val rose: Color = read(colors.rose)

    fun of(token: CodeToken): Color = when (token) {
        CodeToken.Keyword, CodeToken.Tag -> violet
        CodeToken.Type, CodeToken.Attribute -> iris
        CodeToken.Function -> ink
        CodeToken.Text, CodeToken.Added -> mint
        CodeToken.Number -> amber
        CodeToken.Comment, CodeToken.Meta -> comment
        CodeToken.Removed -> rose
    }

    companion object {
        @Volatile private var last: Pair<VitaColors, CodeColors>? = null

        /** For code on a card, as everywhere in the chat. */
        fun onCard(colors: VitaColors): CodeColors = last?.takeIf { it.first === colors }?.second ?: CodeColors(colors, colors.raised).also { last = colors to it }
    }
}

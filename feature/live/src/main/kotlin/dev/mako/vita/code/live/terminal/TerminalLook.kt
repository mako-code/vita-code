package dev.mako.vita.code.live.terminal

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.theme.CodeFont
import dev.mako.vita.code.ui.theme.VitaColors
import androidx.compose.ui.graphics.toArgb

private val Night = listOf(
    0xFF2A2A2E, 0xFFFF7B72, 0xFF6BCB98, 0xFFF2B457, 0xFF7DB4FF, 0xFFBFA2FF, 0xFF6CCFD8, 0xFFC9C9CE,
    0xFF77777E, 0xFFFF9A92, 0xFF8FE0B3, 0xFFFFCB80, 0xFFA3CBFF, 0xFFD3BFFF, 0xFF96E3EA, 0xFFF5F5F7,
).map { it.toInt() }

/** Programs print plain text in "white", so on a white ground it has to be a gray one can read. */
private val Day = listOf(
    0xFF0D0D0E, 0xFFCB3329, 0xFF16804F, 0xFF8F5600, 0xFF1F6FDB, 0xFF7446D8, 0xFF0F7886, 0xFF66666C,
    0xFF74747A, 0xFFD63F34, 0xFF1A8C57, 0xFF9C5D00, 0xFF2C7AE4, 0xFF8453E2, 0xFF128494, 0xFF3A3A3E,
).map { it.toInt() }

internal fun terminalColors(colors: VitaColors) = TerminalColors(
    foreground = colors.ink.toArgb(), background = colors.ground.toArgb(), cursor = colors.ink.toArgb(),
    palette = if (colors.dark) Night else Day, dark = colors.dark,
)

/** The code font of the settings, with the phone's own fonts behind it for letters it lacks. */
internal fun terminalFont(resources: Resources, font: CodeFont, meslo: Typeface? = null): TerminalFont = when (font) {
    CodeFont.System -> TerminalFont(Typeface.MONOSPACE, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD))
    CodeFont.GeistMono -> TerminalFont(typeface(resources, R.font.geist_mono, 400), typeface(resources, R.font.geist_mono, 700))
    CodeFont.Meslo -> TerminalFont(meslo ?: Typeface.MONOSPACE, null)
}

private fun typeface(resources: Resources, id: Int, weight: Int?): Typeface {
    val font = Font.Builder(resources, id)
    if (weight != null) font.setWeight(weight).setFontVariationSettings("'wght' $weight")
    return Typeface.CustomFallbackBuilder(FontFamily.Builder(font.build()).build()).setSystemFallback("monospace").build()
}

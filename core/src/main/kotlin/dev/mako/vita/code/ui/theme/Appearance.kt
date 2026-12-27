package dev.mako.vita.code.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode {
    @SerialName("system") System,
    @SerialName("light") Light,
    @SerialName("dark") Dark,
}

/** The faint warmth or coolness of the app's grays. The wave has colors of its own. */
@Serializable
enum class Tint {
    /** Plain gray, however much color there is. It took the place of the one that was the first before, and its name in what is saved. */
    @SerialName("silver") Anthracite,

    /** Gray with a little blue. */
    @SerialName("steel") Steel,
    @SerialName("lagoon") Lagoon,
    @SerialName("moss") Moss,
    @SerialName("clay") Clay,
    @SerialName("dusk") Dusk,

    /** Follows the colors Android takes from the wallpaper. */
    @SerialName("wallpaper") Wallpaper,
}

@Serializable
enum class TextFont {
    @SerialName("geist") Geist,
    @SerialName("system") System,
}

@Serializable
enum class CodeFont {
    @SerialName("geist-mono") GeistMono,

    /** Has the symbols that prompts and file listings use. */
    @SerialName("meslo") Meslo,
    @SerialName("system") System,
}

/** How the app looks on this device. */
object AppearancePrefs {
    const val DefaultTextSize = 16f

    /** All of these are in half points. */
    val TextSizes = 22..44
    val CodeSizes = 16..36
    val TerminalSizes = 12..28

    internal fun Float.within(sizes: IntRange) = coerceIn(sizes.first / 2f, sizes.last / 2f)

    val mode = pref("themeMode", ThemeMode.System)
    val lightTint = pref("lightTint", Tint.Anthracite)
    val darkTint = pref("darkTint", Tint.Anthracite)

    /** How much color is in the grays, in percent. */
    val saturation = pref("saturation", (UsualSaturation * 100).toInt())
    val textSize = pref("baseFontSize", DefaultTextSize)
    val textFont = pref("textFont", TextFont.Geist)
    val codeFont = pref("codeFont", CodeFont.GeistMono)

    /** Null follows the text size. */
    val codeSize = pref<Float?>("codeFontSize", null)

    /** Null follows the text size. In points. */
    val terminalSize = pref<Float?>("terminalFontSize", null)
    val codeWordBreak = pref("codeWordBreak", false)
}

/** The appearance settings with every "follow" resolved to a value. Read it as `Vita.appearance`. */
@Immutable
data class Appearance(
    val textSize: Float = AppearancePrefs.DefaultTextSize,
    val textFont: TextFont = TextFont.Geist,
    val codeFont: CodeFont = CodeFont.GeistMono,
    val customCodeSize: Float? = null,
    val customTerminalSize: Float? = null,
    /** Long lines of code and diffs wrap instead of scrolling sideways. */
    val codeWordBreak: Boolean = false,
) {
    val scale: Float get() = textSize / AppearancePrefs.DefaultTextSize

    /** Code, in sp. */
    val codeSize: Float get() = customCodeSize ?: with(AppearancePrefs) { (13f * scale).within(CodeSizes) }

    /** The terminal, in sp, in steps of a half. */
    val terminalSize: Float get() = customTerminalSize ?: with(AppearancePrefs) { ((10.5f * scale * 2).roundToInt() / 2f).within(TerminalSizes) }
}

@Composable
fun rememberAppearance(prefs: Prefs): Appearance {
    val textSize by prefs.state(AppearancePrefs.textSize)
    val textFont by prefs.state(AppearancePrefs.textFont)
    val codeFont by prefs.state(AppearancePrefs.codeFont)
    val codeSize by prefs.state(AppearancePrefs.codeSize)
    val terminalSize by prefs.state(AppearancePrefs.terminalSize)
    val wordBreak by prefs.state(AppearancePrefs.codeWordBreak)
    return remember(textSize, textFont, codeFont, codeSize, terminalSize, wordBreak) {
        with(AppearancePrefs) { Appearance(textSize.within(TextSizes), textFont, codeFont, codeSize?.within(CodeSizes), terminalSize?.within(TerminalSizes), wordBreak) }
    }
}

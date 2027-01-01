package dev.mako.vita.code.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.mako.vita.code.ui.OwnFeedback
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.Prefs

/** Graphite, white and the grays between them, never pure black. Color appears only where it carries a meaning. */
@Immutable
class VitaColors(
    val dark: Boolean,
    val ground: Color,
    val raised: Color,
    val lifted: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val faint: Color,
    /** The main action on a screen: the ground's opposite. */
    val accent: Color,
    val onAccent: Color,
    val amber: Color,
    val iris: Color,
    val mint: Color,
    val rose: Color,
    val violet: Color,
    /** A quiet blue for the last line of a chart. */
    val silver: Color,
    /** Waits for the user. Amber is only for warnings. */
    val teal: Color = if (dark) Color(0xFF3BCFC9) else Color(0xFF08838A),
    /** What floats: the bar, menus and sheets. In every look it stands between [raised] and [lifted]. */
    val sheet: Color = lerp(raised, lifted, 0.25f),
) {
    /** What dims a page while something else lies over it. */
    val shade: Color get() = if (dark) Color.Black else Color(0xFF1B1724)
}

/** On a picture, a film or what a camera sees. That is looked at on black in every look of the app, and words on it are white. */
object OnPicture {
    val ground = Color.Black
    val ink = Color.White
    val muted = Color.White.copy(alpha = 0.7f)

    /** Lies between a picture and the words on it. */
    val veil = Color.Black.copy(alpha = 0.55f)
}

internal val Night = VitaColors(
    dark = true,
    ground = Color(0xFF181818), raised = Color(0xFF242424), lifted = Color(0xFF313131), line = Color(0xFF3E3E3E),
    ink = Color(0xFFF3F3F3), muted = Color(0xFFACACAC), faint = Color(0xFF7E7E7E),
    accent = Color(0xFFFFFFFF), onAccent = Color(0xFF181818),
    amber = Color(0xFFF2B457), iris = Color(0xFF7DB4FF), mint = Color(0xFF6BCB98), rose = Color(0xFFFF7B72),
    violet = Color(0xFFBFA2FF), silver = Color(0xFF7BA6CF),
)

internal val Day = VitaColors(
    dark = false,
    ground = Color(0xFFFFFFFF), raised = Color(0xFFF5F5F5), lifted = Color(0xFFEAEAEA), line = Color(0xFFDCDCDC),
    ink = Color(0xFF0D0D0D), muted = Color(0xFF676767), faint = Color(0xFF8F8F8F),
    accent = Color(0xFF0D0D0E), onAccent = Color(0xFFFFFFFF),
    amber = Color(0xFFA86200), iris = Color(0xFF1F6FDB), mint = Color(0xFF16804F), rose = Color(0xFFCB3329),
    violet = Color(0xFF7446D8), silver = Color(0xFF7D9FC2),
)

/** The same looks with a trace of blue in every gray. The other colors are laid over them. */
private val SteelNight = Night.grays(
    ground = Color(0xFF17181B), raised = Color(0xFF222428), lifted = Color(0xFF2F3137), line = Color(0xFF3B3E45),
    ink = Color(0xFFF2F3F5), muted = Color(0xFFA9ACB4), faint = Color(0xFF7B7E87),
)
private val SteelDay = Day.grays(
    ground = Color(0xFFFFFFFF), raised = Color(0xFFF5F5F6), lifted = Color(0xFFEAEAEC), line = Color(0xFFDCDCDF),
    ink = Color(0xFF0D0D0E), muted = Color(0xFF66666C), faint = Color(0xFF8E8E94),
)

private fun VitaColors.grays(ground: Color, raised: Color, lifted: Color, line: Color, ink: Color, muted: Color, faint: Color) = VitaColors(
    dark = dark, ground = ground, raised = raised, lifted = lifted, line = line, ink = ink, muted = muted, faint = faint,
    accent = if (dark) accent else ink, onAccent = if (dark) ground else onAccent, amber = amber, iris = iris, mint = mint, rose = rose, violet = violet, silver = silver,
)

/** Lets a little of [hue] into the grays, less in the ground than in what lies on it. */
private fun VitaColors.warmed(hue: Color) = VitaColors(
    dark = dark,
    ground = lerp(ground, hue, 0.018f), raised = lerp(raised, hue, 0.035f), lifted = lerp(lifted, hue, 0.05f), line = lerp(line, hue, 0.07f),
    ink = ink, muted = lerp(muted, hue, 0.08f), faint = lerp(faint, hue, 0.08f),
    accent = accent, onAccent = onAccent,
    amber = amber, iris = iris, mint = mint, rose = rose, violet = violet, silver = silver,
)

/** One scheme, and the color that grows in its grays. With none they stay gray, and only what has a color gets more of it. */
private class Scheme(val colors: VitaColors, val hue: Color?)

private fun warm(day: Color, night: Color) = Scheme(SteelDay.warmed(day), day) to Scheme(SteelNight.warmed(night), night)

/** Steel, which is what a gray with more color in it turns to. */
private val Steel = Color(0xFF6A8FB8)

private val Tints: Map<Tint, Pair<Scheme, Scheme>> = mapOf(
    Tint.Anthracite to (Scheme(Day, null) to Scheme(Night, null)),
    Tint.Steel to (Scheme(SteelDay, Steel) to Scheme(SteelNight, Steel)),
    Tint.Lagoon to warm(Color(0xFF2F8B92), Color(0xFF58B7BD)),
    Tint.Moss to warm(Color(0xFF5E8550), Color(0xFF86AF78)),
    Tint.Clay to warm(Color(0xFF9A6350), Color(0xFFC48C78)),
    Tint.Dusk to warm(Color(0xFF7D5C99), Color(0xFFA585C2)),
)

/** Meanings keep their own colors, so teal still means "needs you" on any wallpaper. */
private fun wallpaperColors(context: Context, dark: Boolean): VitaColors {
    fun of(id: Int) = Color(context.getColor(id))
    return if (dark) {
        VitaColors(
            dark = true,
            ground = lerp(of(android.R.color.system_neutral1_900), Color.Black, 0.1f), raised = lerp(of(android.R.color.system_neutral1_900), of(android.R.color.system_neutral1_800), 0.5f),
            lifted = of(android.R.color.system_neutral1_800), line = of(android.R.color.system_neutral1_700),
            ink = of(android.R.color.system_neutral1_50), muted = of(android.R.color.system_neutral2_300), faint = of(android.R.color.system_neutral2_500),
            accent = of(android.R.color.system_accent1_100), onAccent = of(android.R.color.system_accent1_900),
            amber = Night.amber, iris = Night.iris, mint = Night.mint, rose = Night.rose, violet = Night.violet,
            silver = Night.silver,
        )
    } else {
        VitaColors(
            dark = false,
            ground = of(android.R.color.system_neutral1_10), raised = lerp(of(android.R.color.system_neutral1_50), of(android.R.color.system_neutral1_100), 0.4f),
            lifted = of(android.R.color.system_neutral1_100), line = of(android.R.color.system_neutral1_200),
            ink = of(android.R.color.system_neutral1_900), muted = of(android.R.color.system_neutral2_600), faint = of(android.R.color.system_neutral2_500),
            accent = of(android.R.color.system_accent1_700), onAccent = of(android.R.color.system_accent1_0),
            amber = Day.amber, iris = Day.iris, mint = Day.mint, rose = Day.rose, violet = Day.violet,
            silver = Day.silver,
        )
    }
}

/** The colors of one tint with so much color in it, also for showing it before it is chosen. */
fun vitaColors(context: Context, tint: Tint, dark: Boolean, saturation: Float = UsualSaturation): VitaColors {
    val scheme = Tints[tint]?.let { (day, night) -> if (dark) night else day }
    return (scheme?.colors ?: wallpaperColors(context, dark)).saturated(saturation, scheme?.hue, plain = scheme != null && scheme.hue == null).readable()
}

@OptIn(ExperimentalTextApi::class)
private fun variable(resource: Int, weight: Int) =
    Font(resource, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val BodyFont = FontFamily(variable(R.font.geist, 400), variable(R.font.geist, 500), variable(R.font.geist, 600))
val MonoFont = FontFamily(variable(R.font.geist_mono, 400), variable(R.font.geist_mono, 600))

val TextFont.family: FontFamily
    get() = when (this) {
        TextFont.Geist -> BodyFont
        TextFont.System -> FontFamily.SansSerif
    }

private fun CodeFont.family(meslo: android.graphics.Typeface?): FontFamily = when (this) {
    CodeFont.GeistMono -> MonoFont
    CodeFont.Meslo -> if (meslo == null) FontFamily.Monospace else FontFamily(meslo)
    CodeFont.System -> FontFamily.Monospace
}

/** Every text style, at the size and in the fonts the user chose. */
@Immutable
class VitaType(look: Appearance = Appearance(), val meslo: android.graphics.Typeface? = null) {
    private val family = look.textFont.family
    private val scale = look.scale
    private val tightens = look.textFont == TextFont.Geist

    private fun text(size: Double, line: Int, weight: Int = 400, tracking: Double = 0.0) = TextStyle(
        fontFamily = family, fontWeight = FontWeight(weight), fontSize = (size * scale).sp, lineHeight = (line * scale).sp,
        letterSpacing = (if (tightens) tracking * scale else 0.0).sp,
    )

    val headline = text(31.0, 37, 500, -0.9)
    val title = text(18.0, 24, 600, -0.25)
    val row = text(16.0, 22, 500, -0.1)
    val body = text(16.0, 25)
    val small = text(13.5, 18)
    val label = text(14.5, 19, 500)

    /** What stands across from a name. */
    val value = text(15.0, 20).copy(fontFeatureSettings = "tnum")

    /** The word under an icon, and the name of a fact. */
    val tiny = text(13.0, 16, 500, -0.05)

    /** What a new thread is asked to do, while it is written. */
    val ask = text(20.0, 28, 400, -0.3)

    /** The one number a page is about, and the unit beside it. */
    val figure = text(74.0, 78, 500, -4.2)
    val unit = text(24.0, 30, 500, -0.6)
    val code = TextStyle(
        fontFamily = look.codeFont.family(meslo), fontWeight = FontWeight(400), fontSize = look.codeSize.sp, lineHeight = (look.codeSize * 20 / 13).sp,
    )
}

internal val LocalColors = staticCompositionLocalOf { Night }
private val LocalType = staticCompositionLocalOf { VitaType() }
private val LocalAppearance = staticCompositionLocalOf { Appearance() }

/** Null while nobody has chosen one, as in a preview. */
private val LocalWave = staticCompositionLocalOf<WaveLook?> { null }

/** Null while polishing shines like the wave. */
private val LocalPolish = staticCompositionLocalOf<WaveColors?> { null }

object Vita {
    val colors: VitaColors @Composable get() = LocalColors.current
    val type: VitaType @Composable get() = LocalType.current
    val appearance: Appearance @Composable get() = LocalAppearance.current

    /** The wave, whose colors are its own. */
    val wave: WaveLook @Composable get() = LocalWave.current ?: if (LocalColors.current.dark) DefaultWave else DefaultInk

    /** The colors that polishing has for itself, or null where it shines like the wave. */
    val polishColors: WaveColors? @Composable get() = LocalPolish.current
}

/** The app's theme, following the device settings in [prefs] as they change. */
@Composable
fun VitaTheme(prefs: Prefs, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val mode by prefs.state(AppearancePrefs.mode)
    val lightTint by prefs.state(AppearancePrefs.lightTint)
    val darkTint by prefs.state(AppearancePrefs.darkTint)
    val saturation by prefs.state(AppearancePrefs.saturation)
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    // The wallpaper can change while the app is away, and nothing announces it.
    var visits by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        visits++
        onPauseOrDispose { }
    }
    val tint = if (dark) darkTint else lightTint
    val colors = remember(tint, dark, saturation, if (tint == Tint.Wallpaper) visits else 0) { vitaColors(context, tint, dark, saturation / 100f) }
    CompositionLocalProvider(LocalWave provides rememberWave(prefs, dark = dark, visits = visits), LocalPolish provides rememberPolish(prefs, dark, visits)) { VitaTheme(colors, rememberAppearance(prefs), content) }
}

/** Shows [content] with another wave than the app's. */
@Composable
fun WithWave(look: WaveLook, content: @Composable () -> Unit) = CompositionLocalProvider(LocalWave provides look, content = content)

/** The theme with nothing to follow but the system's light or dark. */
@Composable
fun VitaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = VitaTheme(if (dark) Night else Day, Appearance(), content)

/** Shows [content] in one exact look, for the app itself and for previews inside settings. */
@Composable
fun VitaTheme(colors: VitaColors, appearance: Appearance, content: @Composable () -> Unit) {
    val meslo = if (appearance.codeFont == CodeFont.Meslo) rememberMeslo() else null
    val type = remember(appearance, meslo) { VitaType(appearance, meslo) }
    val view = LocalView.current
    CompositionLocalProvider(
        LocalColors provides colors,
        LocalType provides type,
        LocalAppearance provides appearance,
        LocalHapticFeedback provides remember(view) { OwnFeedback(view) },
        LocalTextSelectionColors provides TextSelectionColors(colors.iris, colors.iris.copy(alpha = 0.3f)),
        content = content,
    )
}

/** The app's own light or dark can differ from the system's, which is all the system bars know. */
@Composable
internal fun SystemBarIcons(dark: Boolean) {
    val view = LocalView.current
    LaunchedEffect(view, dark) {
        val window = view.context.activity()?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

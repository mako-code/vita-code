package dev.mako.vita.code.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.NumberDial
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.halfPoints
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Appearance
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.VitaType
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.rememberWave
import dev.mako.vita.code.ui.theme.vitaColors
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Set once someone wants other app colors in the dark than in the light. */
internal val SplitTints = pref("tintPerMode", false)

@Composable
fun AppearancePage(onBack: (() -> Unit)?) {
    val resources = LocalResources.current
    val pulled = remember { Pulled() }
    Follow(pulled) { SettingPage(stringResource(R.string.settings_page_look), onBack) {
        section("language") { LanguageRow() }
        section("look", resources.getString(R.string.settings_look)) { Look(pulled) }
        section("text", resources.getString(R.string.settings_text)) { Sizes(listOf(Reading.Prose)) }
        section("places", resources.getString(R.string.settings_places), resources.getString(R.string.settings_places_detail)) {
            NavigationChoices()
        }
        advanced {
            Section(stringResource(R.string.settings_code_and_terminal)) { Sizes(listOf(Reading.Code, Reading.Terminal)) }
            Section(stringResource(R.string.settings_tint)) { Colors(pulled) }
        }
    } }
}

@Composable
internal fun NavigationChoices() {
    val prefs = LocalGraph.current.prefs
    val hidden by prefs.state(DevicePrefs.hiddenTabs)
    NavigationTabs.forEach { (tab, spot) -> ToggleRow(stringResource(spot.title), tab !in hidden, Modifier.spot(spot)) { prefs[DevicePrefs.hiddenTabs] = if (it) hidden - tab else hidden + tab } }
    Reveal(NavigationTabs.any { it.first in hidden }) { ValueRow(stringResource(R.string.settings_places_all)) { prefs[DevicePrefs.hiddenTabs] = emptySet() } }
}

@Composable
internal fun PhoneAppearance() {
    val pulled = remember { Pulled() }
    Follow(pulled) {
        Rows { LanguageRow() }
        Rows { Look(pulled, includeExtras = false) }
        Rows {
            Unfolding(stringResource(R.string.settings_text), null, stringResource(R.string.settings_code_and_terminal)) {
                Sizes(Reading.entries)
            }
            Unfolding(stringResource(R.string.settings_tint), null, null) { Colors(pulled) }
        }
    }
}

/** What can be taken out of the bar. Home and Settings always stay. */
internal val NavigationTabs = listOf(
    HomeTab.PullRequests to Spot.PullsTab,
    HomeTab.Issues to Spot.IssuesTab,
    HomeTab.Gallery to Spot.GalleryTab,
    HomeTab.Usage to Spot.UsageTab,
)

/** What the ruler for the saturation says while it moves, in percent. */
@Stable
private class Pulled {
    var to by mutableStateOf<Int?>(null)

    @Composable
    fun now(): Int = to ?: LocalGraph.current.prefs.state(AppearancePrefs.saturation).value
}

/** Shows [content] in the colors [pulled] leads to. The app takes them once the ruler rests, since every open screen is drawn anew for them. */
@Composable
private fun Follow(pulled: Pulled, content: @Composable () -> Unit) {
    val prefs = LocalGraph.current.prefs
    val context = LocalContext.current
    val app = Vita.colors
    val light by prefs.state(AppearancePrefs.lightTint)
    val dark by prefs.state(AppearancePrefs.darkTint)
    val to = pulled.to
    LaunchedEffect(to) {
        if (to == null) return@LaunchedEffect
        delay(280)
        prefs[AppearancePrefs.saturation] = to
        // The app shows it with the next frame, and only then may the page follow the app again.
        withFrameNanos { }
        withFrameNanos { }
        pulled.to = null
    }
    DisposableEffect(Unit) { onDispose { pulled.to?.let { prefs[AppearancePrefs.saturation] = it } } }
    val tint = if (app.dark) dark else light
    VitaTheme(if (to == null) app else remember(tint, app.dark, to) { vitaColors(context, tint, app.dark, to / 100f) }, Vita.appearance, content)
}

/** The three kinds of text that have a size of their own. */
private enum class Reading(val title: Int, val spot: Spot, val sizes: IntRange) {
    Prose(R.string.settings_text, Spot.TextSize, AppearancePrefs.TextSizes),
    Code(R.string.settings_code, Spot.CodeSize, AppearancePrefs.CodeSizes),
    Terminal(R.string.settings_terminal, Spot.TerminalSize, AppearancePrefs.TerminalSizes),
}

/** One ruler for all [kinds]. What it is about stands above it and grows and shrinks under the finger. */
@Composable
private fun Sizes(kinds: List<Reading>) {
    val prefs = LocalGraph.current.prefs
    val look = Vita.appearance
    val terminal = Spot.TerminalSize.isAim()
    var at by rememberSaveable { mutableStateOf(if (terminal) Reading.Terminal else kinds.first()) }
    val codeSize by prefs.state(AppearancePrefs.codeSize)
    val terminalSize by prefs.state(AppearancePrefs.terminalSize)
    val saved = when (at) { Reading.Prose -> look.textSize; Reading.Code -> look.codeSize; Reading.Terminal -> look.terminalSize }
    fun save(about: Reading, size: Float) = when (about) {
        Reading.Prose -> prefs[AppearancePrefs.textSize] = size
        Reading.Code -> prefs[AppearancePrefs.codeSize] = size
        Reading.Terminal -> prefs[AppearancePrefs.terminalSize] = size
    }
    if (kinds.size > 1) Segments(kinds.map { stringResource(it.title) }, kinds.indexOf(at), Modifier.padding(horizontal = 8.dp).padding(top = 2.dp)) { at = kinds[it] }
    androidx.compose.runtime.key(at) {
        // The dial saves once more as it goes, when the next kind is chosen already.
        val about = at
        SizeDial(about, look, saved, Modifier.spot(about.spot)) { save(about, it) }
    }
    when (at) {
        Reading.Prose -> Setting(Spot.TextFont)
        Reading.Code -> {
            ToggleRow(stringResource(R.string.settings_follows_text), codeSize == null) { prefs[AppearancePrefs.codeSize] = if (it) null else (look.codeSize * 2).roundToInt() / 2f }
            Setting(Spot.CodeFont)
            Setting(Spot.WordBreak)
        }
        Reading.Terminal -> ToggleRow(stringResource(R.string.settings_follows_text), terminalSize == null) { prefs[AppearancePrefs.terminalSize] = if (it) null else look.terminalSize }
    }
}

/**
 * The size is saved once the ruler rests, since every screen that is open is laid out anew for it. Until then
 * only the sample follows.
 */
@Composable
private fun SizeDial(about: Reading, look: Appearance, saved: Float, modifier: Modifier, onSave: (Float) -> Unit) {
    val resources = LocalResources.current
    val now = (saved * 2).roundToInt()
    var shown by remember { mutableIntStateOf(now) }
    LaunchedEffect(now) { shown = now }
    val settled by rememberUpdatedState(now)
    val save by rememberUpdatedState(onSave)
    LaunchedEffect(shown) {
        if (shown == settled) return@LaunchedEffect
        delay(280)
        save(shown / 2f)
    }
    DisposableEffect(Unit) { onDispose { if (shown != settled) save(shown / 2f) } }
    val large = largeText()
    val scale = remember(about, large) { halfPoints(about.sizes, if (large) 2 else 1) }
    Column(modifier.fillMaxWidth()) {
        Sample(about, look, shown / 2f)
        // The ruler itself keeps its size, or it would move away under the finger.
        VitaTheme(Vita.colors, Appearance(textFont = look.textFont)) {
            NumberDial(
                stringResource(about.spot.title), scale, shown - about.sizes.first, number(shown / 2.0), unit = stringResource(R.string.settings_point_unit),
                describe = { resources.getString(R.string.settings_points, number(it / 2.0)) },
                onType = { shown = (it * 2).roundToInt().coerceIn(about.sizes) },
            ) { shown = about.sizes.first + it }
        }
    }
}

/** Stands in the room that the largest size needs, so nothing below it moves. */
@Composable
private fun Sample(about: Reading, look: Appearance, size: Float) {
    val words = when (about) { Reading.Prose -> stringResource(R.string.settings_text_sample); Reading.Code -> "fun main() = println(\"0O 1lI\")"; Reading.Terminal -> "~/shop  main  $ git status" }
    fun style(size: Float) = if (about == Reading.Prose) VitaType(look.copy(textSize = size)).body else VitaType(look.copy(customCodeSize = size)).code.copy(fontSize = size.sp, lineHeight = (size * 20 / 13).sp)
    val roomy = !largeText()
    Layout({
        Text(words, style(size), maxLines = if (about == Reading.Prose) 6 else 2)
        if (roomy) Text(words, style(about.sizes.last / 2f), Modifier.clearAndSetSemantics { })
    }, Modifier.fillMaxWidth().padding(horizontal = RowEdge).padding(top = 18.dp)) { parts, constraints ->
        val shown = parts[0].measure(constraints)
        val height = if (roomy) maxOf(shown.height, parts[1].minIntrinsicHeight(constraints.maxWidth)) else shown.height
        layout(constraints.maxWidth, height) { shown.placeRelative(0, (height - shown.height) / 2) }
    }
}

/** Both looks as small pictures of Home, to be touched, and the grays the app is made of. */
@Composable
private fun Look(pulled: Pulled, includeExtras: Boolean = true) {
    val prefs = LocalGraph.current.prefs
    val context = LocalContext.current
    val mode by prefs.state(AppearancePrefs.mode)
    val light by prefs.state(AppearancePrefs.lightTint)
    val dark by prefs.state(AppearancePrefs.darkTint)
    val split by prefs.state(SplitTints)
    val share = pulled.now() / 100f
    val phoneDark = isSystemInDarkTheme()
    val showsDark = mode == ThemeMode.Dark || (mode == ThemeMode.System && phoneDark)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Preview(!showsDark, remember(light, share) { vitaColors(context, light, false, share) }, Modifier.weight(1f)) { prefs[AppearancePrefs.mode] = ThemeMode.Light }
        Preview(showsDark, remember(dark, share) { vitaColors(context, dark, true, share) }, Modifier.weight(1f)) { prefs[AppearancePrefs.mode] = ThemeMode.Dark }
    }
    Segments(ThemeMode.entries.map { stringResource(it.title) }, mode.ordinal, Modifier.padding(horizontal = 8.dp).padding(top = 8.dp, bottom = 6.dp).spot(Spot.Mode)) { prefs[AppearancePrefs.mode] = ThemeMode.entries[it] }
    if (split) {
        Schemes(stringResource(R.string.settings_tint_light), light, false, share, Modifier.spot(Spot.Tint)) { prefs[AppearancePrefs.lightTint] = it }
        Schemes(stringResource(R.string.settings_tint_dark), dark, true, share) { prefs[AppearancePrefs.darkTint] = it }
    } else {
        Schemes(stringResource(R.string.settings_tint), if (showsDark) dark else light, showsDark, share, Modifier.spot(Spot.Tint)) {
            prefs[AppearancePrefs.lightTint] = it
            prefs[AppearancePrefs.darkTint] = it
        }
    }
    if (!includeExtras) return
    val open = openSettings()
    val waves by prefs.state(WavePrefs.waves)
    OpenRow(stringResource(R.string.settings_page_wave), stringResource(if (waves.apart) R.string.settings_wave_apart else if (waves.byDay) R.string.settings_wave_day else waves.all.set.title)) { open(SettingsPages.Wave, null, it) }
    PetRow()
}

/** How much color the grays have, and whether the dark has colors of its own. */
@Composable
private fun Colors(pulled: Pulled) {
    val prefs = LocalGraph.current.prefs
    val split by prefs.state(SplitTints)
    val shown by prefs.state(if (Vita.colors.dark) AppearancePrefs.darkTint else AppearancePrefs.lightTint)
    Saturation(shown, Vita.colors.dark, pulled.now(), Modifier.spot(Spot.Saturation)) { pulled.to = it }
    ToggleRow(stringResource(R.string.settings_tint_split), split, Modifier.spot(Spot.TintApart)) { on ->
        prefs[SplitTints] = on
        // One color again: the one on screen stays.
        if (!on) { prefs[AppearancePrefs.lightTint] = shown; prefs[AppearancePrefs.darkTint] = shown }
    }
}

private const val SaturationStep = 5

/** How much color is in the grays. The page itself is the sample and follows the finger. */
@Composable
private fun Saturation(tint: Tint, dark: Boolean, saturation: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    val context = LocalContext.current
    val scale = remember { Scale(100 / SaturationStep + 1, { it * SaturationStep }, { if (it % 5 == 0) Mark.Whole else Mark.Quarter }) { null } }
    val marks = remember(tint, dark) { List(scale.size) { vitaColors(context, tint, dark, scale.at(it) / 100f).faint } }
    Measure(stringResource(R.string.settings_saturation), percent(saturation / 100.0), modifier) {
        Ruler(scale, saturation / SaturationStep, it, paint = marks::get, describe = { share -> percent(share / 100.0) }) { mark -> onChange(scale.at(mark)) }
    }
}

/** Home in one look, without words, since none would be whole in this size. The one that is not on screen steps back. */
@Composable
private fun Preview(shown: Boolean, colors: VitaColors, modifier: Modifier, onChoose: () -> Unit) {
    val seen by animateFloatAsState(if (shown) 1f else 0.5f, Springs.settle(), label = "look")
    Box(
        // The three-way control below already exposes these choices, including System.
        modifier.clearAndSetSemantics { }.press(onClick = onChoose)
            .height(188.dp).graphicsLayer { alpha = seen }.clip(Squircle(20.dp)).background(colors.ground),
    ) {
        VitaTheme(colors, Vita.appearance) {
            val look = rememberWave(LocalGraph.current.prefs, dark = colors.dark)
            val moving = shown && previewing(look, colors)
            Wave(look, 0.72f, Modifier.fillMaxWidth().height(84.dp), running = moving)
        }
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val side = 10.dp.toPx()
                fun bar(x: Float, y: Float, wide: Float, high: Float, color: Color) = drawRoundRect(color, Offset(if (layoutDirection == LayoutDirection.Ltr) x else size.width - x - wide, y), Size(wide, high), CornerRadius(high / 2))
                bar(side * 1.4f, 78.dp.toPx(), size.width * 0.56f, 7.dp.toPx(), colors.ink)
                val top = 98.dp.toPx()
                val row = 24.dp.toPx()
                drawRoundRect(colors.raised, Offset(side, top), Size(size.width - side * 2, row * 2), CornerRadius(12.dp.toPx()))
                for (at in 0..1) {
                    val middle = top + row * (at + 0.5f)
                    bar(side * 2, middle - 5.dp.toPx(), 10.dp.toPx(), 10.dp.toPx(), colors.lifted)
                    bar(side * 2 + 16.dp.toPx(), middle - 2.dp.toPx(), size.width * (0.42f - 0.1f * at), 4.dp.toPx(), colors.ink)
                    bar(size.width - side * 2 - 16.dp.toPx(), middle - 2.dp.toPx(), 16.dp.toPx(), 4.dp.toPx(), if (at == 0) colors.iris else colors.faint)
                }
                val dock = 26.dp.toPx()
                val low = size.height - side - dock
                drawRoundRect(colors.sheet, Offset(side, low), Size(size.width - side * 2, dock), CornerRadius(11.dp.toPx()))
                for (at in 0..3) bar(side + 10.dp.toPx() + at * 19.dp.toPx(), low + dock / 2 - 3.dp.toPx(), 6.dp.toPx(), 6.dp.toPx(), if (at == 0) colors.ink else colors.faint)
                drawRoundRect(colors.accent, Offset(if (layoutDirection == LayoutDirection.Ltr) size.width - side - dock + 4.dp.toPx() else side + 4.dp.toPx(), low + 4.dp.toPx()), Size(dock - 8.dp.toPx(), dock - 8.dp.toPx()), CornerRadius(7.dp.toPx()))
            },
        )
    }
}

/** The grays of every scheme, as a card on a page with a name in it. */
@Composable
private fun Schemes(title: String, chosen: Tint, dark: Boolean, share: Float, modifier: Modifier = Modifier, onChoose: (Tint) -> Unit) {
    val context = LocalContext.current
    Tiles(title, Tint.entries, chosen, { stringResource(it.title) }, modifier, onChoose, Color.Transparent) { tint, _ ->
        val colors = remember(tint, dark, share) { vitaColors(context, tint, dark, share) }
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                drawRect(colors.ground)
                val side = 10.dp.toPx()
                drawRoundRect(colors.raised, Offset(side, side), Size(size.width - side * 2, size.height), CornerRadius(10.dp.toPx()))
                fun bar(x: Float, y: Float, wide: Float, high: Float, color: Color) = drawRoundRect(color, Offset(if (layoutDirection == LayoutDirection.Ltr) x else size.width - x - wide, y), Size(wide, high), CornerRadius(high / 3))
                bar(side * 1.8f, side * 1.9f, 14.dp.toPx(), 14.dp.toPx(), colors.lifted)
                bar(side * 3.7f, side * 2f, size.width * 0.36f, 4.5.dp.toPx(), colors.ink)
                bar(side * 3.7f, side * 2.95f, size.width * 0.26f, 3.5.dp.toPx(), colors.faint)
                drawRect(colors.line, Offset(side, side * 4.1f), Size(size.width - side * 2, 1.dp.toPx()))
                bar(side * 1.8f, side * 4.8f, size.width * 0.42f, 3.5.dp.toPx(), colors.muted)
            },
        )
    }
}

internal val Tint.title: Int
    get() = when (this) {
        Tint.Anthracite -> R.string.settings_tint_anthracite
        Tint.Steel -> R.string.settings_tint_steel
        Tint.Lagoon -> R.string.settings_tint_lagoon
        Tint.Moss -> R.string.settings_tint_moss
        Tint.Clay -> R.string.settings_tint_clay
        Tint.Dusk -> R.string.settings_tint_dusk
        Tint.Wallpaper -> R.string.settings_tint_wallpaper
    }

package dev.mako.vita.code.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Hero
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.aboveDock
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.Glide
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.beneathGlide
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.motion.StillWave
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.code.ui.theme.rememberWave
import dev.mako.vita.code.ui.theme.waveLook
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Let a new preview move, then keep the last frame until the next adjustment. */
@Composable
internal fun previewing(subject: Any, setting: Any, rate: Int = 0): Boolean {
    var running by remember(subject, setting, rate) { mutableStateOf(true) }
    LaunchedEffect(subject, setting, rate) {
        delay(4_000)
        running = false
    }
    return running
}

/**
 * Everything about the wave, and nothing about the rest of the app. The wave itself stays on top while the page
 * scrolls below it, so every touch is seen at once in the size it has on Home.
 */
@Composable
fun WavePage(onBack: (() -> Unit)?) {
    val prefs = LocalGraph.current.prefs
    val waves by prefs.state(WavePrefs.waves)
    var place by rememberSaveable { mutableStateOf(WavePlace.Home) }
    val choice = waves.at(place)
    val rate by prefs.state(WavePrefs.rate)
    var reduced by rememberSaveable { mutableStateOf(false) }
    var chat by rememberSaveable { mutableStateOf(false) }
    val moving = previewing(waves, place to chat, rate) && !reduced
    // Two rulers can run at once, so each change starts from what is stored and not from what was drawn last.
    fun set(how: (WaveSettings) -> WaveSettings) { prefs[WavePrefs.waves] = how(prefs[WavePrefs.waves]) }
    fun change(how: (WaveChoice) -> WaveChoice) = set { it.with(place, how(it.at(place))) }
    val list = rememberLazyListState()
    val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // A phone on its side has little height to give away.
    val high = (LocalConfiguration.current.screenHeightDp * 0.26f).coerceIn(112f, 216f).dp
    Box(Modifier.fillMaxSize()) {
        // Home's list has no say in whether this one moves.
        CompositionLocalProvider(LocalHero provides remember { Hero() }) {
            Wave(rememberWave(prefs, place), waveEnergy(4), Modifier.fillMaxWidth().height((clock + high) * 1.1f), running = moving, on = Vita.colors.ground)
        }
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 24.dp, top = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton(Icons.Back, stringResource(R.string.settings_back), onClick = onBack) else Spacer(Modifier.size(18.dp))
                Text(stringResource(R.string.settings_page_wave), Vita.type.title, Modifier.semantics { heading() }, maxLines = 1)
            }
            Spacer(Modifier.height(high - 56.dp))
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().aboveDock(list), state = list,
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                content = aimed(list, above = 0) {
                    section("preview") { WavePreview(place, chat, moving, reduced, { chat = it }) { reduced = it } }
                    section("places") { Places(waves.apart, place, { apart -> set { it.copy(apart = apart) } }) { place = it } }
                    section("sets") { Sets(choice, waves.byDay, moving) { next -> set { it.with(place, it.at(place).copy(set = next)).copy(byDay = false) } } }
                    if (choice.set == WaveSet.Own && !waves.byDay) section("own") { key(place) { OwnColors(choice.own) { own -> change { it.copy(own = own) } } } }
                    section("polish") { Polishing(waves, moving) { how -> set(how) } }
                    section("shape") { key(place) { Shape(choice) { change(it) } } }
                    section("rate") { Setting(Spot.WaveRate) }
                    section("day") {
                        ToggleRow(stringResource(R.string.settings_wave_day), waves.byDay, Modifier.spot(Spot.WaveDay), note = stringResource(R.string.settings_wave_day_note)) { on -> set { it.copy(byDay = on) } }
                    }
                    if (waves != WaveSettings() || rate != 0) section("reset") {
                        AskRow(stringResource(R.string.audit_wave_reset), stringResource(R.string.audit_wave_reset_ask), stringResource(R.string.audit_reset), detail = stringResource(R.string.audit_wave_reset_about)) {
                            prefs[WavePrefs.waves] = WaveSettings()
                            prefs[WavePrefs.rate] = 0
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun Places(apart: Boolean, place: WavePlace, onApart: (Boolean) -> Unit, onPlace: (WavePlace) -> Unit) = Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(8.dp)) {
    Segments(listOf(stringResource(R.string.settings_wave_everywhere), stringResource(R.string.settings_wave_apart)), if (apart) 1 else 0, Modifier.spot(Spot.WaveApart)) { onApart(it == 1) }
    Reveal(apart) { Segments(WavePlace.entries.map { stringResource(it.title) }, place.ordinal, Modifier.padding(top = 8.dp)) { onPlace(WavePlace.entries[it]) } }
}

/** A small palette for setup. Always include a returning user's own colors in the same position. */
@Composable
internal fun PhoneWave() {
    val prefs = LocalGraph.current.prefs
    val waves by prefs.state(WavePrefs.waves)
    val rate by prefs.state(WavePrefs.rate)
    val choice = waves.at(WavePlace.Home)
    val options = remember {
        val first = listOf(WaveSet.Mako, WaveSet.Tide, WaveSet.Orchid, WaveSet.Rose, WaveSet.Ember)
        first + if (choice.set in first) WaveSet.Prism else choice.set
    }
    val open = openSettings()
    val title = if (waves.apart) R.string.settings_wave_home else R.string.settings_page_wave
    Sets(
        choice, waves.byDay, previewing(waves, WavePlace.Home, rate), title = stringResource(title),
        colors = if (choice.set in options) options else options.dropLast(1) + choice.set,
    ) { set ->
        val latest = prefs[WavePrefs.waves]
        prefs[WavePrefs.waves] = latest.with(WavePlace.Home, latest.at(WavePlace.Home).copy(set = set)).copy(byDay = false)
    }
    OpenRow(stringResource(R.string.phone_all_waves), if (waves.byDay) stringResource(R.string.settings_wave_day) else null) {
        open(SettingsPages.Wave, null, it)
    }
}

/** Every set as it looks, three to a row. The chosen one flows. */
@Composable
private fun Sets(
    choice: WaveChoice, byDay: Boolean, moving: Boolean, modifier: Modifier = Modifier.spot(Spot.Wave),
    title: String? = stringResource(R.string.settings_wave_colors), colors: List<WaveSet> = WaveSet.entries, onChoose: (WaveSet) -> Unit,
) {
    val context = LocalContext.current
    val dark = Vita.colors.dark
    Tiles(title, colors, if (byDay) null else choice.set, { stringResource(it.title) }, modifier, { onChoose(it) }) { set, on ->
        val look = remember(set, dark, choice.own) { waveLook(context, WaveChoice(set, choice.own), dark) }
        // Each at another moment of its way, or they would all be the same picture.
        val moment = 5f + set.ordinal * 11.3f
        if (on) Wave(look, TileEnergy, Modifier.fillMaxSize(), running = moving, moment = moment) else StillWave(look, TileEnergy, Modifier.fillMaxSize(), moment)
    }
}

private const val TileEnergy = 0.85f

/** The light of polishing. It is the wave's until somebody chooses other colors, out of the same sets and with the same rulers. */
@Composable
private fun Polishing(waves: WaveSettings, moving: Boolean, onChange: ((WaveSettings) -> WaveSettings) -> Unit) = Column {
    val own = waves.polished
    fun change(how: (WaveChoice) -> WaveChoice) = onChange { it.copy(polish = how(it.polished)) }
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().spot(Spot.PolishColors).padding(8.dp)) {
        Column(Modifier.padding(horizontal = RowEdge - 8.dp, vertical = 5.dp)) {
            Text(stringResource(R.string.settings_polish_colors), Vita.type.row)
            Text(stringResource(R.string.settings_polish_colors_note), Vita.type.small, color = Vita.colors.muted)
        }
        PolishSample(Modifier.padding(top = 5.dp, bottom = 10.dp))
        Segments(listOf(stringResource(R.string.settings_polish_like_wave), stringResource(R.string.settings_polish_other)), if (waves.polishApart) 1 else 0) { at -> onChange { it.copy(polishApart = at == 1, polish = it.polished) } }
    }
    Reveal(waves.polishApart) {
        Sets(own, byDay = false, moving, Modifier, title = null) { next -> change { it.copy(set = next) } }
        if (own.set == WaveSet.Own) OwnColors(own.own) { colors -> change { it.copy(own = colors) } }
    }
}

/** Stands for a tile that means none of the others. */
private val NoChoice = Any()

/** Small pictures in three columns, or two when the names are large. The white bar lies under the name of the [chosen] one. */
@Composable
internal fun <T> Tiles(
    title: String?, all: List<T>, chosen: T?, name: @Composable (T) -> String, modifier: Modifier = Modifier, onChoose: (T) -> Unit,
    ground: Color = Vita.colors.ground, picture: @Composable (T, Boolean) -> Unit,
) {
    val glide = rememberGlide()
    val columns = if (largeText()) 2 else 3
    Column(modifier.cardRow(RowEdge).fillMaxWidth().padding(top = if (title == null) 0.dp else 13.dp, bottom = 10.dp)) {
        if (title != null) Text(title, Vita.type.row, Modifier.padding(horizontal = RowEdge))
        Column(Modifier.padding(horizontal = 8.dp).padding(top = 10.dp).selectableGroup().glideOver(glide, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            all.chunked(columns).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { one ->
                        val on = one == chosen
                        Tile(glide, one ?: NoChoice, name(one), on, Modifier.weight(1f).semantics(mergeDescendants = true) { role = Role.RadioButton; selected = on }.press { onChoose(one) }, ground) { picture(one, on) }
                    }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** As [Tiles], for things of which several can be on. Each has a white bar of its own. */
@Composable
internal fun <T> ManyTiles(all: List<T>, on: (T) -> Boolean, name: @Composable (T) -> String, onToggle: (T) -> Unit, picture: @Composable (T) -> Unit) {
    val columns = if (largeText()) 2 else 3
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        all.chunked(columns).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { one ->
                    key(one) {
                        val glide = rememberGlide()
                        Tile(glide, Unit, name(one), on(one), Modifier.weight(1f).semantics(mergeDescendants = true) { role = Role.Switch; toggleableState = ToggleableState(on(one)) }.press { onToggle(one) }.glideOver(glide, 12.dp)) { picture(one) }
                    }
                }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(glide: Glide, stop: Any, name: String, on: Boolean, modifier: Modifier, ground: Color = Vita.colors.ground, picture: @Composable () -> Unit) = Column(
    modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    Box(Modifier.fillMaxWidth().height(58.dp).clip(Squircle(14.dp)).beneathGlide(glide) { drawRect(ground) }) { picture() }
    Box(Modifier.fillMaxWidth().glideStop(glide, stop, on).heightIn(min = 34.dp).padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(name, Vita.type.label.copy(textAlign = TextAlign.Center).hyphenated())
    }
}

/** Two to four colors from the start of the wave to its end. The touched one is the one the rulers below are about. */
@Composable
internal fun OwnColors(own: List<Int>, onChange: (List<Int>) -> Unit) {
    var at by rememberSaveable { mutableIntStateOf(0) }
    val index = at.coerceIn(own.indices)
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(top = 13.dp, bottom = 6.dp)) {
        Text(stringResource(R.string.settings_wave_own_colors), Vita.type.row, Modifier.padding(horizontal = RowEdge))
        FlowRow(Modifier.padding(horizontal = RowEdge - 4.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            own.forEachIndexed { place, color ->
                val name = stringResource(R.string.settings_wave_color, place + 1)
                val ring = Vita.colors.ink
                Box(
                    Modifier.size(52.dp).semantics { contentDescription = name; role = Role.RadioButton; selected = place == index }.press { at = place }
                        .drawBehind {
                            drawCircle(Color(0xFF000000 or color.toLong()), 21.dp.toPx())
                            if (place == index) drawCircle(ring, 24.5.dp.toPx(), style = Stroke(2.dp.toPx()))
                        },
                )
            }
            if (own.size < WaveChoice.OwnColors.last) {
                val name = stringResource(R.string.settings_wave_color_add)
                Box(Modifier.size(52.dp).semantics { contentDescription = name; role = Role.Button }.press {
                    // It begins as the color the wave ends in, a little further round, so it can be seen at once.
                    onChange(own + Shade.of(own.last()).let { it.copy(hue = (it.hue + 40f) % 360f) }.rgb)
                    at = own.size
                }, contentAlignment = Alignment.Center) { Box(Modifier.size(42.dp).background(Vita.colors.lifted, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Plus, size = 20.dp, color = Vita.colors.muted) } }
            }
        }
        ColorDial(own[index], index) { next -> onChange(own.toMutableList().also { it[index] = next }) }
        Reveal(own.size > WaveChoice.OwnColors.first) {
            ValueRow(stringResource(R.string.settings_wave_color_remove)) {
                onChange(own.filterIndexed { place, _ -> place != index })
                at = (index - 1).coerceAtLeast(0)
            }
        }
    }
}

/** A color as people think of it: which one, how strong and how bright. */
internal data class Shade(val hue: Float, val strength: Float, val bright: Float) {
    val rgb: Int get() = Color.hsv(hue.coerceIn(0f, 360f), strength.coerceIn(0f, 1f), bright.coerceIn(0f, 1f)).toArgb() and 0xFFFFFF

    companion object {
        fun of(rgb: Int): Shade = FloatArray(3).let { android.graphics.Color.colorToHSV(rgb or (0xFF shl 24), it); Shade(it[0], it[1], it[2]) }
    }
}

/** What somebody typed as a color, or null when it is none. */
internal fun hexColor(typed: String): Int? = typed.trim().removePrefix("#").takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.toInt(16)

internal fun hexOf(rgb: Int): String = "%06X".format(java.util.Locale.ROOT, rgb and 0xFFFFFF)

/** Three rulers whose marks have the colors they lead to, and the code of the color to be typed. */
@Composable
internal fun ColorDial(rgb: Int, which: Int, onChange: (Int) -> Unit) {
    // Gray has no hue and black no strength. The rulers keep theirs, or they would jump while another one is pulled.
    var shade by remember(which) { mutableStateOf(Shade.of(rgb)) }
    if (shade.rgb != rgb) shade = Shade.of(rgb).let { it.copy(hue = if (it.strength == 0f) shade.hue else it.hue) }
    fun choose(next: Shade) {
        shade = next
        onChange(next.rgb)
    }
    val pure = if (Vita.colors.dark) 1f else 0.8f
    val hues = remember { Scale(HueMarks, { it * HueStep }, { if (it % 6 == 0) Mark.Whole else Mark.Quarter }) { null } }
    val shares = remember { Scale(ShareMarks, { it * ShareStep }, { if (it % 10 == 0) Mark.Whole else if (it % 5 == 0) Mark.Quarter else Mark.Small }) { null } }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Measure(stringResource(R.string.settings_wave_hue), "${shade.hue.roundToInt()}°") {
            Ruler(hues, (shade.hue / HueStep).roundToInt().coerceAtMost(HueMarks - 1), it, paint = { Color.hsv(it * HueStep, 0.75f, pure) }, describe = { "${it.roundToInt()}°" }) { choose(shade.copy(hue = it * HueStep)) }
        }
        Measure(stringResource(R.string.settings_wave_strength), percent(shade.strength.toDouble())) {
            Ruler(shares, (shade.strength / ShareStep).roundToInt(), it, paint = { Color.hsv(shade.hue, it * ShareStep, 0.9f) }, describe = { percent(it.toDouble()) }) { choose(shade.copy(strength = it * ShareStep)) }
        }
        Measure(stringResource(R.string.settings_wave_brightness), percent(shade.bright.toDouble())) {
            Ruler(shares, (shade.bright / ShareStep).roundToInt(), it, paint = { Color.hsv(shade.hue, shade.strength, 0.2f + 0.8f * it * ShareStep) }, describe = { percent(it.toDouble()) }) { choose(shade.copy(bright = it * ShareStep)) }
        }
        var typed by remember(which) { mutableStateOf(hexOf(rgb)) }
        // Whoever pulls a ruler changes the code, and a code that is half typed is left alone.
        var seen by remember(which) { mutableIntStateOf(rgb) }
        if (seen != rgb) {
            seen = rgb
            if (hexColor(typed) != rgb) typed = hexOf(rgb)
        }
        FormField(
            typed, { next ->
                typed = next.take(7)
                hexColor(typed)?.let { seen = it; shade = Shade.of(it); onChange(it) }
            },
            stringResource(R.string.settings_wave_hex), style = Vita.type.code, keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
        Problem(stringResource(R.string.settings_wave_hex_wrong).takeIf { hexColor(typed) == null && typed.length >= 6 })
    }
}

private const val HueStep = 5f
private const val HueMarks = 72
private const val ShareStep = 0.02f
private const val ShareMarks = 51

/** The words for a measure from its first mark to its last, five of them. */
internal enum class Shaping(val title: Int, val spot: Spot, val words: List<Int>, val of: (WaveChoice) -> Int, val with: (WaveChoice, Int) -> WaveChoice) {
    Height(
        R.string.settings_wave_height, Spot.WaveHeight,
        listOf(R.string.settings_wave_height_0, R.string.settings_wave_height_1, R.string.settings_wave_natural, R.string.settings_wave_height_3, R.string.settings_wave_height_4),
        { it.height }, { choice, mark -> choice.copy(height = mark) },
    ),
    Speed(
        R.string.settings_wave_speed, Spot.WaveSpeed,
        listOf(R.string.settings_wave_speed_0, R.string.settings_wave_speed_1, R.string.settings_wave_natural, R.string.settings_wave_speed_3, R.string.settings_wave_speed_4),
        { it.speed }, { choice, mark -> choice.copy(speed = mark) },
    ),
    Particles(
        R.string.settings_wave_particles, Spot.WaveParticles,
        listOf(R.string.settings_wave_particles_0, R.string.settings_wave_particles_1, R.string.settings_wave_natural, R.string.settings_wave_particles_3, R.string.settings_wave_particles_4),
        { it.particles }, { choice, mark -> choice.copy(particles = mark) },
    ) {
        // "None" has to be true.
        override fun word(mark: Int) = if (mark == 0) words[0] else words[((mark + 2) / 5).coerceAtLeast(1)]
    },
    Ribbon(
        R.string.settings_wave_ribbon, Spot.WaveRibbon,
        listOf(R.string.settings_wave_ribbon_0, R.string.settings_wave_ribbon_1, R.string.settings_wave_natural, R.string.settings_wave_ribbon_3, R.string.settings_wave_ribbon_4),
        { it.ribbon }, { choice, mark -> choice.copy(ribbon = mark) },
    );

    open fun word(mark: Int): Int = words[(mark + 2) / 5]
}

/** The four measures of the wave, each on a ruler of its own. How many agents work still moves it within them. */
@Composable
private fun Shape(choice: WaveChoice, onChange: ((WaveChoice) -> WaveChoice) -> Unit) {
    val scale = remember { Scale(WaveChoice.Marks.last + 1, { it }, { if (it % 5 == 0) Mark.Whole else Mark.Quarter }) { null } }
    val resources = androidx.compose.ui.platform.LocalResources.current
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(top = 7.dp)) {
        for (one in Shaping.entries) {
            val mark = one.of(choice).coerceIn(WaveChoice.Marks)
            Measure(stringResource(one.title), stringResource(one.word(mark)), Modifier.spot(one.spot)) {
                Ruler(scale, mark, it, describe = { resources.getString(R.string.settings_wave_mark, resources.getString(one.word(it)), it) }) { mark -> onChange { one.with(it, mark) } }
            }
        }
    }
    Reveal(choice.shaped) { ValueRow(stringResource(R.string.settings_wave_reset)) { onChange { WaveChoice(it.set, it.own) } } }
}

/** A name, its value in a word, and the ruler that changes it. */
@Composable
internal fun Measure(name: String, value: String, modifier: Modifier = Modifier, ruler: @Composable (Modifier) -> Unit) = Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().padding(horizontal = RowEdge).padding(top = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Vita.type.row, Modifier.weight(1f))
        Figures(value, Vita.type.value, color = Vita.colors.muted)
    }
    ruler(Modifier.semantics { contentDescription = name })
}

internal val WavePlace.title: Int
    get() = when (this) {
        WavePlace.Home -> R.string.settings_wave_home
        WavePlace.Threads -> R.string.settings_page_threads
        WavePlace.PullRequests -> R.string.settings_tab_pulls
        WavePlace.Issues -> R.string.settings_tab_issues
    }

internal val WaveSet.title: Int
    get() = when (this) {
        WaveSet.Mako -> R.string.settings_wave_mako
        WaveSet.Lagoon -> R.string.settings_tint_lagoon
        WaveSet.Console -> R.string.settings_wave_console
        WaveSet.Tide -> R.string.settings_wave_tide
        WaveSet.Ice -> R.string.settings_wave_ice
        WaveSet.Midnight -> R.string.settings_wave_midnight
        WaveSet.Aurora -> R.string.settings_wave_aurora
        WaveSet.Jade -> R.string.settings_wave_jade
        WaveSet.Fern -> R.string.settings_wave_fern
        WaveSet.Dusk -> R.string.settings_tint_dusk
        WaveSet.Lavender -> R.string.settings_wave_lavender
        WaveSet.Orchid -> R.string.settings_wave_orchid
        WaveSet.Nebula -> R.string.settings_wave_nebula
        WaveSet.Rose -> R.string.settings_wave_rose
        WaveSet.Blush -> R.string.settings_wave_blush
        WaveSet.Coral -> R.string.settings_wave_coral
        WaveSet.Ember -> R.string.settings_wave_ember
        WaveSet.Clay -> R.string.settings_tint_clay
        WaveSet.Copper -> R.string.settings_wave_copper
        WaveSet.Gold -> R.string.settings_wave_gold
        WaveSet.Silver -> R.string.settings_tint_silver
        WaveSet.Pearl -> R.string.settings_wave_pearl
        WaveSet.Moss -> R.string.settings_tint_moss
        WaveSet.Prism -> R.string.settings_wave_prism
        WaveSet.Wallpaper -> R.string.settings_tint_wallpaper
        WaveSet.Own -> R.string.settings_wave_own
    }

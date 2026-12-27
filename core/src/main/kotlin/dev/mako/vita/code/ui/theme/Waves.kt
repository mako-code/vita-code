package dev.mako.vita.code.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.WhileSeen
import java.time.LocalTime
import kotlin.math.hypot
import kotlin.math.pow
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The colors a wave can have. They are the wave's alone: the app's own colors know nothing of them. */
@Serializable
enum class WaveSet {
    @SerialName("mako") Mako,
    @SerialName("lagoon") Lagoon,
    @SerialName("console") Console,
    @SerialName("tide") Tide,
    @SerialName("ice") Ice,
    @SerialName("midnight") Midnight,
    @SerialName("aurora") Aurora,
    @SerialName("jade") Jade,
    @SerialName("fern") Fern,
    @SerialName("dusk") Dusk,
    @SerialName("lavender") Lavender,
    @SerialName("orchid") Orchid,
    @SerialName("nebula") Nebula,
    @SerialName("rose") Rose,
    @SerialName("blush") Blush,
    @SerialName("coral") Coral,
    @SerialName("ember") Ember,
    @SerialName("clay") Clay,
    @SerialName("copper") Copper,
    @SerialName("gold") Gold,
    @SerialName("silver") Silver,
    @SerialName("pearl") Pearl,
    @SerialName("moss") Moss,
    @SerialName("prism") Prism,

    /** Follows the colors Android takes from the wallpaper. */
    @SerialName("wallpaper") Wallpaper,

    /** Two to four colors of the user's own. */
    @SerialName("own") Own,
}

/** A wave as somebody set it. The measures are marks on a ruler, and [Natural] is the wave as it was drawn. */
@Serializable
data class WaveChoice(
    val set: WaveSet = WaveSet.Mako,
    /** The colors of [WaveSet.Own] from the start to the end, as 0xRRGGBB. */
    val own: List<Int> = listOf(0x1FA57A, 0x45F0A8, 0x9A6BFF),
    val height: Int = Natural,
    val speed: Int = Natural,
    val particles: Int = Natural,
    val ribbon: Int = Natural,
) {
    val shaped: Boolean get() = height != Natural || speed != Natural || particles != Natural || ribbon != Natural

    companion object {
        const val Natural = 10
        val Marks = 0..20
        val OwnColors = 2..4
    }
}

/** The pages that have a wave. */
@Serializable
enum class WavePlace {
    @SerialName("home") Home,
    @SerialName("threads") Threads,
    @SerialName("pull-requests") PullRequests,
    @SerialName("issues") Issues,
}

@Serializable
data class WaveSettings(
    val all: WaveChoice = WaveChoice(),
    /** Each place has a wave of its own. One that has none yet looks like [all]. */
    val apart: Boolean = false,
    val places: Map<WavePlace, WaveChoice> = emptyMap(),
    /** The colors go through the day by themselves. */
    val byDay: Boolean = false,
    /** Polishing has colors of its own, [polish], and does not shine like the wave. They are kept while it does. */
    val polishApart: Boolean = false,
    val polish: WaveChoice? = null,
) {
    /** What polishing has for itself, which begins as the wave is. */
    val polished: WaveChoice get() = polish ?: all

    fun at(place: WavePlace?): WaveChoice = if (apart) places[place ?: WavePlace.Home] ?: all else all

    /** With another wave at [place], or everywhere while there is only one. */
    fun with(place: WavePlace, choice: WaveChoice): WaveSettings = if (apart) copy(places = places + (place to choice)) else copy(all = choice)
}

object WavePrefs {
    val waves = pref("waves", WaveSettings())

    /** Frames a second of the wave at rest, or 0 for as many as are good. */
    val rate = pref("waveRate", 0)
}

/** What a wave runs through from its start to its end, what its crest and particles shine in, and what it turns to where somebody waits. */
@Immutable
data class WaveColors(val stops: List<Color>, val light: Color, val waiting: Color) {
    val body: Color get() = at(0.5f)

    fun at(share: Float): Color {
        val place = share.coerceIn(0f, 1f) * (stops.size - 1)
        val index = place.toInt().coerceAtMost(stops.size - 2)
        return lerp(stops[index], stops[index + 1], place - index)
    }

    /** The same as ink on paper: every color as dark as it has to be to be seen there, and the crest darkest. */
    fun inked() = WaveColors(stops.map { it.ink(0.27f) }, body.pure(1.4f).ink(0.07f), waiting.pure(3.2f).ink(0.16f))
}

/** A wave as it is drawn: its colors, and how much of each measure there is, where 1 is as drawn. */
@Immutable
data class WaveLook(val colors: WaveColors, val height: Float = 1f, val speed: Float = 1f, val particles: Float = 1f, val ribbon: Float = 1f)

/** As dark as it has to be on paper, with no more than [most] of the light there is. */
internal fun Color.ink(most: Float): Color {
    val now = luminance()
    if (now <= most) return this
    // Less of all three lights at once keeps the hue.
    val linear = convert(ColorSpaces.LinearSrgb)
    val share = most / now
    return Color(linear.red * share, linear.green * share, linear.blue * share, 1f, ColorSpaces.LinearSrgb).convert(ColorSpaces.Srgb)
}

private fun Color.pure(power: Float): Color {
    val most = maxOf(red, green, blue).coerceAtLeast(0.001f)
    return Color((red / most).pow(power) * most, (green / most).pow(power) * most, (blue / most).pow(power) * most)
}

/** How different two colors are in hue and strength, whatever their light. From about 0.1 on nobody takes one for the other. */
internal fun apart(a: Color, b: Color): Float {
    val one = a.convert(ColorSpaces.Oklab)
    val other = b.convert(ColorSpaces.Oklab)
    return hypot(one.green - other.green, one.blue - other.blue)
}

private val Callers = listOf(0xFF5CC8FF, 0xFF4FF0DA, 0xFFC4A0FF, 0xFFFF9AD8, 0xFF9DF58A, 0xFFFFD27A).map { Color(it) }

/** A set made of any colors: the crest is almost white, and the waiting color is the one that stands out most from all of them. */
internal fun wave(stops: List<Color>): WaveColors {
    val run = WaveColors(stops, Color.White, Color.White)
    // Also from what lies between two of them.
    val along = List(9) { run.at(it / 8f) }
    return WaveColors(stops, lerp(run.body, Color.White, 0.86f), Callers.maxBy { caller -> along.minOf { apart(it, caller) } })
}

private fun colors(start: Long, body: Long, end: Long, light: Long, waiting: Long): WaveColors {
    fun of(rgb: Long) = Color(0xFF000000 or rgb)
    return WaveColors(listOf(of(start), of(body), of(end)), of(light), of(waiting))
}

private val Sets: Map<WaveSet, WaveColors> = mapOf(
    WaveSet.Mako to colors(0x0FA66E, 0x4DFFB0, 0x35E0C8, 0xE8FFF2, 0x5CC8FF),
    WaveSet.Lagoon to colors(0x1F7FA8, 0x3FC7E8, 0x2FE0C4, 0xE4FCFF, 0xFF9AD8),
    WaveSet.Console to colors(0x2A5BD8, 0x6FA8FF, 0x9CC8FF, 0xF0F6FF, 0x4FF0DA),
    WaveSet.Tide to colors(0x2F63E0, 0x6BB0FF, 0x2FD8D0, 0xE6F6FF, 0xFF9AD8),
    WaveSet.Ice to colors(0x7FA8D8, 0xBFE0FF, 0xDDF4FF, 0xFFFFFF, 0x4FF0DA),
    WaveSet.Midnight to colors(0x2A2F9E, 0x5A66F0, 0x8E7BFF, 0xE6E6FF, 0x4FF0DA),
    WaveSet.Aurora to colors(0x1FA57A, 0x45F0A8, 0x9A6BFF, 0xEFFFF6, 0xFF9AD8),
    WaveSet.Jade to colors(0x0B7F5C, 0x2FCB93, 0x7CEBC0, 0xE9FFF6, 0x8FC4FF),
    WaveSet.Fern to colors(0x3F8F3A, 0x86DB6A, 0xBDF08A, 0xF4FFE8, 0x7FD8FF),
    WaveSet.Dusk to colors(0x4A4FC8, 0x9A78F0, 0xF08AC0, 0xFFEAF4, 0x4FF0DA),
    WaveSet.Lavender to colors(0x6F63D8, 0xAE9BFF, 0xD9C2FF, 0xF6F0FF, 0x4FF0DA),
    WaveSet.Orchid to colors(0x8A3FD0, 0xD070F5, 0xFF9AE0, 0xFFEBFA, 0x5FF0E0),
    WaveSet.Nebula to colors(0x3B35C0, 0xB050F0, 0xFF6A9A, 0xFFE8F2, 0x5FF0E0),
    WaveSet.Rose to colors(0xB8355F, 0xFF6F91, 0xFFA9B8, 0xFFEFF2, 0x6FE0FF),
    WaveSet.Blush to colors(0xC06A80, 0xFFAFB8, 0xFFD3CC, 0xFFF7F4, 0x6FE0FF),
    WaveSet.Coral to colors(0xC2413F, 0xFF7F66, 0xFFB08A, 0xFFF0E8, 0x5FF0E0),
    WaveSet.Ember to colors(0xA8261E, 0xFF5A36, 0xFF9A4A, 0xFFEBD8, 0x6FE0FF),
    WaveSet.Clay to colors(0x8F5A48, 0xD79C86, 0xF0C4B2, 0xFFF5EF, 0x5FF0E0),
    WaveSet.Copper to colors(0x8A4A2A, 0xD98A58, 0xF2BC8C, 0xFFF3E6, 0x5FF0E0),
    WaveSet.Gold to colors(0x9A6A1A, 0xE8B84A, 0xFFE08A, 0xFFF8E0, 0x5FC8FF),
    WaveSet.Silver to colors(0x5C7FA8, 0x9FBEDD, 0xD4E2F0, 0xFFFFFF, 0x4FF0DA),
    WaveSet.Pearl to colors(0x8C8C96, 0xD0D0DA, 0xF2F2F6, 0xFFFFFF, 0x4FF0DA),
    WaveSet.Moss to colors(0x4F6B46, 0x94B386, 0xC3D8B6, 0xF6FFF0, 0x7FD8FF),
    WaveSet.Prism to colors(0x3D7BFF, 0x45F0A8, 0xFF6FB0, 0xFFFFFF, 0xC050FF),
)

/** The colors of a set as light on a dark ground, also for showing it before it is chosen. */
private fun shining(context: Context, choice: WaveChoice): WaveColors = Sets[choice.set] ?: when (choice.set) {
    WaveSet.Wallpaper -> {
        fun of(id: Int) = Color(context.getColor(id))
        wave(listOf(of(android.R.color.system_accent1_500), of(android.R.color.system_accent1_200), of(android.R.color.system_accent3_200)))
    }
    else -> wave(choice.own.map { Color(0xFF000000 or it.toLong()) }.let { own -> if (own.size >= WaveChoice.OwnColors.first) own.take(WaveChoice.OwnColors.last) else List(2) { own.firstOrNull() ?: Color.White } })
}

/** The sets a day goes through and the minute each one is reached, so that two neighbors never mix to gray. */
private val Hours = listOf(
    0 to WaveSet.Midnight, 300 to WaveSet.Midnight, 390 to WaveSet.Blush, 480 to WaveSet.Gold, 600 to WaveSet.Mako, 780 to WaveSet.Lagoon,
    960 to WaveSet.Tide, 1_080 to WaveSet.Lavender, 1_170 to WaveSet.Rose, 1_260 to WaveSet.Dusk, 1_380 to WaveSet.Midnight, 1_440 to WaveSet.Midnight,
)

/** The colors at a [minute] of the day, between the set that was and the one that comes. */
internal fun dayColors(minute: Int): WaveColors {
    val now = minute.coerceIn(0, 1_439)
    val after = Hours.indexOfFirst { it.first > now }
    val (from, was) = Hours[after - 1]
    val (to, comes) = Hours[after]
    val a = Sets.getValue(was)
    val b = Sets.getValue(comes)
    if (was == comes) return a
    val share = (now - from) / (to - from).toFloat()
    val stops = a.stops.indices.map { lerp(a.stops[it], b.stops[it], share) }
    return if (share == 0f) a else wave(stops).copy(light = lerp(a.light, b.light, share))
}

/** From 0 to 20 marks: [least] at the first, 1 in the middle and [most] at the last. */
private fun Int.measure(least: Float, most: Float): Float {
    val at = coerceIn(WaveChoice.Marks) / WaveChoice.Natural.toFloat()
    return if (at <= 1f) least + (1f - least) * at else 1f + (most - 1f) * (at - 1f)
}

/** What [choice] looks like. With a [minute] of the day its colors are the ones of that minute. */
fun waveLook(context: Context, choice: WaveChoice, dark: Boolean, minute: Int? = null): WaveLook {
    val colors = if (minute == null) shining(context, choice) else dayColors(minute)
    return WaveLook(
        if (dark) colors else colors.inked(),
        height = choice.height.measure(0.35f, 1.5f), speed = choice.speed.measure(0.3f, 2.4f), particles = choice.particles.measure(0f, 1.55f), ribbon = choice.ribbon.measure(0.3f, 1.8f),
    )
}

/** The wave of the app as it is in this minute, for whoever draws outside of a composition. */
fun waveNow(context: Context, waves: WaveSettings, dark: Boolean): WaveLook = waveLook(context, waves.at(null), dark, if (waves.byDay) minuteNow() else null)

/** The wave of a [place], or without one the wave of the app, kept up to date with the settings, the wallpaper and the clock. */
@Composable
fun rememberWave(prefs: Prefs, place: WavePlace? = null, dark: Boolean = Vita.colors.dark, visits: Int = 0): WaveLook {
    val context = LocalContext.current
    val waves by prefs.state(WavePrefs.waves)
    var minute by remember { mutableIntStateOf(minuteNow()) }
    if (waves.byDay) WhileSeen {
        while (true) {
            minute = minuteNow()
            delay(60_000)
        }
    }
    val choice = waves.at(place)
    val now = if (waves.byDay) minute else null
    return remember(choice, dark, now, if (choice.set == WaveSet.Wallpaper) visits else 0) { waveLook(context, choice, dark, now) }
}

/** The colors that polishing has for itself, or null while it shines like the wave. */
@Composable
internal fun rememberPolish(prefs: Prefs, dark: Boolean, visits: Int): WaveColors? {
    val context = LocalContext.current
    val waves by prefs.state(WavePrefs.waves)
    val own = waves.polished.takeIf { waves.polishApart } ?: return null
    return remember(own, dark, if (own.set == WaveSet.Wallpaper) visits else 0) { waveLook(context, own, dark).colors }
}

private fun minuteNow() = LocalTime.now().let { it.hour * 60 + it.minute }

internal val DefaultWave = WaveLook(Sets.getValue(WaveSet.Mako))
internal val DefaultInk = WaveLook(DefaultWave.colors.inked())

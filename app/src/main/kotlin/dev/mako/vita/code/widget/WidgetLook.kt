package dev.mako.vita.code.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.ui.motion.waveStill
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveNow
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/**
 * The colors and the wave of the app, for a light and a dark home screen. Nobody draws a widget anew when the phone goes
 * from one to the other, so it always holds both. They are one where the app was told to stay with it.
 */
internal class WidgetLook(val day: Side, val night: Side, val showUsed: Boolean = false) {
    class Side(val colors: VitaColors, val wave: WaveLook) {
        val asks: Color = wave.colors.asks(colors.dark)
    }

    val sides: List<Side> get() = if (day === night) listOf(day) else listOf(day, night)

    companion object {
        fun of(context: Context, prefs: Prefs): WidgetLook {
            fun side(dark: Boolean) = Side(vitaColors(context, prefs[if (dark) AppearancePrefs.darkTint else AppearancePrefs.lightTint], dark, prefs[AppearancePrefs.saturation] / 100f), waveNow(context, prefs[WavePrefs.waves], dark))
            val mode = prefs[AppearancePrefs.mode]
            val day = side(mode == ThemeMode.Dark)
            return WidgetLook(day, if (mode == ThemeMode.System) side(true) else day, prefs[DevicePrefs.showUsageConsumed])
        }

        /** Whatever a look is made of, as one value that changes with it. */
        fun settings(prefs: Prefs): Flow<List<Any>> = combine(
            combine(prefs.flow(AppearancePrefs.mode), prefs.flow(AppearancePrefs.lightTint), prefs.flow(AppearancePrefs.darkTint), prefs.flow(AppearancePrefs.saturation)) { mode, light, dark, saturation -> listOf<Any>(mode, light, dark, saturation) },
            prefs.flow(WavePrefs.waves), prefs.flow(DevicePrefs.showUsageConsumed),
        ) { colors, waves, used -> colors + waves + used }.distinctUntilChanged()
    }
}

private val LocalLook = staticCompositionLocalOf<WidgetLook> { error("no look") }
private val LocalStills = staticCompositionLocalOf<Stills> { error("no stills") }
internal val look: WidgetLook @Composable get() = LocalLook.current

@Composable
internal fun WidgetTheme(look: WidgetLook, stills: Stills, content: @Composable () -> Unit) = GlanceTheme { CompositionLocalProvider(LocalLook provides look, LocalStills provides stills, content = content) }

@Composable
internal fun tone(of: (WidgetLook.Side) -> Color): ColorProvider = ColorProvider(day = of(look.day), night = of(look.night))

@Composable
internal fun style(size: Float, weight: FontWeight = FontWeight.Normal, color: (WidgetLook.Side) -> Color = { it.colors.ink }) =
    TextStyle(color = tone(color), fontSize = Ruler(LocalContext.current).fitted(size).sp, fontWeight = weight)

internal val Muted: (WidgetLook.Side) -> Color = { it.colors.muted }
internal val Asks: (WidgetLook.Side) -> Color = { it.asks }
internal val Rose: (WidgetLook.Side) -> Color = { it.colors.rose }

/** How much room words take, in dp. A widget keeps its place on the home screen, so its words grow less than those in the app. */
internal class Ruler(private val context: Context) {
    private val metrics = context.resources.displayMetrics
    private val scale = context.resources.configuration.fontScale
    private val growth = scale.coerceAtMost(1.3f)

    fun fitted(size: Float) = size * growth / scale

    /** How tall a line of [size] is. */
    fun line(size: Float) = size * growth * 1.21f

    /** The first of [words] that one line of [size] has room for. */
    fun first(words: List<String>, size: Float, width: Float): String? = words.firstOrNull { lines(it, size, width) == 1 }

    /** How many lines [words] take in a room [width] dp wide. The launcher's letters may be a little wider than the ones measured here. */
    fun lines(words: String, size: Float, width: Float): Int {
        val paint = TextPaint().apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fitted(size), metrics); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        return StaticLayout.Builder.obtain(words, 0, words.length, paint, (width * 0.94f * metrics.density).toInt().coerceAtLeast(1)).build().lineCount
    }

    /** [words] as large as they can be: rather a little smaller on one line than on two, and on one more than [most] only once it cannot be smaller than [least]. */
    fun fit(words: String, largest: Float, width: Float, /** How high it may be. */ room: Float, most: Int, least: Float = 13f, /** Not a name, which may be cut. */ whole: Boolean = true): Headline {
        fun down(to: Float, lines: Int): Float? = generateSequence(largest) { it - 1f }.takeWhile { it >= to }.firstOrNull { size -> lines(words, size, width).let { it <= lines && it * line(size) <= room } }
        val size = down(maxOf(largest * 0.74f, least), 1) ?: down(least, most) ?: least
        return lines(words, size, width).coerceAtMost(if (whole && size == least) most + 1 else most).coerceAtMost((room / line(size)).toInt()).coerceAtLeast(1).let { Headline(words, size, it, it * line(size)) }
    }
}

internal class Headline(val words: String, val size: Float, val lines: Int, val high: Float)

/** Words keep this distance from every side. */
internal const val Edge = 16f

/** Lower than this a widget has a headline and one line, and no rows. */
internal const val Low = 150f

/** From this width on rows stand in two columns, or a name and its value would be too far apart. */
internal const val Broad = 560f
internal const val Between = 28f

internal fun headlineSize(size: DpSize): Float {
    val width = size.width.value
    val height = size.height.value
    return if (width >= Broad && height >= 400) 34f else if (width >= 340 && height >= 280) 28f else if (width >= 240) 24f else 20f
}

/** What rows leave to the wave, so that it is always the first thing to be seen where there is room for rows at all. */
internal fun waveLeast(height: Float) = 30f + (height - Low) * 0.13f

/** Where the wave is, from the upper edge in dp. */
internal class WaveRoom(val top: Float, val high: Float) {
    companion object {
        /** So much of the wave's height is above its words. */
        private const val Above = 0.65f

        /** Above words that are [tall] at the lower edge. With much room it stands in the middle of it and does not grow without end. */
        fun above(tall: Float, size: DpSize): WaveRoom? {
            val free = size.height.value - Edge - tall
            if (free < 22f) return null
            val high = minOf(free / Above, size.height.value, maxOf(150f, size.width.value * 1.1f))
            return WaveRoom(((free - high * 0.92f) / 2).coerceAtLeast(0f), high)
        }
    }
}

/** One still wave and everything that makes it look as it does. */
internal data class WaveStillOf(val look: WaveLook, val dark: Boolean, val energy: Float, val waits: Boolean, val width: Int, val height: Int, val density: Float, val mirrored: Boolean)

/** The waves that were drawn last. Drawing one takes too long for the main thread, on which widgets are put together. */
internal class Stills(/** Draws at once what is missing. */ private val now: Boolean = false) {
    private val known = Spare.of(LruCache<WaveStillOf, Bitmap>(6))

    fun atHand(one: WaveStillOf): Bitmap? = known[one] ?: if (now) draw(one) else null
    fun draw(one: WaveStillOf): Bitmap = known[one] ?: waveStill(one.look, one.dark, one.energy, one.waits, one.width, one.height, one.density, one.mirrored).also { known.put(one, it) }

    /** Draws the waves of a [frame] before it is shown, so that it never appears without. */
    suspend fun prepare(context: Context, look: WidgetLook, frame: FramePlan, size: DpSize) = withContext(Dispatchers.Default) { waves(context, look, frame, size).forEach(::draw) }

    companion object {
        /** A widget goes to the launcher with all its pictures, by day and by night and for every way the phone can be held. */
        private const val MostPixels = 500_000f

        fun waves(context: Context, look: WidgetLook, frame: FramePlan, size: DpSize): List<WaveStillOf> {
            val room = frame.wave ?: return emptyList()
            val width = size.width.value
            val density = minOf(context.resources.displayMetrics.density, sqrt(MostPixels / (width * room.high)))
            val mirrored = context.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
            return look.sides.map { WaveStillOf(it.wave, it.colors.dark, frame.energy, frame.waits, (width * density).toInt().coerceAtLeast(1), (room.high * density).toInt().coerceAtLeast(1), density, mirrored) }
        }
    }
}

/** [parts] one after the other, for whoever hears them. Some end like a sentence already. */
internal fun readOut(parts: List<String?>): String = parts.filterNotNull().filter { it.isNotBlank() }.joinToString(". ") { it.trimEnd('.', '。') }

/** What is the same in both widgets: words at the lower edge, and above them the wave with what it measures. */
internal class FramePlan(val link: String, /** All that cannot be touched by itself, since a screen reader reads this in its place. */ val spoken: String, /** How high the words are, in dp. */ val tall: Float, val wave: WaveRoom?, val energy: Float, val waits: Boolean)

@Composable
internal fun Frame(plan: FramePlan, content: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().background(tone { it.colors.ground }).cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .clickable(open(plan.link)).semantics { contentDescription = plan.spoken },
    ) {
        if (plan.wave != null) {
            val stills = LocalStills.current
            val wanted = Stills.waves(context, look, plan, LocalSize.current)
            // They are held here once they are drawn: what is kept for others may be gone again when it is asked for.
            val ready = remember(wanted) { mutableStateOf(wanted.mapNotNull(stills::atHand).takeIf { it.size == wanted.size }) }
            // The last one stays, stretched, until the next one is drawn.
            val last = remember { arrayOf(emptyList<Bitmap>()) }
            if (ready.value == null) LaunchedEffect(wanted) { ready.value = withContext(Dispatchers.Default) { wanted.map(stills::draw) } }
            val pictures = ready.value?.also { last[0] = it } ?: last[0]
            if (pictures.isNotEmpty()) Column(GlanceModifier.fillMaxWidth().padding(top = plan.wave.top.dp)) { Still(pictures.first(), pictures.last(), GlanceModifier.fillMaxWidth().height(plan.wave.high.dp)) }
        }
        Column(GlanceModifier.fillMaxSize().padding(Edge.dp)) {
            Spacer(GlanceModifier.defaultWeight())
            content()
        }
    }
}

@Composable
internal fun open(link: String): Action = actionStartActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, link.toUri(), LocalContext.current, MainActivity::class.java))

/** A picture of its own for a light and for a dark home screen. The launcher changes them by itself. */
@Composable
internal fun Still(day: Bitmap, night: Bitmap, modifier: GlanceModifier) {
    val views = RemoteViews(LocalContext.current.packageName, R.layout.widget_still)
    if (day === night) views.setImageViewBitmap(R.id.widget_still, day)
    else views.setIcon(R.id.widget_still, "setImageIcon", android.graphics.drawable.Icon.createWithBitmap(day), android.graphics.drawable.Icon.createWithBitmap(night))
    AndroidRemoteViews(views, modifier)
}

/** How long something has been going on. The launcher counts by itself while somebody looks, and nobody else wakes for it. */
@Composable
internal fun Clock(since: Long, runs: Boolean, size: Float) {
    val views = RemoteViews(LocalContext.current.packageName, R.layout.widget_clock)
    val gone = (System.currentTimeMillis() - since).coerceAtLeast(0)
    views.setChronometer(R.id.widget_clock, SystemClock.elapsedRealtime() - gone, null, runs)
    views.setTextViewTextSize(R.id.widget_clock, TypedValue.COMPLEX_UNIT_SP, Ruler(LocalContext.current).fitted(size))
    views.setColorInt(R.id.widget_clock, "setTextColor", look.day.colors.muted.toArgb(), look.night.colors.muted.toArgb())
    AndroidRemoteViews(views)
}

/** [blocks] below each other, in [columns] that are read one after the other. */
@Composable
internal fun <T> InColumns(blocks: List<T>, columns: Int, block: @Composable (T) -> Unit) {
    if (columns == 1) return Stacked(blocks, GlanceModifier.fillMaxWidth(), block)
    Row(GlanceModifier.fillMaxWidth()) {
        blocks.chunked(perColumn(blocks.size, columns)).let { parts -> parts + List(columns - parts.size) { emptyList() } }.forEachIndexed { index, part ->
            if (index > 0) Spacer(GlanceModifier.width(Between.dp))
            Stacked(part, GlanceModifier.defaultWeight(), block)
        }
    }
}

internal fun perColumn(count: Int, columns: Int) = (count + columns - 1) / columns

/** Glance shows no more than ten things in one column and leaves out the rest without a word. */
@Composable
private fun <T> Stacked(blocks: List<T>, modifier: GlanceModifier, block: @Composable (T) -> Unit) = Column(modifier) {
    blocks.chunked(8).forEach { some -> Column(GlanceModifier.fillMaxWidth()) { some.forEach { block(it) } } }
}

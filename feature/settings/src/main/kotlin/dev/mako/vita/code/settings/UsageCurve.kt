package dev.mako.vita.code.settings

import android.graphics.BlurMaskFilter
import android.graphics.ComposeShader
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Shader
import android.icu.text.RelativeDateTimeFormatter
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.data.timePattern
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.kit.Meant
import dev.mako.vita.code.ui.kit.awaitMeant
import dev.mako.vita.code.ui.kit.slideOn
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.strand.LiveLight
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.LimitStory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** The moment a finger asks about, as a share of the time between two resets. Null while nobody asks. */
@Stable
class Asked {
    var at by mutableStateOf<Float?>(null)
}

/** What was or may be left at one moment. */
class AskedValue(val time: Long, val left: Double, /** The least and the most, for a time to come. */ val between: Pair<Double, Double>?, val sure: Boolean)

fun LimitStory.at(share: Float): AskedValue? {
    // Nobody points at a minute. Whole hours, and quarters of one in a short limit.
    val grain = if (until - from <= 36 * 3_600_000L) 15 * 60_000L else 3_600_000L
    val time = ((from + ((until - from) * share.toDouble()).toLong() + grain / 2) / grain * grain).coerceIn(from, until)
    leftAt(time)?.let { return AskedValue(time, it.left, null, it.sure) }
    val ahead = forecast ?: return null
    return AskedValue(time, ahead.leftAt(time), ahead.leftAt(time, -1.0) to ahead.leftAt(time, 1.0), sure = false)
}

private fun LimitStory.share(time: Long): Float = ((time - from).toDouble() / (until - from)).toFloat()

/** Whether there is something to see: a pace, or that nothing was used. In the first minutes there would only be a dot. */
internal val LimitStory.drawn: Boolean get() = forecast != null || left >= 1.0

/** When nothing is left: that is now, or at this pace later on. Null when it lasts. */
internal fun LimitStory.emptyAt(now: Long): Long? = if (left < 0.005) at else runsOut?.takeIf { it > now }

/**
 * Everything the picture shows, in numbers that glide one by one into those of another account. Times are shares of the
 * way between two resets, heights are what is left.
 */
internal object CurveOf {
    /** So many heights at even steps make the past, and these stand behind them. */
    const val Points = 97
    const val Now = Points
    /** Where the line ahead ends. */
    const val EndAt = Points + 1
    const val End = Points + 2
    /** Where it would end with the most and with the least use that is likely. */
    const val LowAt = Points + 3
    const val Low = Points + 4
    const val HighAt = Points + 5
    const val High = Points + 6
    /** How much there is of the line ahead, of the light around it, and of the ring where nothing is left. */
    const val Ahead = Points + 7
    const val Cone = Points + 8
    const val Ring = Points + 9
    /** 1 when it counts up what was used. */
    const val Rising = Points + 10
    const val Size = Points + 11

    fun story(story: LimitStory, now: Long, showUsed: Boolean) = FloatArray(Size).also { all ->
        for (i in 0 until Points) all[i] = (story.leftAt(story.from + (story.at - story.from) * i / (Points - 1))?.left ?: story.left).toFloat()
        // Corners are only an accident of when it was read. Mixing neighbours never leads above or below them.
        repeat(9) {
            var before = all[0]
            for (i in 1 until Points - 1) {
                val here = all[i]
                all[i] = (before + 2 * here + all[i + 1]) / 4
                before = here
            }
        }
        all[Now] = story.share(story.at)
        val empty = story.emptyAt(now)
        // A pace that should have ended by now was wrong, and a full limit nobody uses stays full.
        val ahead = story.forecast?.takeIf { empty != null || (it.runsOut ?: Long.MAX_VALUE) > now }
        all[EndAt] = if (empty != null) story.share(empty) else 1f
        all[End] = if (empty != null) 0f else (ahead?.end ?: story.left).toFloat()
        fun way(at: Int, height: Int, way: Double) {
            val end = ahead?.endOf(way) ?: all[End].toDouble()
            all[at] = if (end >= 0) 1f else lerp(all[Now], 1f, (story.left / (story.left - end)).toFloat())
            all[height] = end.coerceAtLeast(0.0).toFloat()
        }
        way(LowAt, Low, -1.0)
        way(HighAt, High, 1.0)
        all[Ahead] = if (story.left >= 0.005 && (ahead != null || story.left >= 1.0)) 1f else 0f
        all[Cone] = if (ahead != null) all[Ahead] else 0f
        all[Ring] = if (empty != null) 1f else 0f
        all[Rising] = if (showUsed) 1f else 0f
    }

    /** The line of the wave that was here before: across the whole screen, with nothing ahead. */
    fun line(rising: Float) = FloatArray(Size) { i -> if (i < Points) 0.78f + 0.035f * sin(i * 0.075f) else 0f }.also { all ->
        if (rising > 0.5f) for (i in 0 until Points) all[i] = 1f - all[i]
        all[Now] = 1.12f
        for (at in intArrayOf(EndAt, LowAt, HighAt)) all[at] = 1.12f
        for (height in intArrayOf(End, Low, High)) all[height] = all[Points - 1]
        all[Rising] = rising
    }

    /** The height of the past at a share of the way from the reset to now. */
    fun height(all: FloatArray, share: Float): Float {
        val at = share.coerceIn(0f, 1f) * (Points - 1)
        val low = at.toInt().coerceAtMost(Points - 2)
        return lerp(all[low], all[low + 1], at - low)
    }
}

/** A name below the picture, and its way there. */
private class Name(val key: Long, val text: TextLayoutResult, val color: Color, var x: Float) {
    var fromX = x
    var fromColor = color
    var seen = 1f
    var fromSeen = 1f

    /** How much of it is seen on the way. Those that go are gone before others come. */
    fun alpha(way: Float) = lerp(fromSeen, seen, if (seen < fromSeen) (way / 0.3f).coerceAtMost(1f) else if (seen > fromSeen) ((way - 0.8f) / 0.2f).coerceAtLeast(0f) else 1f)

    /** Stays where it is right now. */
    fun settle(way: Float) {
        seen = alpha(way)
        x = lerp(fromX, x, way)
        fromX = x; fromSeen = seen
    }
}

private class CurveMotion(first: FloatArray, still: Boolean) {
    var goal by mutableStateOf(first)
        private set
    private var from = if (still) first else CurveOf.line(first[CurveOf.Rising])
    private val way = Animatable(if (still) 1f else 0f)

    /** How far it is on its way. A spring may go beyond its end, but the curve never does. */
    val share get() = way.value.coerceIn(0f, 1f)
    val here = FloatArray(CurveOf.Size)
    var names = emptyList<Name>()
        private set
    private var settled = false

    /** What is seen right now. */
    fun follow() {
        val share = share
        for (i in here.indices) here[i] = lerp(from[i], goal[i], share)
    }

    private suspend fun start(at: FloatArray) {
        names.forEach { it.settle(share) }
        settled = true
        from = at
        way.snapTo(0f)
    }

    suspend fun to(next: FloatArray) {
        if (!next.contentEquals(goal)) {
            follow()
            start(here.copyOf())
            goal = next
        }
        way.animateTo(1f, Springs.passage())
    }

    /** The page has come, and the wave becomes the curve. */
    suspend fun come() {
        start(CurveOf.line(goal[CurveOf.Rising]))
        way.animateTo(1f, Springs.passage())
    }

    /** Names that were there go to their new place, others come and go. */
    fun place(next: List<Name>) {
        if (settled) {
            val old = names
            next.forEach { name ->
                val was = old.find { it.key == name.key }
                name.fromSeen = was?.seen ?: 0f
                if (was != null) { name.fromX = was.x; name.fromColor = was.color }
            }
            names = next + old.filter { one -> one.seen > 0.01f && next.none { it.key == one.key } }.onEach { it.seen = 0f }
            settled = false
        } else names = next
    }
}

/**
 * One limit from its last reset until now, and in a soft light where it leads until the next. It lies where other places
 * have the wave, and comes out of its line. A ring marks when nothing is left. A finger that slides over it asks about a
 * moment.
 */
@Composable
internal fun UsageCurve(story: LimitStory, now: Long, showUsed: Boolean, asked: Asked, label: String, rest: String, say: (AskedValue) -> String, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    val light = Vita.light
    val view = LocalView.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measurer = rememberTextMeasurer()
    val style = Vita.type.tiny.copy(fontFeatureSettings = "tnum")
    val today = stringResource(R.string.usage_today)
    val still = rememberStill()
    val shown = LocalTabShown.current
    val goal = remember(story, now, showUsed) { CurveOf.story(story, now, showUsed) }
    val motion = remember { CurveMotion(goal, still) }
    LaunchedEffect(shown) { if (shown && !still) motion.come() }
    // Also for the same numbers read anew: they end the movement that is under way, and it has to arrive all the same.
    LaunchedEffect(goal) { motion.to(goal) }
    val current by rememberUpdatedState(story)
    // Another limit is asked by itself, and the finger is listened to all the way through.
    val moment by rememberUpdatedState(asked)
    val steps = remember(story) { story.steps() }
    val tall = with(LocalDensity.current) { remember(style, this) { measurer.measure("0", style).size.height }.toDp() }
    Spacer(
        modifier.fillMaxWidth().height(Floor + tall + 26.dp)
            .semantics {
                contentDescription = label
                val at = asked.at
                stateDescription = at?.let(story::at)?.let(say) ?: rest
                progressBarRangeInfo = ProgressBarRangeInfo((at ?: story.share(story.at)) * steps, 0f..steps.toFloat(), steps - 1)
                setProgress { asked.at = (it / steps).coerceIn(0f, story.end()); true }
            }
            .pointerInput(rtl) {
                var step = -1
                fun ask(x: Float) {
                    val room = Room(size.width.toFloat(), current.share(current.at), this)
                    val share = room.shareAt(if (rtl) size.width - x else x).coerceIn(0f, current.end())
                    val next = (share * current.steps()).toInt()
                    if (next != step) Haptics.tick(view)
                    step = next
                    moment.at = share
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    when (awaitMeant(down)) {
                        Meant.Slide -> {
                            slideOn(down) { ask(it.position.x) }
                            // Lifting the finger gives the page back to now.
                            moment.at = null
                        }
                        Meant.Touch -> if (moment.at == null) ask(down.position.x) else moment.at = null
                        Meant.Nothing -> Unit
                    }
                    step = -1
                }
            }
            .drawWithCache {
                val ink = CurveInk(size, colors, light, this)
                val target = motion.goal
                val room = Room(size.width, target[CurveOf.Now], this)
                motion.place(names(story, now, room, 8.dp.toPx(), today, colors) { measurer.measure(it, style, maxLines = 1) })
                val floor = Floor.toPx()
                onDrawBehind {
                    motion.follow()
                    val way = motion.share
                    scale(if (rtl) -1f else 1f, 1f) { with(ink) { draw(motion.here, asked.at?.let { at -> at to story.at(at) }) } }
                    for (name in motion.names) {
                        val alpha = name.alpha(way)
                        if (alpha < 0.01f) continue
                        val x = lerp(name.fromX, name.x, way)
                        drawText(name.text, lerp(name.fromColor, name.color, way), Offset(if (rtl) size.width - x - name.text.size.width else x, floor + 12.dp.toPx()), alpha = alpha)
                    }
                }
            },
    )
}

/** Where everything is left, and where nothing is. */
private val Top = 12.dp
private val Floor = 154.dp

/** The way ahead ends where the text of the page does. */
private val Side = 24.dp

/** Places across the picture. Right after a reset now still keeps so far from the edge that its dot is whole. */
private class Room(val width: Float, private val now: Float, density: Density) {
    private val end = width - with(density) { Side.toPx() }
    val here = (now * end).coerceAtLeast(with(density) { 14.dp.toPx() })

    fun x(share: Float) = if (share <= now) (if (now <= 0f) here else share / now * here) else here + (share - now) / (1f - now) * (end - here)
    fun shareAt(x: Float) = if (x <= here) x / here * now else now + (x - here) / (end - here) * (1f - now)
}

/** The paints of the picture. Only what depends on where now is gets made again while it moves. */
private class CurveInk(private val size: Size, private val colors: VitaColors, private val light: LiveLight, private val within: Density) {
    private val dp = within.density
    private val top = Top.value * dp
    private val floor = Floor.value * dp
    private val glow = if (colors.dark) 1f else 0.6f
    private val past = android.graphics.Path()
    private val fall = android.graphics.Path()
    private val cone = android.graphics.Path()
    private val ahead = android.graphics.Path()
    private val halo = stroke(6f, 13f)
    private val shine = stroke(3f, 4f)
    private val line = stroke(2.2f, 0f)
    private val dots = stroke(2f, 0f).apply { pathEffect = DashPathEffect(floatArrayOf(1.5f * dp, 5f * dp), 0f); color = light.crest.toArgb() }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(9f * dp, BlurMaskFilter.Blur.NORMAL) }
    private val round = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, 20f * dp, light.body.copy(alpha = 0.36f * glow).toArgb(), light.body.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP) }
    private val down = LinearGradient(0f, top, 0f, floor, intArrayOf(light.body.copy(alpha = 0.3f * glow).toArgb(), light.body.copy(alpha = 0.09f * glow).toArgb(), light.body.copy(alpha = 0.015f).toArgb()), floatArrayOf(0f, 0.75f, 1f), Shader.TileMode.CLAMP)
    private val along = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(light.end.copy(alpha = 0.6f).toArgb(), light.body.toArgb(), light.crest.toArgb()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    private val matrix = Matrix()
    private var lastNow = Float.NaN
    private var lastEnd = Float.NaN
    private var lastArea = Float.NaN

    private fun stroke(wide: Float, blur: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = wide * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        if (blur > 0f) maskFilter = BlurMaskFilter(blur * dp, BlurMaskFilter.Blur.NORMAL)
    }

    /** [area] is how much the light ahead covers. The more unsure it is, the thinner it lies. */
    private fun aim(now: Float, end: Float, area: Float) {
        if (now != lastNow) {
            matrix.setScale(now, 1f)
            along.setLocalMatrix(matrix)
            for (paint in arrayOf(halo, shine, line)) paint.shader = along
            // The light below the line ends softly at now.
            val until = LinearGradient((now - 64f * dp).coerceAtLeast(0f), 0f, now, 0f, colors.ink.toArgb(), colors.ink.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP)
            body.shader = ComposeShader(down, until, PorterDuff.Mode.DST_IN)
        }
        if (now != lastNow || end != lastEnd || area != lastArea) {
            val strong = 0.5f * (1_500f * dp * dp / area.coerceAtLeast(1f)).pow(0.25f).coerceAtMost(1f)
            soft.shader = LinearGradient(now, 0f, end.coerceAtLeast(now + dp), 0f, light.body.copy(alpha = strong * glow).toArgb(), light.end.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP)
        }
        lastArea = area
        lastNow = now
        lastEnd = end
    }

    /** Draws from the left to the right. [asks] is the share of the time somebody asks about, with what is known of it. */
    fun DrawScope.draw(all: FloatArray, asks: Pair<Float, AskedValue?>?) {
        val room = Room(size.width, all[CurveOf.Now], within)
        val rising = all[CurveOf.Rising]
        fun y(left: Float) = floor - (floor - top) * lerp(left, 1f - left, rising)
        val now = room.here
        val nowY = y(all[CurveOf.Points - 1])
        val endX = room.x(all[CurveOf.EndAt])
        val endY = y(all[CurveOf.End])
        val farX = room.x(all[CurveOf.HighAt])
        val lowX = room.x(all[CurveOf.LowAt])
        val lowY = y(all[CurveOf.Low])
        val highY = y(all[CurveOf.High])
        aim(now, farX, abs((farX - now) * (lowY - nowY) - (lowX - now) * (highY - nowY)) / 2 + abs((farX - lowX) * (lowY - highY)) / 2)

        // Quadratics through the middles of the steps are round and never leave the points.
        past.rewind()
        // It begins outside, so that its glow does not end at the edge.
        past.moveTo(-24f * dp, y(all[0]))
        past.lineTo(0f, y(all[0]))
        for (i in 1 until CurveOf.Points - 1) {
            val x = now * i / (CurveOf.Points - 1)
            val next = now * (i + 1) / (CurveOf.Points - 1)
            past.quadTo(x, y(all[i]), (x + next) / 2, (y(all[i]) + y(all[i + 1])) / 2)
        }
        past.lineTo(now, nowY)
        fall.set(past)
        fall.lineTo(now, floor); fall.lineTo(-24f * dp, floor); fall.close()
        cone.rewind()
        cone.moveTo(now, nowY); cone.lineTo(farX, highY); cone.lineTo(farX, lowY); cone.lineTo(lowX, lowY); cone.close()
        ahead.rewind()
        ahead.moveTo(now, nowY); ahead.lineTo(endX, endY)

        val quiet = if (asks == null) 1f else 0.4f
        val hair = 1.dp.toPx()
        drawLine(colors.line, Offset(Side.toPx(), floor), Offset(size.width - Side.toPx(), floor), hair)
        // Used counts up to a limit, which then needs a line of its own.
        if (rising > 0f) drawLine(colors.line, Offset(Side.toPx(), top), Offset(size.width - Side.toPx(), top), hair, alpha = rising)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            soft.alpha = (255 * all[CurveOf.Cone]).toInt()
            if (soft.alpha > 0) {
                native.save()
                native.clipRect(0f, top - 12.dp.toPx() * (1f - rising), size.width, floor)
                native.drawPath(cone, soft)
                native.restore()
            }
            dots.alpha = (230 * all[CurveOf.Ahead]).toInt()
            if (dots.alpha > 0) native.drawPath(ahead, dots)
            native.drawPath(fall, body)
            halo.alpha = (52 * glow).toInt()
            shine.alpha = (80 * glow).toInt()
            native.drawPath(past, halo)
            native.drawPath(past, shine)
            native.drawPath(past, line)
            // Close to the ring there is no room for a dot, and where nothing is left there is only the ring.
            val apart = ((hypot(endX - now, endY - nowY) / dp - 5f) / 7f).coerceIn(0f, 1f)
            val dot = quiet * lerp(1f, apart, all[CurveOf.Ring])
            native.save()
            native.translate(now, nowY)
            round.alpha = (255 * dot).toInt()
            native.drawCircle(0f, 0f, 20f * dp, round)
            native.restore()
            drawCircle(if (colors.dark) light.crest else light.body, 4.2.dp.toPx(), Offset(now, nowY), alpha = dot)
        }
        // It comes when it is nearly at its place.
        val ring = all[CurveOf.Ring].pow(5)
        if (ring > 0f) {
            drawCircle(colors.ground, 4.4.dp.toPx(), Offset(endX, endY), alpha = ring)
            drawCircle(colors.amber, 4.4.dp.toPx(), Offset(endX, endY), alpha = ring, style = Stroke(2.dp.toPx()))
        }
        val value = asks?.second ?: return
        val askX = room.x(asks.first)
        val askY = y(if (value.between == null) CurveOf.height(all, asks.first / all[CurveOf.Now]) else value.left.toFloat())
        drawLine(colors.muted, Offset(askX, top), Offset(askX, floor), hair, alpha = 0.7f)
        value.between?.let { (least, most) -> drawLine(colors.ink, Offset(askX, y(least.toFloat())), Offset(askX, y(most.toFloat())), 3.dp.toPx(), StrokeCap.Round, alpha = 0.55f) }
        drawCircle(colors.ground, 8.dp.toPx(), Offset(askX, askY))
        drawCircle(colors.ink, 5.5.dp.toPx(), Offset(askX, askY))
    }
}

/** The farthest moment that can be asked about: the reset, or without a forecast the last known value. */
private fun LimitStory.end(): Float = if (forecast != null) 1f else share(at)

/** Steps of time a finger feels: hours of a session, quarters of a day in a week, days of a month. */
private fun LimitStory.steps(): Int = ((until - from).toDouble() / stepOf(until - from)).roundToInt().coerceIn(2, 60)

private fun stepOf(length: Long): Long = when {
    length <= 12 * 3_600_000L -> 15 * 60_000L
    length <= 3 * 86_400_000L -> 3_600_000L
    length <= 10 * 86_400_000L -> 6 * 3_600_000L
    else -> 86_400_000L
}

private const val NowKey = -1L
private const val EmptyKey = -2L

/**
 * The days below, or hours below a short limit. Today, or now, always stands there, and so does when nothing is left, in
 * amber. The others stand where they have room with a [gap], every second or third if need be.
 */
private fun names(story: LimitStory, now: Long, room: Room, gap: Float, today: String, colors: VitaColors, measure: (String) -> TextLayoutResult): List<Name> {
    val zone = ZoneId.systemDefault()
    val length = story.until - story.from
    val hours = length <= 36 * 3_600_000L
    val unit = if (hours) ChronoUnit.HOURS else ChronoUnit.DAYS
    fun format(pattern: String) = DateTimeFormatter.ofPattern(timePattern(pattern), Locale.getDefault())
    val format = format(if (hours) "j" else if (length <= 10 * 86_400_000L) "EEE" else "dMMM")
    fun begins(time: Long) = Instant.ofEpochMilli(time).atZone(zone).truncatedTo(unit)
    fun name(key: Long, text: String, color: Color, time: Long) = measure(text).let { Name(key, it, color, room.x(story.share(time)) - it.size.width / 2f) }

    val out = story.emptyAt(now)
    val all = generateSequence(begins(story.from)) { it.plus(1, unit) }.takeWhile { it.toInstant().toEpochMilli() < story.until }.mapNotNull { time ->
        val start = time.toInstant().toEpochMilli()
        // Of a day at the edge there may only be an hour or two.
        val first = maxOf(story.from, start)
        val last = minOf(story.until, time.plus(1, unit).toInstant().toEpochMilli())
        if (!hours && last - first < 12 * 3_600_000L && time != begins(now) && time != out?.let(::begins)) return@mapNotNull null
        // A day's name stands under the middle of what is seen of it, an hour's under its beginning.
        if (hours) name(start, time.format(format), colors.faint, start)
        else name(start, if (time == begins(now)) today else time.format(format), if (out != null && time == begins(out)) colors.amber else if (time == begins(now)) colors.ink else colors.faint, (first + last) / 2)
    }.toList()
    val here: Name?
    var empty: Name?
    if (hours) {
        val word = RelativeDateTimeFormatter.getInstance().format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW).replaceFirstChar { it.titlecase(Locale.getDefault()) }
        val gone = out != null && out <= now
        here = name(NowKey, word, if (gone) colors.amber else colors.ink, now)
        empty = out?.takeIf { !gone }?.let { name(EmptyKey, Instant.ofEpochMilli(it).atZone(zone).format(format("jmm")), colors.amber, it) }
    } else {
        here = all.find { it.key == begins(now).toInstant().toEpochMilli() }
        empty = out?.let { time -> all.find { it.key == begins(time).toInstant().toEpochMilli() } }?.takeIf { it !== here }
    }
    val edge = gap / 2
    fun Name.end() = x + text.size.width
    fun Name.inside() { x = x.coerceIn(edge, (room.width - edge - text.size.width).coerceAtLeast(edge)); fromX = x }
    here?.inside()
    empty?.let { one ->
        one.inside()
        // Beside today it may move over a little. Further off it would no longer stand below its ring.
        if (here != null && one.x < here.end() + gap) {
            val moved = here.end() + gap - one.x
            one.x += moved; one.fromX = one.x
            if (moved > one.text.size.width * 0.75f || one.end() > room.width - edge) empty = null
        }
    }
    val fixed = listOfNotNull(here, empty)
    val widest = all.maxOfOrNull { it.text.size.width } ?: return fixed
    val apart = (room.x(1f) - room.here) / ((story.until - story.at).toFloat() / if (hours) 3_600_000f else 86_400_000f)
    val every = generateSequence(1) { it + 1 }.first { it * apart >= widest + gap || it >= all.size }
    val anchor = all.indexOfFirst { it.key == begins(now).toInstant().toEpochMilli() }.coerceAtLeast(0)
    return fixed + all.filterIndexed { index, one ->
        (index - anchor) % every == 0 && one !in fixed && one.x >= edge && one.end() <= room.width - edge && fixed.none { one.x < it.end() + gap && it.x < one.end() + gap }
    }
}

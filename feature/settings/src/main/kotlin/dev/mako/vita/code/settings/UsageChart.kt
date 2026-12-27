package dev.mako.vita.code.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.kit.Meant
import dev.mako.vita.code.ui.kit.awaitMeant
import dev.mako.vita.code.ui.kit.slideOn
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.max
import kotlin.math.roundToInt

/** Values by column, with what stands below each, or null, and how to say one. [top] says the value above the one that shines. */
class Columns(val values: FloatArray, val names: List<String?>, val top: (Int) -> String, val say: (Int) -> String) {
    val peak = max(values.maxOrNull() ?: 0f, 1e-6f)
    val largest: Int get() = values.indices.maxByOrNull { values[it] } ?: 0
}

/** The columns that are shown, and those they come from. A change on the way begins where they stand now. */
private class ColumnMotion(first: Columns) {
    var columns by mutableStateOf(first)
        private set
    private var from = FloatArray(first.values.size)
    val way = Animatable(0f)

    /** The one that shines, the one before it, and how far the light has gone over. */
    var bright = -1
        private set
    var before = -1
        private set
    val light = Animatable(1f)

    fun height(slot: Int): Float = lerp(from[slot], columns.values[slot] / columns.peak, way.value).coerceAtLeast(0f)

    suspend fun to(next: Columns) {
        if (next !== columns) {
            // Another period has another number of columns. Each begins as high as it was at its place.
            val here = FloatArray(columns.values.size, ::height)
            from = FloatArray(next.values.size) { slot -> if (here.isEmpty()) 0f else here[((slot + 0.5f) / next.values.size * here.size).toInt().coerceIn(0, here.lastIndex)] }
            way.snapTo(0f)
            columns = next
        }
        way.animateTo(1f, Springs.spatial())
    }

    suspend fun shine(slot: Int) {
        if (slot == bright) return
        before = bright
        bright = slot
        light.snapTo(if (before < 0) 1f else 0f)
        light.animateTo(1f, Springs.quick())
    }
}

/**
 * Slim columns, all of them gray but one: the one under the finger, or else the largest. It is the one the eye goes to
 * anyway, and its number says how much the others are, so there is no axis.
 */
@Composable
internal fun SlimColumns(columns: Columns, picked: Int?, label: String, modifier: Modifier = Modifier, height: Dp = 170.dp, onPick: (Int?) -> Unit) {
    val colors = Vita.colors
    val light = Vita.light
    val view = LocalView.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measurer = rememberTextMeasurer()
    val nameStyle = Vita.type.tiny.copy(fontFeatureSettings = "tnum")
    val valueStyle = Vita.type.label.copy(fontFeatureSettings = "tnum", color = colors.ink)
    val current by rememberUpdatedState(picked)
    val pick by rememberUpdatedState(onPick)
    val motion = remember { ColumnMotion(columns) }
    val bright = (picked ?: columns.largest).coerceIn(0, columns.values.lastIndex.coerceAtLeast(0))
    LaunchedEffect(columns) { motion.to(columns) }
    LaunchedEffect(columns.values.size, bright) { motion.shine(bright) }
    Spacer(
        modifier.fillMaxWidth().height(height)
            .semantics {
                contentDescription = label
                val last = columns.values.lastIndex
                if (last >= 0) {
                    stateDescription = columns.say(bright)
                    progressBarRangeInfo = ProgressBarRangeInfo(bright.toFloat(), 0f..last.toFloat().coerceAtLeast(1f), (last - 1).coerceAtLeast(0))
                    setProgress { onPick(it.roundToInt().coerceIn(0, last)); true }
                }
            }
            .pointerInput(columns.values.size, rtl) {
                val count = columns.values.size
                if (count == 0) return@pointerInput
                fun at(x: Float) = ((if (rtl) size.width - x else x) / size.width * count).toInt().coerceIn(0, count - 1)
                fun set(x: Float) {
                    val next = at(x)
                    if (next != current) {
                        Haptics.tick(view)
                        pick(next)
                    }
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    when (awaitMeant(down)) {
                        Meant.Slide -> {
                            slideOn(down) { set(it.position.x) }
                            // Lifting the finger gives the whole period back.
                            pick(null)
                        }
                        Meant.Touch -> if (at(down.position.x) == current) pick(null) else set(down.position.x)
                        Meant.Nothing -> Unit
                    }
                }
            }
            .drawWithCache {
                val shown = motion.columns
                val count = shown.values.size.coerceAtLeast(1)
                val names = shown.names.map { name -> name?.let { measurer.measure(it, nameStyle, maxLines = 1) } }
                val values = HashMap<Int, TextLayoutResult>()
                val line = measurer.measure("0", valueStyle).size.height
                val high = line + 8.dp.toPx()
                val base = size.height - measurer.measure("0", nameStyle).size.height - 12.dp.toPx()
                val step = size.width / count
                val wide = minOf(10.dp.toPx(), step * 0.58f)
                val gray = lerp(colors.ground, colors.ink, 0.22f)
                val lit = Brush.verticalGradient(0f to light.crest, 0.25f to light.body, 1f to light.end, startY = high, endY = base)
                val placed = placeNames(names, step, size.width, 6.dp.toPx())
                fun x(slot: Int) = (slot + 0.5f).let { if (rtl) count - it else it } * step
                onDrawBehind {
                    fun column(slot: Int, tall: Float, shine: Float) {
                        val at = x(slot)
                        val corner = CornerRadius(wide / 2)
                        if (shine < 1f) drawRoundRect(gray, Offset(at - wide / 2, base - tall), Size(wide, tall), corner)
                        if (shine <= 0f) return
                        // Soft light around it, without a blur. It ends before the next column.
                        val breath = minOf(5.dp.toPx(), (step - wide) * 0.6f)
                        for (ring in 5 downTo 1) {
                            val more = ring / 5f * breath
                            drawRoundRect(light.body, Offset(at - wide / 2 - more, base - tall - more), Size(wide + more * 2, tall + more * 2), CornerRadius(wide / 2 + more), alpha = shine * (if (colors.dark) 0.05f else 0.03f))
                        }
                        drawRoundRect(lit, Offset(at - wide / 2, base - tall), Size(wide, tall), corner, alpha = shine)
                    }
                    var top = base
                    for (slot in shown.values.indices) {
                        val share = motion.height(slot)
                        // Whatever was used is seen, and nothing is nothing.
                        val tall = if (share <= 0f) 0f else max(share * (base - high), wide)
                        val shine = if (slot == motion.bright) motion.light.value else if (slot == motion.before) 1f - motion.light.value else 0f
                        if (slot == motion.bright) top = base - tall
                        if (tall > 0f) column(slot, tall, shine.coerceIn(0f, 1f))
                    }
                    placed.forEach { (slot, at) ->
                        val name = names[slot]!!
                        drawText(name, if (slot == motion.bright) colors.ink else colors.faint, Offset(if (rtl) size.width - at - name.size.width else at, base + 10.dp.toPx()))
                    }
                    val slot = motion.bright
                    if (slot !in shown.values.indices || shown.values[slot] <= 0f) return@onDrawBehind
                    val value = values.getOrPut(slot) { measurer.measure(shown.top(slot), valueStyle, maxLines = 1) }
                    drawText(value, topLeft = Offset((x(slot) - value.size.width / 2f).coerceIn(0f, max(0f, size.width - value.size.width)), top - line - 7.dp.toPx()), alpha = motion.light.value.coerceIn(0f, 1f))
                }
            },
    )
}

/** Where the names below the columns stand. Without room for all of them it is every second or third, counted from the last. */
private fun placeNames(names: List<TextLayoutResult?>, step: Float, width: Float, gap: Float): List<Pair<Int, Float>> {
    val named = names.indices.filter { names[it] != null }.reversed()
    fun place(slot: Int) = names[slot]!!.size.width.let { wide -> ((slot + 0.5f) * step - wide / 2f).coerceIn(0f, max(0f, width - wide)) }
    for (every in 1..named.size) {
        val some = named.filterIndexed { at, _ -> at % every == 0 }.map { it to place(it) }
        if (some.zipWithNext().all { (after, before) -> before.second + names[before.first]!!.size.width + gap <= after.second }) return some
    }
    return emptyList()
}

private val Grays = floatArrayOf(0f, 0.32f, 0.5f, 0.64f, 0.75f)

class Slice(val label: String, val value: Double, val shown: String)

/** Parts of a whole on one line, with their names below it. */
@Composable
fun ShareLine(title: String?, slices: List<Slice>, modifier: Modifier = Modifier) {
    val present = slices.filter { it.value > 0 }
    val sum = present.sumOf { it.value }
    // Each part keeps its gray also where another one is missing.
    val ink = Vita.colors.ink
    val ground = Vita.colors.sheet
    val colors = present.map { lerp(ink, ground, Grays[slices.indexOf(it).coerceAtMost(Grays.lastIndex)]) }
    dev.mako.vita.code.ui.kit.Rows(modifier.padding(top = 12.dp), title) {
        Spacer(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp).height(10.dp).drawBehind {
                val gap = 2.dp.toPx()
                val room = size.width - gap * (present.size - 1)
                var x = 0f
                present.forEachIndexed { index, slice ->
                    val width = (slice.value / sum * room).toFloat().coerceAtLeast(2.dp.toPx())
                    drawRoundRect(colors[index], Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x - width else x, 0f), Size(width, size.height), CornerRadius(3.dp.toPx()))
                    x += width + gap
                }
            },
        )
        present.forEachIndexed { index, slice -> KeyRow(slice.label, percent(slice.value / sum), slice.shown, colors[index]) }
    }
}

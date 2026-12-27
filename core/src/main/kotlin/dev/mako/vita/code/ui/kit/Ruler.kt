package dev.mako.vita.code.ui.kit

import android.view.View
import androidx.collection.MutableIntObjectMap
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.keyRing
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How long a line of the ruler is, and how firm it feels. */
enum class Mark { Small, Quarter, Whole }

/** What a ruler measures: [size] marks, the value [at] each, how much [weight] it has and the [label] under it. */
class Scale<T>(val size: Int, val at: (Int) -> T, val weight: (Int) -> Mark, val label: (Int) -> String?)

/**
 * A scale that is pulled under a fixed needle. It can be thrown, comes to rest on a mark and ticks at each one
 * that passes. [describe] says a value for a screen reader. [between] is how far past the mark a value typed by
 * hand lies, from -0.5 to 0.5. With [paint] every mark has the color it leads to.
 */
@Composable
fun <T> Ruler(scale: Scale<T>, index: Int, modifier: Modifier = Modifier, between: Float = 0f, paint: ((Int) -> Color)? = null, describe: (T) -> String, onChange: (Int) -> Unit) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val state = remember { RulerState(scope, view, index + between) }
    val step = with(LocalDensity.current) { MarkStep.toPx() }
    val measurer = rememberTextMeasurer(0)
    val style = Vita.type.label.copy(fontFeatureSettings = "tnum")
    val labels = remember(measurer, style, scale) { Labels(measurer, style, scale.label) }
    val colors = Vita.colors
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    SideEffect {
        state.size = scale.size
        state.weight = scale.weight
        state.onChange = onChange
    }
    LaunchedEffect(index, between, scale.size) { state.show(index, between) }
    // One without words under its marks is as low as its needle.
    val worded = remember(scale) { (0 until minOf(scale.size, 8)).any { scale.label(it) != null } }
    val high = with(LocalDensity.current) { 47.dp + if (worded) Vita.type.label.lineHeight.toDp() + 6.dp else 0.dp }
    val source = remember { MutableInteractionSource() }
    Spacer(
        modifier.fillMaxWidth().height(high)
            .semantics {
                stateDescription = describe(scale.at(index.coerceIn(0, scale.size - 1)))
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..(scale.size - 1).toFloat(), (scale.size - 2).coerceAtLeast(0))
                setProgress { to -> state.go(to.roundToInt()); true }
            }
            .onKeyEvent {
                val by = when (it.key) { Key.DirectionRight -> -forward; Key.DirectionLeft -> forward; else -> return@onKeyEvent false }
                if (it.type == KeyEventType.KeyDown) state.go(state.nearest + by.toInt())
                true
            }.keyRing(source).focusable(interactionSource = source)
            .sideways(
                step to forward, onTouch = { state.go((state.at + (it.x - state.wide / 2f) / step * -forward).roundToInt()) },
                onStart = { state.hold() }, onStop = { state.throwOn((it ?: 0f) * forward / step) },
            ) { state.pull(it * forward / step) }
            .onSizeChanged { state.wide = it.width }.drawBehind { drawRuler(state, labels, colors, step, -forward, paint) },
    )
}

private val MarkStep = 13.dp

@Stable
private class RulerState(private val scope: CoroutineScope, private val view: View, start: Float) {
    var at by mutableFloatStateOf(start)
    var size = Int.MAX_VALUE
    var wide = 0
    var weight: (Int) -> Mark = { Mark.Small }
    var onChange: (Int) -> Unit = {}
    private var job: Job? = null

    /** Whether a finger, a key or a screen reader moves it, also while it still runs from that. */
    private var own = false

    /** The marks that movement has told so far. They come back through the caller, some of them late. */
    private var low = 0
    private var high = -1
    private var wanted = start.roundToInt()
    private var beside = start - wanted
    private var told = start.roundToInt()
    private var ticked = 0L
    val nearest get() = at.roundToInt().coerceIn(0, size - 1)

    fun hold() {
        job?.cancel()
        mine()
    }

    private fun mine() {
        if (own) return
        own = true
        low = told
        high = told
    }

    /** Past its ends the ruler gives way less and less. */
    fun pull(by: Float) {
        val over = if (at < 0f) -at else if (at > size - 1) at - (size - 1) else 0f
        put(at + by / (1f + over * 1.2f))
    }

    private fun put(to: Float) {
        at = to
        val now = nearest
        if (now == told) return
        val firm = weight(now) == Mark.Whole || (minOf(now, told)..maxOf(now, told)).let { it.last - it.first < 9 && it.drop(if (now > told) 1 else 0).any { mark -> weight(mark) == Mark.Whole } }
        told = now
        low = minOf(low, now)
        high = maxOf(high, now)
        onChange(now)
        // The motor can't tell marks apart that pass faster than this.
        val time = System.nanoTime()
        if (firm || now == 0 || now == size - 1 || time - ticked > 22_000_000) {
            ticked = time
            if (now == 0 || now == size - 1) Haptics.end(view) else Haptics.mark(view, firm)
        }
    }

    /** Slows down by itself and ends exactly on a mark. */
    fun throwOn(speed: Float) {
        val free = at + speed / Drag
        val aim = free.roundToInt().coerceIn(0, size - 1).toFloat()
        val way = aim - at
        // Pushed towards its aim with enough speed it only has to slow down. Anything else needs a spring.
        if (abs(speed) < 6f || way * speed <= 0f || abs(speed / way) !in Drag * 0.5f..Drag * 4f) return spring(aim, speed)
        val drag = speed / way
        var time = 0f
        run { seconds ->
            time += seconds
            val left = way * exp(-drag * time)
            put(if (abs(left) < 0.01f) aim else aim - left)
            abs(left) < 0.01f
        }
    }

    private fun spring(aim: Float, speed: Float) {
        mine()
        val follow = Follow(at).also { it.speed = speed }
        run { seconds -> follow.step(aim, 18f, seconds, 0.004f).also { put(follow.at) } }
    }

    /** To a mark the user asked for by a tap, a key or a screen reader. */
    fun go(to: Int) = spring(to.coerceIn(0, size - 1).toFloat(), 0f)

    /** Somebody else chose. The marks fly by without a sound, and a far way is cut short. */
    fun show(index: Int, between: Float) {
        wanted = index
        beside = between
        val aim = index + between
        if (own && index in low..high || abs(at - aim) < 0.01f) return
        own = false
        told = index
        if (abs(aim - at) > Far) at = aim - if (aim > at) Far else -Far
        val follow = Follow(at)
        run { seconds -> follow.step(aim, 14f, seconds, 0.004f).also { at = follow.at } }
    }

    private fun run(step: (Float) -> Boolean) {
        job?.cancel()
        job = scope.launch {
            frames(step = step)
            if (!own) return@launch
            // Whoever chose something else meanwhile is heard now.
            repeat(2) { withFrameNanos { } }
            own = false
            show(wanted, beside)
        }
    }

    private companion object {
        const val Drag = 3.4f
        const val Far = 60f
    }
}

private class Labels(private val measurer: TextMeasurer, private val style: TextStyle, private val of: (Int) -> String?) {
    private val made = MutableIntObjectMap<TextLayoutResult?>()

    operator fun get(index: Int): TextLayoutResult? {
        if (index in made) return made[index]
        if (made.size > 160) made.clear()
        return of(index)?.let { measurer.measure(it, style, maxLines = 1, softWrap = false) }.also { made[index] = it }
    }
}

private fun DrawScope.drawRuler(state: RulerState, labels: Labels, colors: VitaColors, step: Float, forward: Float, paint: ((Int) -> Color)?) {
    val middle = size.width / 2
    val reach = middle / step
    val at = state.at
    val wide = (if (paint == null) 1.6.dp else 4.dp).toPx()
    val round = CornerRadius(wide / 2)
    val top = 8.dp.toPx()
    val under = 47.dp.toPx()
    for (index in maxOf(0, floor(at - reach).toInt() - 3)..minOf(state.size - 1, ceil(at + reach).toInt() + 3)) {
        val away = abs(index - at)
        val x = middle + (index - at) * step * forward
        val high = when (state.weight(index)) { Mark.Small -> 8.dp; Mark.Quarter -> 13.dp; Mark.Whole -> 26.dp }.toPx()
        drawRoundRect(paint?.invoke(index) ?: colors.ink, Offset(x - wide / 2, top), Size(wide, high), round, alpha = if (paint == null) (1f - away / reach).coerceIn(0f, 1f) * 0.88f else ((1f - away / reach) * 2.4f).coerceIn(0f, 1f))
        val label = labels[index] ?: continue
        // The hour takes the ink as it reaches the needle.
        drawText(label, colors.ink, Offset(x - label.size.width / 2f, under), alpha = ((1f - away / reach) * 0.86f + (1f - away / 2f).coerceAtLeast(0f) * 0.14f).coerceIn(0f, 1f))
    }
    val needle = 3.5.dp.toPx()
    // Teal would be one more color among the painted marks.
    drawRoundRect(if (paint == null) colors.teal else colors.ink, Offset(middle - needle / 2, 0f), Size(needle, 42.dp.toPx()), CornerRadius(needle / 2))
}

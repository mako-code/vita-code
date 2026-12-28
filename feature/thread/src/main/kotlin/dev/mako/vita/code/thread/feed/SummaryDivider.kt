package dev.mako.vita.code.thread

import android.icu.number.Notation
import android.icu.number.NumberFormatter
import android.icu.number.Precision
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.strand.Flow
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.isCompactionActive
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private data class SummaryCounts(val visual: String, val before: String, val after: String)

private fun countsOf(item: TurnItem, locale: Locale): SummaryCounts? {
    if (item.status != "completed") return null
    val before = item.beforeTokenCount?.takeIf { it >= 0 } ?: return null
    val after = item.afterTokenCount?.takeIf { it >= 0 } ?: return null
    val short = NumberFormatter.withLocale(locale).notation(Notation.compactShort()).precision(Precision.maxFraction(1).withMaxDigits(3))
    val full = NumberFormat.getIntegerInstance(locale)
    return SummaryCounts("${short.format(before)} → ${short.format(after)}", full.format(before), full.format(after))
}

@Composable
internal fun Compaction(host: ThreadHost, item: TurnItem, reason: Pair<String, String>?, modifier: Modifier) {
    if (item.status == "failed") {
        val detail = item.failure.obj()?.get("message").str() ?: item.summary
        val error = detail?.takeIf { it.isNotBlank() }?.let { say(R.string.thread_context_compaction_failed, it) }
        Aside(error ?: ThreadWords.current.compactionFailed(), modifier, Vita.colors.rose)
        return
    }
    val active = item.isCompactionActive()
    val done = item.status == "completed"
    val completed = reason?.first ?: stringResource(R.string.thread_summary_done)
    val label = when {
        active -> reason?.second ?: stringResource(R.string.thread_summary_active)
        done -> completed
        else -> ThreadWords.current.compactionStopped()
    }
    val locale = LocalConfiguration.current.locales[0]
    val counts = remember(locale, done, item.beforeTokenCount, item.afterTokenCount) { countsOf(item, locale) }
    // A cached row can carry its last active status while its computer is offline.
    val live = if (active) {
        val phase by host.session.phase.collectAsStateWithLifecycle()
        val online by remember(host) { host.states.map { it.live }.distinctUntilChanged() }
            .collectAsStateWithLifecycle(initialValue = host.states.value.live)
        phase == ThreadPhase.Live && online
    } else false
    SummaryDivider(label, completed, active, done, live, counts, modifier)
}

/** The phase survives the transition so the last moving wave can settle in place. */
private class SummaryMotion {
    var phase = 0f
    val finish = Animatable(0f)
}

private fun SummaryMotion?.settled() = this?.finish?.value ?: 1f

@Composable
private fun SummaryDivider(
    label: String, completed: String, active: Boolean, done: Boolean, live: Boolean, counts: SummaryCounts?, modifier: Modifier,
) {
    val colors = Vita.colors
    val accent = Vita.of(ThreadStatus.Working)
    // Only a row seen in progress should settle. Reading history starts no animation.
    var last by remember { mutableStateOf<SummaryMotion?>(null) }
    val shown = LocalOnTop.current
    val still = (active || last != null) && rememberStill()
    val motion = when {
        active -> remember { SummaryMotion() }
        done && shown && !still -> last
        else -> null
    }
    if (active || motion == null) SideEffect { last = motion }
    else LaunchedEffect(motion) {
        motion.finish.animateTo(1f, tween(540, easing = FastOutSlowInEasing))
        last = null
    }
    val flow = if (live && !still && motion != null) rememberFlow { dt ->
        motion.phase = (motion.phase + dt / 1.8f) % 1f
        true
    } else null
    val detail = counts?.let { stringResource(R.string.thread_summary_spoken_counts, it.before, it.after) }
    val caption = Vita.type.tiny.copy(color = colors.ink, textAlign = TextAlign.Center)
    val numbers = Vita.type.small.copy(color = colors.muted, textAlign = TextAlign.Center, fontFeatureSettings = "tnum")
    val measure = if (active) rememberTextMeasurer(cacheSize = 1) else null
    val watching = if (flow != null) Modifier.flows(flow) else Modifier
    Layout(
        modifier = modifier.fillMaxWidth().then(watching).clearAndSetSemantics {
            contentDescription = label
            if (detail != null) stateDescription = detail
            if (motion != null && shown) liveRegion = LiveRegionMode.Polite
        }.padding(horizontal = 16.dp, vertical = 10.dp),
        content = {
            BasicText(label, style = caption)
            BasicText(counts?.visual.orEmpty(), style = numbers)
            Spacer(Modifier.size(16.dp).drawWithCache {
                val stroke = 1.6.dp.toPx()
                onDrawBehind {
                    flow?.follow()
                    drawMark(motion, active, done, accent, colors.muted, stroke)
                }
            })
            Spacer(Modifier.size(2.dp).drawWithCache { onDrawBehind { drawCircle(colors.muted) } })
            Wave(motion, flow, false)
            Wave(motion, flow, true)
        },
    ) { parts, room ->
        val width = room.maxWidth
        val loose = room.copy(minWidth = 0, minHeight = 0)
        val mark = parts[2].measure(loose)
        val dot = parts[3].measure(loose)
        val icon = mark.width + 5.dp.roundToPx()
        // Keep both wings visible even when the translated label wraps. Measure the
        // destination while active so a long chat stays anchored when counts arrive.
        val gap = 7.dp.roundToPx()
        val margin = gap + 16.dp.roundToPx()
        val limit = loose.copy(maxWidth = (width - icon - 2 * margin).coerceAtLeast(0))
        val words = parts[0].measure(limit)
        val count = parts[1].measure(loose)
        val group = icon + words.width
        val more = if (counts == null) 0 else count.width + 14.dp.roundToPx()
        val stack = group + more + 2 * margin > width
        val line = maxOf(mark.height, words.height)
        val next = 3.dp.roundToPx()
        val target = measure?.measure(completed, style = caption, constraints = limit)?.size?.height ?: line
        val space = maxOf(44.dp.roundToPx(), line, maxOf(mark.height, target) + next + count.height)
        val height = space.coerceIn(room.minHeight, room.maxHeight)
        // No graphics layers for static history. Only the settling wave changes width.
        val moving = motion != null && more > 0 && !stack
        val reserved = if (moving || stack) 0 else more
        val wing = ((width - group - reserved) / 2 - gap).coerceAtLeast(0)
        val rails = Constraints.fixed(wing, 32.dp.roundToPx())
        val left = parts[4].measure(rails)
        val right = parts[5].measure(rails)
        layout(width, height) {
            val reveal = motion.settled()
            // Open the full gap before drawing any digits, even on a slow frame.
            val open = (reveal / CountStart).coerceAtMost(1f)
            val spread = open * (2f - open)
            val extra = if (stack) 0 else (more * spread).roundToInt()
            val shift = if (stack) ((next + count.height) * spread).roundToInt() else 0
            val y = (height - shift) / 2
            val x = (width - group - extra) / 2
            if (!moving) {
                left.place(0, y - left.height / 2)
                right.place(width - wing, y - right.height / 2)
            } else if (wing > 0) {
                val length = (1f - extra / (2f * wing)).coerceIn(0f, 1f)
                left.placeWithLayer(0, y - left.height / 2) { scaleX = length; transformOrigin = TransformOrigin(0f, 0.5f) }
                right.placeWithLayer(width - wing, y - right.height / 2) { scaleX = length; transformOrigin = TransformOrigin(1f, 0.5f) }
            }
            mark.placeRelative(x, y - mark.height / 2)
            words.placeRelative(x + icon, y - words.height / 2)
            if (counts != null) {
                val opacity = ((reveal - CountStart) / (1f - CountStart)).coerceIn(0f, 1f)
                fun Placeable.revealAt(left: Int, top: Int) {
                    if (opacity == 1f) placeRelative(left, top)
                    else placeRelativeWithLayer(left, top) { alpha = opacity }
                }
                if (stack) count.revealAt((width - count.width) / 2, y + line / 2 + next)
                else {
                    dot.revealAt(x + group + (more - count.width - dot.width) / 2, y - dot.height / 2)
                    count.revealAt(x + group + more - count.width, y - count.height / 2)
                }
            }
        }
    }
}

private fun DrawScope.drawMark(
    motion: SummaryMotion?, active: Boolean, done: Boolean, accent: Color, muted: Color, stroke: Float,
) {
    val end = motion.settled()
    val scale = size.width / 16f
    if (!active && !done) {
        drawLine(muted, Offset(4f, 4f) * scale, Offset(12f, 12f) * scale, stroke, StrokeCap.Round)
        drawLine(muted, Offset(4f, 12f) * scale, Offset(12f, 4f) * scale, stroke, StrokeCap.Round)
        return
    }
    if (end < 0.45f && motion != null) {
        for (i in 0..3) {
            val side = 5.65f - 1.55f * i
            val row = 8f + (i - 1.5f) * (3.4f - end)
            val pulse = 0.81f + 0.19f * sin(Tau * motion.phase - 1.5f * i)
            drawLine(accent, Offset(8f - side, row) * scale, Offset(8f + side, row) * scale, stroke, StrokeCap.Round, alpha = (1f - end / 0.45f) * pulse)
        }
    }
    if (done && end > 0f) {
        val corner = Offset(6.6f, 11.2f) * scale
        val from = Offset(3f, 7.6f) * scale
        val to = Offset(13.4f, 4.5f) * scale
        val a = ((end - 0.35f) / 0.24f).coerceIn(0f, 1f)
        if (a > 0f) drawLine(accent, from, from + (corner - from) * a, stroke, StrokeCap.Round, alpha = a)
        if (end > 0.59f) drawLine(accent, corner, corner + (to - corner) * ((end - 0.59f) / 0.41f), stroke, StrokeCap.Round)
    }
}

private const val CountStart = 0.72f
private const val Tau = (PI * 2).toFloat()

/** Mirrored crests travel towards the label. Completed rows only draw the hairlines. */
@Composable
private fun Wave(motion: SummaryMotion?, flow: Flow?, reverse: Boolean) {
    val light = Vita.light
    val rule = Vita.colors.muted
    Spacer(Modifier.drawWithCache {
        val colors = if (motion == null) emptyList() else listOf(light.start, light.body, light.end).map {
            Brush.horizontalGradient(0f to it.copy(alpha = 0f), 0.55f to it, 1f to it)
        }
        val muted = Brush.horizontalGradient(listOf(rule.copy(alpha = 0.07f), rule.copy(alpha = 0.34f)))
        val stroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
        val strand = if (motion != null) Path() else null
        val rise = minOf(6.dp.toPx(), size.width * 0.18f)
        onDrawBehind {
            flow?.follow()
            val end = motion.settled()
            scale(if (reverse) -1f else 1f, 1f) {
                if (end > 0f) drawLine(muted, Offset(0f, center.y), Offset(size.width, center.y), stroke.width * 0.75f, alpha = end)
                if (end < 1f && motion != null && strand != null) {
                    for (n in 0..2) {
                        strand.rewind()
                        strand.moveTo(0f, center.y)
                        for (i in 1..24) {
                            val x = i / 24f
                            val bend = sin(x * Tau * 0.5f) * sin((x - motion.phase) * Tau + n * 2.4f)
                            strand.lineTo(x * size.width, center.y + rise * (1f - end) * bend)
                        }
                        drawPath(strand, colors[n], alpha = (1f - end) * (0.9f - n * 0.27f), style = stroke)
                    }
                }
            }
        }
    })
}

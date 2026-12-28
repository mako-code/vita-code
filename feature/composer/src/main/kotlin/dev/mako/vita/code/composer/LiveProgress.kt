package dev.mako.vita.code.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.StepTrack
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import dev.mako.vita.code.ui.strand.WorkSign
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ThreadStatus

/** Keep the count still and tappable while the text changes. A real plan can supply
 * the line from the very first step, even with writing helpers off. */
@Composable
internal fun LiveProgress(
    line: NowLine, steps: DockSteps?, queued: Int, onNow: (Origin) -> Unit, onSteps: (Origin) -> Unit, compacting: Boolean,
) {
    val colors = Vita.colors
    val working = line.kind == NowLine.Kind.Told || line.kind == NowLine.Kind.Working
    val accent = when (line.kind) {
        NowLine.Kind.Trouble -> colors.rose
        NowLine.Kind.Waiting -> Vita.asks
        else -> Vita.of(ThreadStatus.Working)
    }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val heading = when {
        largeText && (steps != null || queued > 0) -> stringResource(R.string.composer_now)
        line.kind == NowLine.Kind.Told -> stringResource(R.string.composer_live_progress)
        working && steps != null && !compacting -> steps.heading
        else -> stringResource(R.string.composer_now)
    }
    val origin = rememberOrigin(22.dp, 0.dp)
    val height = LocalConfiguration.current.screenHeightDp
    val small = height < 420 || largeText && height < 600
    // At rest the animated wave moves to a separate, opaque surface. Match its background
    // to the entire title band so it doesn't leave a rectangle when the main window stops drawing.
    val ground = accent.copy(alpha = 0.065f).compositeOver(colors.sheet)
    Row(
        Modifier.fillMaxWidth().drawWithCache {
            val light = Brush.verticalGradient(0.52f to ground, 1f to colors.sheet)
            onDrawBehind { drawRect(light) }
        }.padding(start = DockText, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier.weight(1f).menuOrigin(origin).press(label = stringResource(R.string.composer_show_now)) { onNow(origin) }
                .padding(top = 11.dp, bottom = 3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (working) WorkSign(on = ground) else LiveSign(if (line.kind == NowLine.Kind.Trouble) LiveKind.Trouble else LiveKind.Waits)
                Text(heading, Vita.type.tiny, Modifier.weight(1f, fill = false), color = accent, maxLines = 1)
                Icon(Icons.Next, size = 12.dp, color = accent)
                if (queued > 0) {
                    val label = pluralStringResource(R.plurals.composer_queued, queued, queued)
                    if (steps != null || largeText) {
                        Row(
                            Modifier.clearAndSetSemantics { contentDescription = label },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(Icons.Queue, size = 15.dp, color = colors.muted)
                            BasicText(queued.toString(), style = Vita.type.tiny.copy(color = colors.muted), maxLines = 1)
                        }
                    } else Text(label, Vita.type.small, Modifier.weight(1f, fill = false), color = colors.muted, maxLines = 1)
                }
            }
            val lines = if (small) 1 else 2
            val style = Vita.type.row.hyphenated().copy(color = colors.ink)
            Box(Modifier.fillMaxWidth().then(if (line.kind == NowLine.Kind.Trouble) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)) {
                AnimatedContent(
                    line.text, transitionSpec = { HandedOver.come.togetherWith(HandedOver.leave).using(null) },
                    contentAlignment = Alignment.TopStart, label = "live progress",
                ) { text ->
                    BasicText(text, Modifier.fillMaxWidth(), style, maxLines = lines, minLines = lines, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (steps != null && working) StepsButton(steps, onSteps)
    }
}

@Composable
private fun StepsButton(steps: DockSteps, open: (Origin) -> Unit) {
    val origin = rememberOrigin(16.dp, 10.dp)
    val plan = steps.plan
    val ink = Vita.of(ThreadStatus.Working)
    val type = Vita.type.value
    val count = "${plan.done}/${plan.steps.size}"
    val scale = LocalDensity.current.fontScale
    // Keep the entire fraction visible. Give the checkmark's space to the numbers before shrinking them.
    val icon = count.length * scale <= 6f
    val fit = remember(type, scale) { TextAutoSize.StepBased(minOf(9f, 11f / scale).sp, type.fontSize, 0.5.sp) }
    Column(
        Modifier.width(if (plan.steps.size < 100) 76.dp else 92.dp).heightIn(min = 52.dp)
            .menuOrigin(origin).background(ink.copy(alpha = 0.085f), Shapes.tile)
            .press(label = steps.label) { open(origin) }
            .clearAndSetSemantics { contentDescription = steps.label; stateDescription = steps.count }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (icon) Icon(if (plan.finished) Icons.Check else Icons.Steps, size = 16.dp, color = ink)
            BasicText(count, Modifier.weight(1f, fill = false), type.copy(color = Vita.colors.ink),
                maxLines = 1, softWrap = false, autoSize = fit, overflow = TextOverflow.Ellipsis)
        }
        StepTrack(plan.done, plan.steps.size, live = true, steps = plan.steps)
    }
}

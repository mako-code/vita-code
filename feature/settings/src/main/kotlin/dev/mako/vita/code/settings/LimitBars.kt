package dev.mako.vita.code.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Meant
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.awaitMeant
import dev.mako.vita.code.ui.kit.slideOn
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.name
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LimitAccount
import dev.mako.vita.protocol.LimitPace
import dev.mako.vita.protocol.LimitPoolWindow

/** Low is amber, nearly gone is red. Everything else is plain ink. */
@Composable
fun limitColor(remaining: Int): Color = when {
    remaining <= 10 -> Vita.colors.rose
    remaining <= 30 -> Vita.colors.amber
    else -> Vita.colors.ink
}

/** One part of a bar: what is left of one account, or null when it has no such limit. */
private class Part(val remaining: Int?, val even: Int?)

/**
 * One limit: its name, what is left, and a bar in which every account has its own stretch. A finger on
 * the bar asks about one account. The notch marks where even spending would be now.
 */
@Composable
fun LimitRow(window: LimitPoolWindow, accounts: List<LimitAccount>, now: Long, showUsed: Boolean, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val view = LocalView.current
    var asked by remember(accounts.size) { mutableStateOf<Int?>(null) }
    val account = asked?.let(accounts::getOrNull)
    val member = account?.let(window::member)
    val remaining = if (account == null) window.remainingPercent else member?.window?.remainingPercent
    val pace = if (account == null) window.pace else member?.window?.pace(now)
    val reset = if (account == null) window.resets.firstOrNull { it.at > now } ?: window.resets.lastOrNull() else null
    val at = reset?.at ?: member?.window?.resetMillis
    val number = when {
        remaining == null -> stringResource(R.string.settings_no_such_limit)
        showUsed -> stringResource(R.string.settings_percent_used, percent((100 - remaining) / 100.0))
        else -> stringResource(R.string.settings_percent_left, percent(remaining / 100.0))
    }
    val paceText = pace?.takeIf { at == null || at > now }?.let { stringResource(when (it) { LimitPace.Ahead -> R.string.settings_pace_ahead; LimitPace.On -> R.string.settings_pace_on; LimitPace.Under -> R.string.settings_pace_under }) }
    // With several accounts the first reset gives only part of the pool back.
    val refill = reset?.restoresPercent?.takeIf { accounts.size > 1 && it > 0 && at != null && at > now }
    val resetLine = resetText(at, now, resources)?.let { if (refill != null) stringResource(R.string.settings_refill, it, percent(refill / 100.0)) else it }
    val parts = accounts.map { one -> window.member(one).let { Part(it?.window?.remainingPercent, if (accounts.size == 1) window.evenRemainingPercent else it?.window?.evenRemainingPercent(now)) } }
    val title = window.name(resources).let { if (account == null) it else "$it  ·  ${masked(account.name)}" }
    Column(modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NameAndValue(
            name = { Text(title, Vita.type.row) },
            value = { Text(number, Vita.type.row.copy(fontFeatureSettings = "tnum"), color = if (remaining == null) Vita.colors.faint else limitColor(remaining).takeIf { remaining <= 30 } ?: Vita.colors.ink) },
        )
        LimitBar(parts, showUsed, asked, number) { next ->
            if (accounts.size < 2) return@LimitBar
            if (next != null && next != asked) Haptics.mark(view, whole = false)
            asked = next
        }
        val facts = listOfNotNull(resetLine, paceText).joinToString("  ·  ")
        if (facts.isNotEmpty()) Text(facts, Vita.type.small.copy(fontFeatureSettings = "tnum"), color = Vita.colors.muted)
    }
}

@Composable
private fun LimitBar(parts: List<Part>, showUsed: Boolean, asked: Int?, label: String, onAsk: (Int?) -> Unit) {
    val track = Vita.colors.line
    val ground = Vita.colors.ground
    val ink = Vita.colors.ink
    val fills = parts.map { part -> part.remaining?.let { limitColor(it) } ?: track }
    val levels = remember(parts.size) { parts.map { Animatable((it.remaining ?: 0) / 100f) } }
    parts.forEachIndexed { index, part ->
        val target = (part.remaining ?: 0) / 100f
        LaunchedEffect(target) { levels[index].animateTo(target, Springs.settle()) }
    }
    Spacer(
        Modifier.fillMaxWidth().height(28.dp).semantics { contentDescription = label }
            .pointerInput(parts.size) {
                if (parts.size < 2) return@pointerInput
                fun at(x: Float) = (x / size.width * parts.size).toInt().coerceIn(0, parts.lastIndex)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    when (awaitMeant(down)) {
                        Meant.Slide -> {
                            slideOn(down) { onAsk(at(it.position.x)) }
                            onAsk(null)
                        }
                        Meant.Touch -> onAsk(at(down.position.x))
                        Meant.Nothing -> Unit
                    }
                }
            }
            .drawBehind {
                val thick = 10.dp.toPx()
                val y = (size.height - thick) / 2
                // Keep room for each account even when the usual gaps would fill the bar.
                val gap = minOf(4.dp.toPx(), size.width / (3 * parts.size))
                val width = (size.width - gap * (parts.size - 1)) / parts.size
                val round = CornerRadius(thick / 2)
                parts.forEachIndexed { index, part ->
                    val left = index * (width + gap)
                    val alpha = if (asked != null && asked != index) 0.35f else 1f
                    drawRoundRect(track, Offset(left, y), Size(width, thick), round, alpha = alpha * if (part.remaining == null) 0.4f else 1f)
                    val level = levels[index].value.let { if (showUsed) 1 - it else it }.coerceIn(0f, 1f)
                    if (part.remaining != null && level > 0.005f) {
                        drawRoundRect(fills[index], Offset(left, y), Size((width * level).coerceAtLeast(thick).coerceAtMost(width), thick), round, alpha = alpha)
                    }
                    if (width >= 8.dp.toPx() && part.even != null && part.remaining != null) {
                        val share = (if (showUsed) 100 - part.even else part.even) / 100f
                        val x = left + (width * share).coerceIn(4.dp.toPx(), width - 4.dp.toPx())
                        // Cut out of the bar first, so the notch reads on the filled and on the empty part.
                        drawRect(ground, Offset(x - 3.dp.toPx(), y - 1), Size(6.dp.toPx(), thick + 2))
                        drawRoundRect(ink, Offset(x - 1.dp.toPx(), y - 3.dp.toPx()), Size(2.dp.toPx(), thick + 6.dp.toPx()), CornerRadius(1.dp.toPx()), alpha = alpha)
                    }
                }
            },
    )
}

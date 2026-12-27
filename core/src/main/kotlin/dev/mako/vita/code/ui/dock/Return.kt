package dev.mako.vita.code.ui.dock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.roundToInt

/** A chat left with a question. The title is the chat's, never the contents of a secret. */
@Immutable
data class DockReturn(val chat: Route.Thread, val what: String, val open: () -> Unit) {
    fun here(page: Any?) = page is Route.Thread && page.environmentId == chat.environmentId && page.threadId == chat.threadId
}

/** The line belongs to the slot, so the page makes room for it and Back carries it with the bar. */
@Composable
internal fun WithReturns(slot: DockSlot, chats: List<DockReturn>, body: @Composable () -> Unit) {
    val waiting = rememberUpdatedState(chats)
    var last by remember { mutableStateOf(chats) }
    if (chats.isNotEmpty()) last = chats
    Layout({
        Box(propagateMinConstraints = true) { body() }
        AnimatedVisibility(
            visible = chats.isNotEmpty(),
            enter = expandVertically(Springs.spatial()) + fadeIn(Springs.settle()),
            exit = shrinkVertically(Springs.spatial()) + fadeOut(Springs.quick()),
        ) {
            ReturnLine(slot, last, waiting)
        }
    }) { parts, constraints ->
        val line = parts.getOrNull(1)?.measure(constraints.copy(minHeight = 0))
        val extra = line?.height ?: 0
        slot.returnHeight = extra
        val content = parts[0].measure(constraints.copy(minHeight = 0, maxHeight = constraints.maxHeight - extra))
        val high = extra + content.height
        layout(constraints.maxWidth, high) {
            content.place(0, extra)
            val foot = slot.capsule?.tall()?.roundToInt() ?: content.height
            line?.place(0, content.height - foot)
        }
    }
}

/** Keep the last line during its exit. The open list always follows the current requests. */
@Composable
private fun ReturnLine(slot: DockSlot, shown: List<DockReturn>, waiting: State<List<DockReturn>>) {
    val latest = shown.firstOrNull() ?: return
    val enabled = waiting.value.isNotEmpty()
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, LargestSign))) {
        val more = shown.size - 1
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val name = stringResource(R.string.core_return_to_request, latest.what, latest.chat.title)
            Row(
                Modifier.weight(1f).namedPress(name, enabled) { slot.capsule?.close(); latest.open() }
                    .heightIn(min = 48.dp).padding(start = 16.dp, end = if (more > 0) 4.dp else 16.dp),
                horizontalArrangement = if (more > 0) Arrangement.Start else Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Back, size = 17.dp, color = Vita.colors.teal)
                BasicText(
                    latest.what, Modifier.padding(start = 8.dp), style = Vita.type.label.copy(color = Vita.colors.teal),
                    autoSize = TextAutoSize.StepBased(9.sp, Vita.type.label.fontSize), maxLines = 1,
                )
                WholeTitle(latest.chat.title)
            }
            if (more > 0) {
                val navigator = LocalNavigator.current
                Row(
                    Modifier.press(enabled) {
                        slot.capsule?.close()
                        navigator.sheet { close -> WaitingList(waiting.value, close) }
                    }.heightIn(min = 48.dp).padding(start = 12.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(stringResource(R.string.core_more_waiting, more), Vita.type.label, color = Vita.colors.teal, maxLines = 1)
                    Icon(Icons.ChevronUp, size = 16.dp, color = Vita.colors.teal)
                }
            }
        }
    }
}

/** A title is extra context. Keep it whole or leave it to the spoken name and the list. */
@Composable
private fun WholeTitle(title: String) {
    if (title.isBlank() || '\n' in title || '\r' in title) return
    Text(title, Vita.type.label, Modifier.layout { child, space ->
        if (child.maxIntrinsicWidth(space.maxHeight) > space.maxWidth) layout(0, 0) {}
        else {
            val label = child.measure(space)
            layout(label.width, label.height) { label.place(0, 0) }
        }
    }.padding(start = 8.dp), maxLines = 1)
}

/** The list updates if a request is answered elsewhere while it is open. */
@Composable
private fun WaitingList(chats: List<DockReturn>, close: () -> Unit) {
    if (chats.isEmpty()) LaunchedEffect(Unit) { close() }
    SheetBody(stringResource(R.string.core_thread_waiting_for_you)) {
        CardRows(Modifier.layoutWider(16.dp).verticalScroll(rememberScrollState())) {
            for (back in chats) key(back.chat.environmentId, back.chat.threadId) {
                ThingRow(back.chat.title, back.what) { close(); back.open() }
            }
        }
    }
}

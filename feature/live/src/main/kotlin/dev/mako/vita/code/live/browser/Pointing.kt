package dev.mako.vita.code.live.browser

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.R
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.PickedElement

/** Where somebody pointed on a page, in shares of its size, how far out from there they went, and what that is. */
@Immutable
internal data class Pointing(val x: Float = 0f, val y: Float = 0f, val around: Int = 0, val element: PickedElement? = null)

/** Lies over the page, so that a tap chooses there and presses nothing. */
@Composable
internal fun PointLayer(now: Pointing, onPoint: (x: Float, y: Float) -> Unit) {
    val point by rememberUpdatedState(onPoint)
    val line = Vita.colors.iris
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { point(it.x / size.width, it.y / size.height) } }) {
        val at = now.element?.rect ?: return@Canvas
        val from = Offset(at.left * size.width, at.top * size.height)
        val room = Size((at.right - at.left) * size.width, (at.bottom - at.top) * size.height)
        drawRect(line, from, room, alpha = 0.16f)
        drawRect(line, from, room, style = Stroke(2.dp.toPx()))
    }
}

/** What is chosen, above the address: take it, go further out from it, or leave the page as it was. */
@Composable
internal fun PointRow(now: Pointing, onAround: () -> Unit, onCancel: () -> Unit, onUse: (PickedElement) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
) {
    val element = now.element
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(element?.label ?: stringResource(R.string.live_point_tap), Vita.type.label, maxLines = 2)
            // The name in the code says more than where it stands on the page.
            (element?.component ?: element?.selector)?.let { Text(it, Vita.type.small, color = Vita.colors.muted, maxLines = 1) }
        }
        IconButton(Icons.Close, stringResource(R.string.live_cancel), onClick = onCancel)
    }
    if (element != null) ButtonPair(
        back = { Button(stringResource(R.string.live_point_larger), it, Tone.Quiet, onClick = onAround) },
        ahead = { Button(stringResource(R.string.live_point_use), it) { onUse(element) } },
    )
}

/** Says that the page has errors, and leads from there to the agent. */
@Composable
internal fun ErrorsRow(count: Int, onHide: () -> Unit, onShow: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(pluralStringResource(R.plurals.live_page_errors, count, count), Vita.type.label, Modifier.weight(1f).padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
    Box(Modifier.press(onClick = onShow).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Text(stringResource(R.string.live_show_agent), Vita.type.label) }
    IconButton(Icons.Close, stringResource(R.string.live_errors_hide), onClick = onHide)
}

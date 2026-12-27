package dev.mako.vita.code.ui.motion

import android.os.SystemClock
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** A page that opens later than this after a touch was opened by something else. */
private const val FreshMs = 400L

/**
 * The row of a stage that was touched last. A page that is opened without saying where from grows out of it, so no row
 * has to say it. Only what lies on a page counts: a row of a sheet or of the bar is gone by the time one comes back.
 */
internal class Touched {
    var stage: LayoutCoordinates? = null
    private var row: Rect? = null
    private var corner = 0f
    private var at = 0L

    fun by(place: LayoutCoordinates, corner: Float) {
        // A popup can inherit LocalTouched while belonging to another Compose root.
        // Clear any previous origin as well, so the next page cannot grow from a stale row.
        row = stage?.takeIf {
            it.isAttached && place.isAttached && it.findRootCoordinates() === place.findRootCoordinates()
        }?.localBoundingBoxOf(place)
        this.corner = corner
        at = SystemClock.uptimeMillis()
    }

    /** The place of the row and its corner, once, if it was touched just now. */
    fun take(): Pair<Rect, Float>? {
        val from = row?.takeIf { !it.isEmpty && SystemClock.uptimeMillis() - at < FreshMs }
        row = null
        return from?.let { it to corner }
    }
}

internal val LocalTouched = staticCompositionLocalOf<Touched?> { null }

/** Tells the stage around it when a finger was here. */
internal fun Modifier.tellsTouch(): Modifier = this then TouchedElement

private data object TouchedElement : ModifierNodeElement<TouchedNode>() {
    override fun create() = TouchedNode()
    override fun update(node: TouchedNode) = Unit
}

private class TouchedNode : Modifier.Node(), PointerInputModifierNode, LayoutAwareModifierNode, CompositionLocalConsumerModifierNode {
    private var place: LayoutCoordinates? = null

    override fun onPlaced(coordinates: LayoutCoordinates) {
        place = coordinates
    }

    override fun onDetach() {
        place = null
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial || pointerEvent.changes.none { it.changedToUp() }) return
        val here = place?.takeIf { it.isAttached } ?: return
        currentValueOf(LocalTouched)?.by(here, with(currentValueOf(LocalDensity)) { 16.dp.toPx() })
    }

    override fun onCancelPointerInput() = Unit
}

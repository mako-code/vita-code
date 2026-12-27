package dev.mako.vita.code.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * A rectangle whose corners flow into its edges instead of meeting them at a circular arc.
 *
 * Paint with it through `background(color, shape)`. Clipping scrolling content to a path costs far
 * more than to a rounded rectangle, so large moving surfaces should keep `RoundedCornerShape`.
 */
data class Squircle(val radius: Dp, val bottom: Dp = radius) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val half = size.minDimension / 2
        val top = with(density) { radius.toPx() }.coerceAtMost(half)
        val low = with(density) { bottom.toPx() }.coerceAtMost(half)
        // Too round for a flat part to flow into: a true pill is the better curve.
        if (top >= half * 0.98f && low >= half * 0.98f) return CircleShape.createOutline(size, layoutDirection, density)
        return Outline.Generic(path(size, top, low, half))
    }

    private fun path(size: Size, top: Float, low: Float, half: Float) = Path().apply {
        val w = size.width
        val h = size.height
        // The curve starts 1.52 radii from the corner, or as early as the shorter side allows.
        val a = (top * Reach).coerceAtMost(half)
        val b = (low * Reach).coerceAtMost(half)
        moveTo(a, 0f)
        lineTo(w - a, 0f)
        cubicTo(w - a * Near, 0f, w, a * Near, w, a)
        lineTo(w, h - b)
        cubicTo(w, h - b * Near, w - b * Near, h, w - b, h)
        lineTo(b, h)
        cubicTo(b * Near, h, 0f, h - b * Near, 0f, h - b)
        lineTo(0f, a)
        cubicTo(0f, a * Near, a * Near, 0f, a, 0f)
        close()
    }

    private companion object {
        const val Reach = 1.52f
        const val Near = 0.17f
    }
}

object Shapes {
    val card: Shape = Squircle(24.dp)
    val button: Shape = Squircle(18.dp)
    val field: Shape = Squircle(18.dp)
    val tile: Shape = Squircle(16.dp)
    val action: Shape = Squircle(20.dp)
    val mark: Shape = Squircle(10.dp)

    // What is cut to its shape while it moves has plain arcs, which cost far less to cut.
    val image: Shape = RoundedCornerShape(16.dp)
    val cut: Shape = RoundedCornerShape(24.dp)

    /** For small marks of any size, such as the icon of a site or a square of color. */
    val icon: Shape = RoundedCornerShape(28)
}

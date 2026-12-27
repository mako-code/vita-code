package dev.mako.vita.code.ui.dock

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath

/** The signs of the bar's main button. They fill about -1 to 1 and turn into each other. */
object Signs {
    private val soft = CornerRounding(0.1f)
    val plus = RoundedPolygon(
        floatArrayOf(-0.12f, -1f, 0.12f, -1f, 0.12f, -0.12f, 1f, -0.12f, 1f, 0.12f, 0.12f, 0.12f, 0.12f, 1f, -0.12f, 1f, -0.12f, 0.12f, -1f, 0.12f, -1f, -0.12f, -0.12f, -0.12f),
        soft, centerX = 0f, centerY = 0f,
    )
    val arrow = RoundedPolygon(floatArrayOf(0f, -0.92f, 0.86f, 0f, 0.55f, 0.3f, 0.2f, -0.05f, 0.2f, 0.92f, -0.2f, 0.92f, -0.2f, -0.05f, -0.55f, 0.3f, -0.86f, 0f), CornerRounding(0.13f), centerX = 0f, centerY = 0f)
    val square = RoundedPolygon(floatArrayOf(0f, -0.72f, 0.72f, -0.72f, 0.72f, 0.72f, -0.72f, 0.72f, -0.72f, -0.72f), CornerRounding(0.22f), centerX = 0f, centerY = 0f)
    val play = RoundedPolygon(floatArrayOf(-0.55f, -0.8f, 0.85f, 0f, -0.55f, 0.8f), CornerRounding(0.16f), centerX = 0f, centerY = 0f)
    val check = RoundedPolygon(floatArrayOf(-0.86f, 0.06f, -0.6f, -0.2f, -0.24f, 0.16f, 0.62f, -0.66f, 0.88f, -0.4f, -0.24f, 0.7f), CornerRounding(0.12f), centerX = 0f, centerY = 0f)
}

/** How the main button of a form looks at rest: a body of [size] in the middle of its element, and [sign], half as wide as [reach] twice. */
class Knob(val fill: Color, val ink: Color, val sign: RoundedPolygon, val size: Dp, val corner: Dp, val reach: Dp) {
    internal var at: LayoutCoordinates? = null
}

/**
 * Marks the main button of a form. Between two forms that both have one the bar draws it itself: it is one
 * button that moves and changes its shape, so the eye never loses it.
 */
@Composable
fun Modifier.dockKnob(knob: Knob): Modifier {
    val slot = LocalDockHeight.current as? DockSlot ?: return this
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    SideEffect {
        knob.at = place[0]
        slot.knob = knob
    }
    return onPlaced { place[0] = it; slot.knob?.at = it }.drawWithContent { if (slot.shape?.lends(slot) != true) drawContent() }
}

/** The main button while it goes from one form's to the next one's. */
@Composable
internal fun TravellingKnob(shape: DockShape) {
    val native = remember { android.graphics.Path() }
    val path = remember { Path() }
    val matrix = remember { Matrix() }
    val morph = remember { arrayOfNulls<Any>(3) }
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Spacer(
        Modifier.fillMaxSize().onPlaced { here[0] = it }.drawBehind {
            val place = here[0]?.takeIf { it.isAttached } ?: return@drawBehind
            val pair = shape.pair() ?: return@drawBehind
            val from = pair.from.knob ?: return@drawBehind
            val to = pair.to.knob ?: return@drawBehind
            val t = pair.share
            fun middle(knob: Knob): Offset? = knob.at?.takeIf { it.isAttached }?.let { place.localPositionOf(it, Offset(it.size.width / 2f, it.size.height / 2f)) }
            val a = middle(from) ?: return@drawBehind
            val b = middle(to) ?: return@drawBehind
            val x = lerp(a.x, b.x, t)
            val y = lerp(a.y, b.y, t)
            val side = lerp(from.size.toPx(), to.size.toPx(), t)
            drawRoundRect(lerp(from.fill, to.fill, t.coerceIn(0f, 1f)), Offset(x - side / 2, y - side / 2), Size(side, side), CornerRadius(lerp(from.corner.toPx(), to.corner.toPx(), t).coerceAtMost(side / 2)))
            if (morph[0] !== from.sign || morph[1] !== to.sign) {
                morph[0] = from.sign
                morph[1] = to.sign
                morph[2] = Morph(from.sign, to.sign)
            }
            native.rewind()
            (morph[2] as Morph).toPath(t.coerceIn(0f, 1f), native)
            path.rewind()
            path.addPath(native.asComposePath())
            val reach = lerp(from.reach.toPx(), to.reach.toPx(), t)
            matrix.reset()
            matrix.translate(x, y)
            matrix.scale(reach, reach)
            path.transform(matrix)
            drawPath(path, lerp(from.ink, to.ink, t.coerceIn(0f, 1f)))
        },
    )
}

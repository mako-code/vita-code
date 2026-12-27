package dev.mako.vita.code.ui.play.care

import android.graphics.Canvas
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Mood
import dev.mako.vita.code.ui.play.Pen
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.lying
import dev.mako.vita.code.ui.play.scattered
import dev.mako.vita.code.ui.play.standing

/**
 * Draws a pet with its seat at [x] and [y] in pixels the way its whole body stands now. It leans like a blade of grass:
 * its foot stays where it is, so even one that is made of the box never comes off the edge.
 */
internal inline fun Canvas.posed(mood: Mood, x: Float, y: Float, density: Float, draw: () -> Unit) {
    val count = save()
    translate(x + mood.aside * density, y)
    skew(-mood.lean, 0f)
    scale(1f + mood.press * 0.6f, 1f - mood.press)
    translate(-x, -y)
    draw()
    restoreToCount(count)
}

/** All of [pet] that the bar hides. What stands on the edge stays at the seat at [x] and [y], wherever the pet is. [side] is -1 for one whose place is mirrored. */
internal fun Pen.sceneBehind(canvas: Canvas, shades: Shades, pet: Pet, mood: Mood, x: Float, y: Float, density: Float, side: Float, face: Float, look: Look, form: Float) {
    at(canvas, shades, x, y, density, side, look, form) { standing(pet, mood) }
    canvas.posed(mood, x, y, density) { at(canvas, shades, x, y, density, face, look, form) { with(pet.drawing) { behind(mood) } } }
}

/** And what is seen over the bar. */
internal fun Pen.sceneBefore(canvas: Canvas, shades: Shades, pet: Pet, mood: Mood, x: Float, y: Float, density: Float, side: Float, face: Float, look: Look, form: Float) {
    at(canvas, shades, x, y, density, side, look, form) { lying(pet, mood) }
    canvas.posed(mood, x, y, density) { at(canvas, shades, x, y, density, face, look, form) { with(pet.drawing) { before(mood) } } }
    at(canvas, shades, x, y, density, side, look, form) { scattered(pet, mood) }
}

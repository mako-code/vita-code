package dev.mako.vita.code.ui.play.care

import android.graphics.Canvas
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pen
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.PetPen
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.lies
import dev.mako.vita.code.ui.play.snow

/** Draws a pet with what it does and has with it. Lengths are in pixels, as in [PetPen]. */
class EdgePen {
    private val pets = Pen()
    private val pen = Pen()

    /** With its seat at [x] and [sunk] below the edge. [side] is -1 where its place is mirrored, [form] how far it has grown. */
    fun behind(canvas: Canvas, shades: Shades, pet: Pet, life: PetLife, look: Look, form: Float, x: Float, sunk: Float, density: Float, side: Float) {
        life.frame
        pets.sceneBehind(canvas, shades, pet, life.mood, x, sunk, density, side, life.mood.side, look, form)
    }

    fun before(canvas: Canvas, shades: Shades, pet: Pet, life: PetLife, look: Look, form: Float, x: Float, density: Float, side: Float) {
        life.frame
        pets.sceneBefore(canvas, shades, pet, life.mood, x, 0f, density, side, life.mood.side, look, form)
    }

    /** What it has with it for a habit, on its [side]: beside it, where it reaches [far], or above it, as [high] as it is. All of that has to fit in [air]. */
    fun prop(canvas: Canvas, shades: Shades, life: PetLife, x: Float, density: Float, side: Float, far: Float, high: Float, air: Float) {
        val habit = life.mood.habit ?: return
        val prop = habit.prop ?: return
        if (air < prop.needs(high)) return
        pen.at(canvas, shades, x + life.mood.x * density, 0f, density) { beside(prop, life.mood.come, side, far, high) }
    }

    fun laid(canvas: Canvas, shades: Shades, laid: Laid, density: Float) = pen.at(canvas, shades, 0f, 0f, density) { lies(laid.find, laid.x) }

    /** [x] is where the pet sits, and [sunk] how far that is below the edge. */
    fun errandBehind(canvas: Canvas, shades: Shades, errand: Errand, x: Float, sunk: Float, density: Float) = pen.at(canvas, shades, x, sunk, density) { with(errand) { behind() } }
    fun errand(canvas: Canvas, shades: Shades, errand: Errand, x: Float, density: Float) = pen.at(canvas, shades, x, 0f, density) { with(errand) { draw() } }

    fun snow(canvas: Canvas, shades: Shades, density: Float, much: Float, wide: Float) = pen.at(canvas, shades, 0f, 0f, density) { snow(much, wide) }
}

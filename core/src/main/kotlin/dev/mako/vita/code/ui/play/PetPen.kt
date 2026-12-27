package dev.mako.vita.code.ui.play

import android.graphics.Canvas
import dev.mako.vita.code.ui.play.care.sceneBefore
import dev.mako.vita.code.ui.play.care.sceneBehind

/** Draws what plays on the edge of a bar, for a place that has a canvas of its own. All lengths are in pixels. */
class PetPen {
    private val pen = Pen()

    /** Drawn under the bar, with the seat at [x] and [sunk] below the edge. [face] is -1 where its place is mirrored, and [turned] where the pet itself is. */
    fun behind(canvas: Canvas, shades: Shades, pet: Pet, life: PetLife, x: Float, sunk: Float, density: Float, face: Float, look: Look = Look.Young, form: Float = look.stage.toFloat(), turned: Float = face * life.mood.side) {
        life.frame
        pen.sceneBehind(canvas, shades, pet, life.mood, x, sunk, density, face, turned, look, form)
    }

    fun before(canvas: Canvas, shades: Shades, pet: Pet, life: PetLife, x: Float, sunk: Float, density: Float, face: Float, look: Look = Look.Young, form: Float = look.stage.toFloat(), turned: Float = face * life.mood.side) {
        life.frame
        pen.sceneBefore(canvas, shades, pet, life.mood, x, sunk, density, face, turned, look, form)
    }

    fun snow(canvas: Canvas, shades: Shades, density: Float, much: Float, wide: Float) = pen.at(canvas, shades, 0f, 0f, density) { snow(much, wide) }
}

/** A celebration on the edge of a bar, [t] seconds after it began. [wide], [tall] and [high] are in dp. */
class PartyPen(moment: Moment, full: Boolean) {
    private val pen = Pen()
    private val party = Party(moment, full)

    fun behind(canvas: Canvas, shades: Shades, density: Float, t: Float, wide: Float, high: Float) = pen.at(canvas, shades, 0f, 0f, density) { with(party) { behind(t, wide, high) } }
    fun before(canvas: Canvas, shades: Shades, density: Float, t: Float, wide: Float, tall: Float, high: Float) = pen.at(canvas, shades, 0f, 0f, density) { with(party) { before(t, wide, tall, high) } }
}

package dev.mako.vita.code.ui.play

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// What the pets have in common when they are under way. Each of them passes from how it sits to how it goes by `Mood.go`,
// and shows itself from the front in the middle of a turn, where `Mood.body` is 0. There its picture is mirrored, so all
// that is seen then lies evenly around its seat.

/** A leg from a hip at [x] and [y] to a foot at [u] and [v]. It is [long], so it bends to one side while the foot is near, forwards when [bend] is 1. It grows out of the body with [much]. */
internal fun Pen.leg(x: Float, y: Float, u: Float, v: Float, long: Float, bend: Float, wide: Float, color: Int, paw: Int, much: Float) {
    if (much <= 0.02f) return
    val fx = mix(x, u, much)
    val fy = mix(y, v, much) - wide * 0.4f * much
    val dx = fx - x
    val dy = fy - y
    val far = max(0.01f, sqrt(dx * dx + dy * dy))
    val slack = sqrt(max(0f, long * long - far * far)) * 0.9f * much * much
    begin(); move(x, y); quad((x + fx) / 2f - dy / far * slack * bend, (y + fy) / 2f + dx / far * slack * bend, fx, fy); stroke(color, wide)
    pill(fx - 0.9f * much, fy, wide * 1.35f, wide * 0.92f, paw)
}

/** 1 in the middle of the leap of one that gallops, and -1 where it is gathered. */
internal fun leaps(m: Mood, at: Float = 0.42f): Float = cos((m.step - at) * 2f * Pi) * m.fast

/** Draws a part whose own middle is at [middle] as far round as [yaw] says. From the front it is [narrow] of its width, and never less. */
internal inline fun Pen.round(yaw: Float, middle: Float, narrow: Float, draw: Pen.() -> Unit) {
    save()
    if (yaw < 0.999f) { shift(middle * yaw, 0f); grow(sided(yaw, narrow), 1f); shift(-middle, 0f) }
    draw()
    restore()
}

/** Where a hip is that lies at [x] beside the seat, and to one side of the body when that is seen from the front. */
internal fun hip(m: Mood, i: Int, x: Float): Float = x * m.body + (if (i % 2 == 0) -2.6f else 2.6f) * (1f - m.body)

/** How far a foot is above the edge, while the body is [air] above it. */
internal fun high(m: Mood, i: Int, air: Float): Float = -m.lift(i) - air * min(1f, m.lift(i) / 2f)

/** How wide a part is that has turned to [yaw]: at least [narrow], and mirrored below nothing. */
internal fun sided(yaw: Float, narrow: Float): Float = (if (yaw < 0f) -1f else 1f) * mix(narrow, 1f, kotlin.math.abs(yaw))

/** What a swimmer leaves on the water behind it, from [from] beside its seat on: two lines that open, and foam that sinks back. */
internal fun Pen.wake(m: Mood, from: Float, alpha: Float) {
    val much = kotlin.math.abs(m.wind) * m.go
    if (much < 0.02f) return
    val k = if (m.wind > 0f) -1f else 1f
    val long = 14f + 40f * much
    begin(); move(k * from, 0.7f); to(k * (from + long), 0.7f); fade(crest, k * from, k * (from + long), 1.7f, alpha * min(1f, much * 2f))
    begin(); move(k * (from + 4f), 3f); quad(k * (from + long * 0.5f), 3.8f, k * (from + long * 0.9f), 3.2f); fade(w1, k * from, k * (from + long), 1.2f, 0.7f * alpha * min(1f, much * 2f))
    for (i in 0 until 6) {
        val q = part(m.step * 1.5f + hash(i))
        dot(k * (from - 4f + 24f * q), 1f - 15f * q * (1f - q) * (0.4f + hash(i + 4)), (0.6f + 0.8f * hash(i + 8)) * (1f - 0.6f * q), crest, alpha * min(1f, much * 1.6f) * (1f - q))
    }
}

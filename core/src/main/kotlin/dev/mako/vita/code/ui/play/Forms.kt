package dev.mako.vita.code.ui.play

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

// What the later forms of the pets are made of. Each pet grows in its own drawing, by how far `first`, `second` and
// `third` have come. At 0 nothing of them is drawn, so a young pet is the one there always was.

/** A lock of hair, a whisker, a horn: broad where it grows, at [x] and [y], and gone at its tip. The bend and the tip are given from there, and [much] of its length is seen. */
internal fun Pen.taper(x: Float, y: Float, bendX: Float, bendY: Float, tipX: Float, tipY: Float, wide: Float, color: Int, much: Float = 1f, alpha: Float = 1f) {
    if (much <= 0.01f) return
    val long = max(0.001f, sqrt(bendX * bendX + bendY * bendY))
    val nx = -bendY / long * wide / 2f
    val ny = bendX / long * wide / 2f
    val bx = x + bendX * much
    val by = y + bendY * much
    begin(); move(x + nx, y + ny); quad(bx + nx * 0.7f, by + ny * 0.7f, x + tipX * much, y + tipY * much)
    quad(bx - nx * 0.7f, by - ny * 0.7f, x - nx, y - ny); quad(x - bendX / long * wide * 0.5f, y - bendY / long * wide * 0.5f, x + nx, y + ny); close(); fill(color, alpha)
}

/** The two sides of a bent leg share the same shoulder, bend and wrist. The paw grows out of the wrist. */
internal fun Pen.forepaw(
    x: Float, y: Float, bendX: Float, bendY: Float, tipX: Float, tipY: Float,
    size: Float, pad: Float, light: Int, dark: Int,
) {
    if (size < 0.02f) return
    val arm = max(0.1f, sqrt((bendX - x) * (bendX - x) + (bendY - y) * (bendY - y)))
    val wrist = max(0.1f, sqrt((tipX - bendX) * (tipX - bendX) + (tipY - bendY) * (tipY - bendY)))
    val sx = (y - bendY) * size / arm
    val sy = (bendX - x) * size / arm
    val wx = (bendY - tipY) * size / wrist
    val wy = (tipX - bendX) * size / wrist
    glow((x + tipX) * 0.5f, (y + tipY) * 0.5f + size * 0.66f, size * 1.82f, coal, 0.46f)
    val bx = 0.48f * (sx + wx)
    val by = 0.48f * (sy + wy)
    begin()
    move(x + sx, y + sy)
    quad(bendX + bx, bendY + by, tipX + 0.66f * wx, tipY + 0.66f * wy)
    quad(tipX + wy, tipY - wx, tipX - 0.66f * wx, tipY - 0.66f * wy)
    quad(bendX - bx, bendY - by, x - sx, y - sy)
    quad(x - 1.6f * sy, y + 1.6f * sx, x + sx, y + sy)
    close()
    ball(light, dark, tipX, tipY, size * 4.9f)
    save(); shift(tipX, tipY); grow(size, size)
    val h = 0.64f + 0.26f * pad
    begin(); move(-0.94f, 0.16f)
    curve(-0.94f, -h, -0.5f, -h, 0f, -h)
    curve(0.86f, -h, 1f, -0.12f, 0.94f, 0.25f)
    quad(0.87f, h, 0f, h); quad(-1f, h, -0.94f, 0.16f); close()
    down(light, tint(dark, light, 0.4f), -h, h)
    if (pad > 0.35f) for (i in -1..1 step 2) {
        begin(); move(i * 0.29f, h - 0.07f); quad(i * 0.23f, h - 0.24f, i * 0.31f, h - 0.39f)
        stroke(dark, 0.105f)
    }
    if (pad > 0.02f) for (i in -1..1) dot(i * 0.4f, -0.32f + abs(i) * 0.08f, 0.13f * pad, furHi)
    restore()
}

/** A leaf with a light and a dark half. It grows upwards, or where [angle] turns it. */
internal fun Pen.leaf(x: Float, y: Float, long: Float, wide: Float, angle: Float, light: Int, dark: Int, alpha: Float = 1f) {
    if (long <= 0.05f) return
    save(); shift(x, y); turn(angle)
    begin(); move(0f, 0f); curve(-wide, -long * 0.28f, -wide * 0.82f, -long * 0.72f, 0f, -long); quad(0.4f, -long * 0.5f, 0f, 0f); close(); fill(light, alpha)
    begin(); move(0f, 0f); curve(wide, -long * 0.28f, wide * 0.82f, -long * 0.72f, 0f, -long); quad(0.4f, -long * 0.5f, 0f, 0f); close(); fill(dark, alpha)
    restore()
}

/** A point that shines. */
internal fun Pen.shine(x: Float, y: Float, radius: Float, color: Int, much: Float = 1f) {
    if (much <= 0.01f) return
    glow(x, y, radius * 3.6f, color, 0.6f * clamp(much) * (0.45f + 0.55f * dark))
    dot(x, y, radius * clamp(much), tint(color, crest, 0.55f))
}

/** A flower with five petals. */
internal fun Pen.bloom(x: Float, y: Float, radius: Float, angle: Float, petal: Int, heart: Int, alpha: Float = 1f) {
    if (radius <= 0.05f) return
    begin()
    for (i in 0 until 5) {
        val a = angle + i * 1.2566f
        oval(x + cos(a) * radius * 0.58f, y + sin(a) * radius * 0.58f, radius * 0.46f, radius * 0.46f)
    }
    fill(petal, alpha); dot(x, y, radius * 0.32f, heart, alpha)
}

/** Something it does now and then, [every] of its seconds. It ends with its time, so that nothing rests half way. */
internal fun habit(m: Mood, every: Float, late: Float = 0f): Float = bell((part(m.t / every + late) - 0.5f) * 9f) * m.life

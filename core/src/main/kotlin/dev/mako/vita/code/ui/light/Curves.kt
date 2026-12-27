package dev.mako.vita.code.ui.light

import kotlin.math.exp

/** From 0 to 1 without a jolt at either end. */
fun ease(share: Float): Float = share.coerceIn(0f, 1f).let { it * it * it * (it * (it * 6f - 15f) + 10f) }

/** The same, quicker off the mark. */
fun soft(share: Float): Float = share.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

fun mix(from: Float, to: Float, share: Float) = from + (to - from) * share

/** 1 in the middle, and less to both sides of it. */
fun hill(x: Float) = exp(-x * x)

package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut

/**
 * Words that give way to others in the same place. The old ones are gone before the new ones begin, so two sentences
 * never lie on each other. [quick] is for names that change under a finger.
 */
class Handover(quick: Boolean = false) {
    private val out = if (quick) 50 else 90
    private val into = if (quick) 110 else 220
    internal val leaving: FiniteAnimationSpec<Float> = tween(out)
    internal val coming: FiniteAnimationSpec<Float> = tween(into, delayMillis = out)
    val leave = fadeOut(leaving)
    val come = fadeIn(coming)
}

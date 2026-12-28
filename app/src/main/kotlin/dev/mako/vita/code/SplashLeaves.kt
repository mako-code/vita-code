package dev.mako.vita.code

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.animation.doOnEnd
import dev.mako.vita.code.ui.opening.Waits

/**
 * How Android's splash screen goes: the mark stands until there is a page beneath it. Then it unfolds into the wave of the
 * page, see [dev.mako.vita.code.ui.opening.Opening], or where that does not suit it the mark goes first and
 * then the page comes, so that no mark ever lies over words. Either way the page can be used all the while, since the splash
 * screen takes no touch.
 *
 * [unfolds] is told what to do with how much of the splash screen is still to be seen, and says whether it does. [mark] finds the
 * mark on it, and [passes] hears that it goes the other way.
 */
internal class SplashLeaves(
    private val mark: (View) -> View? = { null }, private val passes: () -> Unit = {}, private val unfolds: (View, (Float) -> Unit) -> Boolean = { _, _ -> false },
) {
    /** What the page still has to have before the mark goes. */
    val waits = Waits()
    private var splash: View? = null
    private var remove = {}
    private var page = false

    /** Android has handed the [splash] over, which is gone after [remove]. */
    fun over(splash: View, remove: () -> Unit) {
        this.splash = splash
        this.remove = remove
        if (page) go() else splash.postDelayed(::go, Patience)
    }

    /** The page has been drawn once. */
    fun page() {
        page = true
        go()
    }

    private fun go() {
        val leaves = splash ?: return
        splash = null
        var there = true
        val unfolding = page && unfolds(leaves) { seen ->
            leaves.alpha = seen
            // It may be told so while the window is laid out, and no view may go then.
            if (seen == 0f && there) { there = false; leaves.post(remove) }
        }
        if (unfolding) return
        passes()
        val icon = mark(leaves)
        val finish = remove
        // One clock keeps the page moving in as the icon disappears. Chaining the two animations
        // left several solid frames between them, especially on high-refresh screens.
        val split = if (icon == null) 0f else Soft.getInterpolation(MarkGoes.toFloat() / Takes)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (icon == null) Takes - MarkGoes else Takes
            interpolator = Soft
            addUpdateListener {
                val progress = it.animatedFraction
                if (icon != null && progress < split) {
                    icon.alpha = 1f - progress / split
                } else {
                    icon?.alpha = 0f
                    leaves.alpha = (1f - progress) / (1f - split)
                }
            }
            doOnEnd { leaves.post(finish) }
            start()
        }
    }

    companion object {
        const val Takes = 250L

        /** The icon leaves before the page becomes visible. */
        const val MarkGoes = 100L

        /** The saved computers are read long before. Nobody looks at the mark for longer than this. */
        const val Patience = 500L
        private val Soft = PathInterpolator(0.4f, 0f, 0.2f, 1f)
    }
}

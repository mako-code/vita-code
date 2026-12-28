package dev.mako.vita.code.thread

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import dev.mako.vita.code.ui.motion.Springs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A paused frame clock must never strand a viewer at zero opacity or keep it intercepting Back. */
internal class CoverMotion(private val scope: CoroutineScope, private val onGone: () -> Unit) {
    private val progress = Animatable(0f)
    val value get() = progress.value
    var leaving by mutableStateOf(false)
        private set
    private var gone = false

    suspend fun enter() {
        if (leaving) return
        val opened = withTimeoutOrNull(FrameLimitMs) { progress.animateTo(1f, Springs.spatial()) }
        if (opened == null && !leaving) progress.snapTo(1f)
    }

    fun leave() {
        // A second Back finishes immediately, without popping the conversation too.
        if (leaving) return finish()
        leaving = true
        scope.launch {
            withTimeoutOrNull(FrameLimitMs) { progress.animateTo(0f, Springs.settle()) }
            finish()
        }
    }

    private fun finish() {
        if (gone) return
        gone = true
        onGone()
    }
}

// Both springs normally settle in under half a second. This delay uses the main looper, not frames.
private const val FrameLimitMs = 900L

@Composable
internal fun rememberCoverMotion(onGone: () -> Unit): CoverMotion {
    val scope = rememberCoroutineScope()
    val gone by rememberUpdatedState(onGone)
    val motion = remember(scope) { CoverMotion(scope) { gone() } }
    LaunchedEffect(motion) { motion.enter() }
    return motion
}

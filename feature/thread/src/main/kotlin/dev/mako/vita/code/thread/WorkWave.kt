package dev.mako.vita.code.thread

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Hero
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.motion.LocalAside
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.LocalWaveVisibility
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.opening.Lands
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.rememberWave

/** What the agents of one chat do, as the wave measures it. */
internal data class Doing(val works: Int = 0, val waits: Boolean = false) {
    val any: Boolean get() = works > 0 || waits
}

/** So far below the clock its light runs out, over [Fades]. There the letters of the title begin. */
private val Below = 13.dp
private val Fades = 21.dp

/** The clock stands at one side and the signs of the phone at the other. There the wave is only a shimmer. */
private val Signs = 92.dp
private val SignsEnd = 150.dp
private const val Shimmer = 0.6f

/** The mark of the app can become it, but at both sides and at its foot it is dimmer than the mark brings it. */
private val OnlyShimmers = Lands(whole = false)

/** When the work is over the wave runs out within about two seconds. */
private val RunsOut = spring<Float>(Spring.DampingRatioNoBouncy, 9f)

/**
 * The user's wave behind the clock, for as long as the agent of this chat works or waits for them. It takes no room and
 * ends above the title. While pages go by beside each other it stays where it is. A chat at rest has none.
 */
@Composable
internal fun WorkWave(doing: Doing, body: WaveBody) {
    val seen = remember { Animatable(if (doing.any) 1f else 0f) }
    var there by remember { mutableStateOf(doing.any) }
    LaunchedEffect(doing.any) {
        if (doing.any) there = true
        seen.animateTo(if (doing.any) 1f else 0f, if (doing.any) Springs.settle() else RunsOut)
        there = doing.any
    }
    val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    if (!there && !doing.any || clock <= 0.dp) return
    val ground = Vita.colors.ground
    val visibility = LocalWaveVisibility.current
    val aside = LocalAside.current
    val way = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    // It has nothing to do with a headline, a list that is pulled or a finger.
    val hero = remember { Hero() }
    Box(
        Modifier.fillMaxWidth().height(clock + Below).graphicsLayer {
            alpha = seen.value * visibility()
            translationX = aside() * size.width * way
        }.clipToBounds().drawWithCache {
            val clear = ground.copy(alpha = 0f)
            val from = 1f - Fades.toPx() / size.height
            val foot = Brush.verticalGradient(0f to clear, from.coerceAtLeast(0f) to clear, 1f to ground)
            val quiet = ground.copy(alpha = Shimmer)
            val side = (Signs.toPx() / size.width).coerceAtMost(0.34f)
            val end = (SignsEnd.toPx() / size.width).coerceAtMost(0.5f)
            val signs = Brush.horizontalGradient(0f to quiet, side to quiet, end to clear, 1f - end to clear, 1f - side to quiet, 1f to quiet)
            onDrawWithContent {
                drawContent()
                drawRect(signs)
                drawRect(foot)
            }
        },
    ) {
        CompositionLocalProvider(LocalHero provides hero) {
            Wave(
                rememberWave(LocalGraph.current.prefs, WavePlace.Home), waveEnergy(doing.works),
                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).requiredHeight(clock * 1.7f + 8.dp), waits = doing.waits, body = body, leads = LocalOnTop.current, on = ground, whole = { seen.value == 1f && aside() == 0f }, lands = OnlyShimmers,
            )
        }
    }
}

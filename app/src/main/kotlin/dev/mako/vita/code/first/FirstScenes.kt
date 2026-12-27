package dev.mako.vita.code.first

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.settings.PairScreen
import dev.mako.vita.code.ui.Destination
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.light.LocalLit
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.flow.first

/** Everything before Home. The pages are only words and buttons. They come and go over one [light], which goes on from the first to the last. */
@Composable
fun FirstScenes(workspace: Workspace, first: FirstStart, light: FirstLight, computer: EnvironmentConnection?) = Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
    // Ended after a computer was there and before the question, it goes on with that.
    remember { if (first.page != FirstPage.Start) light.risen = { 1f } }
    // Home moves the wave as soon as it is there.
    LightGround(light, { first.page != FirstPage.App && workspace.main.layers.none { !it.scene && !it.leaving && it.progress.value >= 1f } })
    // A link can open a page over the first one at any moment, and nobody can touch the film under it.
    LaunchedEffect(light) {
        snapshotFlow { workspace.front != null }.first { it }
        light.clock.skip()
    }
    CompositionLocalProvider(LocalLit provides light.lit) {
        AnimatedContent(first.page, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "scene") { page ->
            when (page) {
                FirstPage.Start -> Start(workspace, first, light)
                FirstPage.Met -> Met(computer, light) { workspace.startOver(); first.met() }
                FirstPage.Notices -> NoticesPage(light, first::done)
                // Home comes over this, and the light goes on until it is there.
                FirstPage.App -> Box(Modifier.fillMaxSize())
            }
        }
    }
}

private val Words = Handover()

/** What there is before a computer is connected. Whoever has been through it once is not welcomed again. */
@Composable
private fun Start(workspace: Workspace, first: FirstStart, light: FirstLight) = CompositionLocalProvider(LocalNavigator provides workspace.fromMain) {
    val welcomes = remember { first.fresh }
    SideEffect {
        light.calls = false
        // The light goes ahead of the words, so that it is nearly there when they come.
        light.risen = if (!welcomes) ({ 1f }) else ({ workspace.main.layers.maxOfOrNull { if (it.scene) it.progress.value * it.appear.value else 0f }?.coerceIn(0f, 1f)?.let { 1f - (1f - it) * (1f - it) } ?: 0f })
    }
    StageHost(workspace.main, root = { if (welcomes) Opening(light) else PairScreen(Route.Pair(), onClose = null) }, overlay = true) { Destination(workspace, workspace.main, it) }
}

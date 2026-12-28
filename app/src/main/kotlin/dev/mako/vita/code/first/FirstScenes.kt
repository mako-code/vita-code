package dev.mako.vita.code.first

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.settings.PairScreen
import dev.mako.vita.code.ui.Destination
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.light.LocalLit
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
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
                FirstPage.Notices -> NoticesPage(light, onDone = first::done)
                // Home comes over this, and the light goes on until it is there.
                FirstPage.App -> Box(Modifier.fillMaxSize())
            }
        }
    }
}

private val Words = Handover()

/** Reuse the first-run screens without resetting FirstStart or requiring a second pairing. */
@Composable
internal fun OnboardingAgain() {
    val navigator = LocalNavigator.current
    val light = rememberFirstLight(film = true)
    val onTop = LocalOnTop.current
    val ready by remember(light) { derivedStateOf { light.clock.over } }
    var notices by remember { mutableStateOf(false) }
    val rise by animateFloatAsState(if (notices) 1f else 0f, Springs.spatial(), label = "setup")
    val round = with(LocalDensity.current) { 27.dp.toPx() }
    fun back() { if (notices) notices = false else navigator.back() }
    fun sample() = navigator.replace(Route.Examples(replay = true))
    PageDock(DockForm.Hidden)
    BackHandler(onTop && notices) { back() }
    SideEffect {
        light.risen = { rise }
        if (!notices) light.calls = false
    }
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        LightGround(light, { onTop })
        AnimatedContent(notices, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "setup") { review ->
            if (review) NoticesPage(light, replay = true, onDone = { sample() })
            else FirstWords(
                light, stringResource(R.string.first_review_notifications), { notices = true },
                stringResource(R.string.first_look), { sample() },
                onConnect = { navigator.open(Route.Pair(), it, round) },
            )
        }
        if (ready) IconButton(
            if (notices) Icons.Back else Icons.Close,
            stringResource(if (notices) CoreR.string.core_back else CoreR.string.core_close),
            Modifier.safeDrawingPadding().padding(start = 6.dp, top = 4.dp), onClick = { back() },
        )
    }
}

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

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

/** One wave connects the welcome, device preferences, pairing and notification screens. */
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

/** Playback never resets a paired user's first-run state or opens a sample without asking. */
@Composable
internal fun OnboardingAgain() {
    val navigator = LocalNavigator.current
    var setup by rememberSaveable { mutableStateOf<SetupPosition?>(null) }
    var notices by rememberSaveable { mutableStateOf(false) }
    // A locale or configuration change can recreate the activity in the middle of replay.
    val light = rememberFirstLight(film = setup == null && !notices)
    val onTop = LocalOnTop.current
    val ready by remember(light) { derivedStateOf { light.clock.over } }
    val rise by animateFloatAsState(if (notices || setup != null) 1f else 0f, Springs.settle(), label = "setup")
    fun back() { if (notices) notices = false else navigator.back() }
    PageDock(DockForm.Hidden)
    BackHandler(onTop && notices) { back() }
    SideEffect {
        light.risen = { rise }
        if (!notices) light.calls = false
    }
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        LightGround(light, { onTop })
        AnimatedContent(notices, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "alerts") { review ->
            if (review) NoticesPage(light, replay = true, onDone = navigator::back)
            else BeforePair(light, setup, replay = true, active = onTop && !notices, change = { setup = it }) {
                notices = true
            }
        }
        if (ready && (notices || setup == null)) IconButton(
            if (notices) Icons.Back else Icons.Close,
            stringResource(if (notices) CoreR.string.core_back else CoreR.string.core_close),
            Modifier.safeDrawingPadding().padding(start = 6.dp, top = 4.dp), onClick = { back() },
        )
    }
}

@Composable
private fun BeforePair(
    light: FirstLight, setup: SetupPosition?, replay: Boolean, active: Boolean, change: (SetupPosition?) -> Unit,
    finish: (Rect) -> Unit,
) {
    AnimatedContent(setup != null, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "phone setup") { choosing ->
        if (choosing) {
            // Keep the outgoing page intact while the wave settles back into the welcome screen.
            var last by remember { mutableStateOf(setup ?: SetupPosition()) }
            if (setup != null) SideEffect { last = setup }
            PhoneSetup(setup ?: last, replay, active && setup != null, change, finish)
        } else Opening(light, replay) { change(SetupPosition()) }
    }
}

/** A returning user who disconnected every machine goes directly to pairing. */
@Composable
private fun Start(workspace: Workspace, first: FirstStart, light: FirstLight) = CompositionLocalProvider(LocalNavigator provides workspace.fromMain) {
    val welcomes = remember { first.fresh }
    val rise by animateFloatAsState(if (!welcomes || first.setup != null) 1f else 0f, Springs.settle(), label = "welcome")
    val round = with(LocalDensity.current) { 27.dp.toPx() }
    SideEffect {
        light.calls = false
        light.risen = {
            val pairing = workspace.main.layers.maxOfOrNull { if (it.scene) it.progress.value * it.appear.value else 0f }?.coerceIn(0f, 1f) ?: 0f
            maxOf(rise, 1f - (1f - pairing) * (1f - pairing))
        }
    }
    StageHost(workspace.main, root = {
        if (welcomes) BeforePair(
            light, first.setup, replay = false,
            active = workspace.front == null && !workspace.sheets.open && first.page == FirstPage.Start,
            change = first::show,
        ) { workspace.fromMain.open(Route.Pair(), it, round) }
        else PairScreen(Route.Pair(), onClose = null)
    }, overlay = true) { Destination(workspace, workspace.main, it) }
}

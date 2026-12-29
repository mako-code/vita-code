package dev.mako.vita.code.first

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.settings.PairScreen
import dev.mako.vita.code.ui.Destination
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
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

/** One wave connects the introduction, pairing, notification choices and phone preferences. */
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
                FirstPage.Setup -> FirstSetup(workspace, first, light)
                // Home comes over this, and the light goes on until it is there.
                FirstPage.App -> Box(Modifier.fillMaxSize())
            }
        }
    }
}

private val Words = Handover()

/** Pairing is complete. Full settings pages can still open above a step and return to it. */
@Composable
private fun FirstSetup(workspace: Workspace, first: FirstStart, light: FirstLight) =
    CompositionLocalProvider(LocalNavigator provides workspace.fromMain) {
        StageHost(workspace.main, root = {
            SetupSteps(
                light, first.setup, replay = false,
                active = first.page == FirstPage.Setup && workspace.front == null && !workspace.sheets.open,
                change = { if (it != null) first.show(it) }, finish = first::done,
            )
        }, overlay = true) { Destination(workspace, workspace.main, it) }
    }

/** On replay the user can keep the connected machines or add another. Never reset a draft or first-run state. */
@Composable
internal fun OnboardingAgain() {
    val navigator = LocalNavigator.current
    var setup by rememberSaveable { mutableStateOf<SetupPosition?>(null) }
    val light = rememberFirstLight(film = setup == null)
    val onTop = LocalOnTop.current
    val machines = LocalGraph.current.environments.connections
    var beforePairing by rememberSaveable { mutableStateOf<Int?>(null) }
    // A successful addition returns to the first preference. Cancelling leaves the welcome page intact.
    LaunchedEffect(onTop) {
        val before = beforePairing
        if (onTop && before != null) {
            val current = machines.first { it != null }.orEmpty()
            beforePairing = null
            if (current.size > before && setup == null) setup = SetupPosition()
        }
    }
    val ready by remember(light) { derivedStateOf { light.clock.over } }
    val rise by animateFloatAsState(if (setup == null) 0f else 1f, Springs.settle(), label = "setup")
    PageDock(DockForm.Hidden)
    SideEffect { light.risen = { rise } }
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        LightGround(light, { onTop })
        AnimatedContent(setup != null, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "replay") { choosing ->
            if (choosing) {
                var last by remember { mutableStateOf(setup ?: SetupPosition()) }
                if (setup != null) SideEffect { setup?.let { last = it } }
                SetupSteps(light, setup ?: last, replay = true, active = onTop && setup != null,
                    change = { setup = it }, finish = navigator::back)
            } else {
                Opening(light, onPair = { beforePairing = machines.value?.size }) {
                    if (onTop) setup = SetupPosition()
                }
                if (ready) IconButton(
                    Icons.Close, stringResource(CoreR.string.core_close),
                    Modifier.safeDrawingPadding().padding(start = 6.dp, top = 4.dp), onClick = navigator::back,
                )
            }
        }
    }
}

/** A returning user who disconnected every machine goes directly to pairing. */
@Composable
private fun Start(workspace: Workspace, first: FirstStart, light: FirstLight) = CompositionLocalProvider(LocalNavigator provides workspace.fromMain) {
    val welcomes = remember { first.fresh }
    SideEffect {
        light.calls = false
        light.risen = {
            val pairing = workspace.main.layers.maxOfOrNull { if (it.scene) it.progress.value * it.appear.value else 0f }?.coerceIn(0f, 1f) ?: 0f
            if (welcomes) 1f - (1f - pairing) * (1f - pairing) else 1f
        }
    }
    StageHost(workspace.main, root = {
        if (welcomes) Opening(light) else PairScreen(Route.Pair(), onClose = null)
    }, overlay = true) { Destination(workspace, workspace.main, it) }
}

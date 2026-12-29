package dev.mako.vita.code.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.R
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Activity
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.data.activity
import dev.mako.vita.code.data.steps
import dev.mako.vita.code.first.LocalExamples
import dev.mako.vita.code.first.NeedsComputer
import dev.mako.vita.code.home.HomePane
import dev.mako.vita.code.home.rememberTroublePage
import dev.mako.vita.code.review.IssuesPane
import dev.mako.vita.code.review.PullRequestsPane
import dev.mako.vita.code.settings.SettingsPane
import dev.mako.vita.code.settings.UsagePane
import dev.mako.vita.code.thread.GalleryPane
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.RestingDock
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.motion.Follow
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.light.LocalWaveBody
import dev.mako.vita.code.ui.light.WaveReach
import dev.mako.vita.code.ui.motion.PlacePage
import dev.mako.vita.code.ui.motion.LocalWaveVisibility
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.opening.Lands
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.rememberWave
import kotlinx.coroutines.CancellationException

/** So far a back gesture that is held goes on the way to Home. The place that is left is still there, and Home not yet. */
private const val BackHeld = 0.34f

/** A place of the app. Home comes first and has no [setting], because it always stays. */
enum class Place(@StringRes val title: Int, val icon: String, val setting: HomeTab?) {
    Home(R.string.app_home, Icons.Home, null),
    PullRequests(R.string.app_pull_requests, Icons.PullRequest, HomeTab.PullRequests),
    Issues(R.string.app_issues, Icons.Issue, HomeTab.Issues),
    Gallery(CoreR.string.core_gallery, Icons.Pictures, HomeTab.Gallery),
    Usage(R.string.app_usage, Icons.Gauge, HomeTab.Usage),
    Settings(R.string.app_settings, Icons.Gear, null);

    /** Which of the user's waves it has. Usage shows strands of its own instead. */
    val wave: WavePlace? get() = when (this) {
        Home -> WavePlace.Home
        PullRequests -> WavePlace.PullRequests
        Issues -> WavePlace.Issues
        Gallery, Usage, Settings -> null
    }

    @Composable
    fun tab() = Tab(stringResource(title), icon, apart = this == Settings, number = ordinal)
}

/** The places in the bar. A hidden one is there for as long as a link or "Show all" has led to it. A rail has a button of its own for the settings, which open over everything there. */
@Composable
fun rememberPlaces(workspace: Workspace): List<Place> {
    val hidden by LocalGraph.current.prefs.state(DevicePrefs.hiddenTabs)
    val rail = workspace.room.rail
    // A regular tab switch changes the selection, but only visiting a hidden tab changes this list.
    return remember(workspace, hidden, rail) {
        derivedStateOf {
            Place.entries.filter {
                if (it == Place.Settings) !rail else it.setting == null || it.setting !in hidden || it == workspace.place
            }
        }
    }.value
}

/** The lists. What the bar holds for them are the places of the app, unless there is a rail beside them. */
@Composable
fun Shell(workspace: Workspace, places: List<Place>, covered: () -> Boolean) {
    val rail = workspace.room.rail
    val here = workspace.place
    val frame = workspace.frame
    // The part of the page a keyboard belongs to. One for a new thread is the bar's own.
    var writes by remember { mutableStateOf(false) }
    val passage = workspace.passage
    // A page over the list goes first. This handler lies deeper than the one of the pages, so it would win.
    PredictiveBackHandler(enabled = here != Place.Home && (workspace.room.panes || workspace.main.top == null)) { events ->
        try {
            passage.hold()
            events.collect { passage.pull(-it.progress * BackHeld, Place.Home.ordinal) }
            workspace.choose(Place.Home)
        } catch (_: CancellationException) {
            passage.settle()
        }
    }
    SideEffect {
        frame.toHome = { wish -> frame.wish = wish; workspace.goTo(Place.Home) }
    }
    val isCovered by rememberUpdatedState(covered)
    LaunchedEffect(frame) { snapshotFlow { isCovered() }.collect { frame.covered = it } }
    LaunchedEffect(workspace) {
        snapshotFlow { workspace.over.top != null || !workspace.room.panes && !workspace.listAfloat && workspace.main.top != null }.collect { frame.under = it }
    }
    LaunchedEffect(workspace) {
        snapshotFlow { (workspace.main.top as? Route.Thread)?.takeIf { workspace.room.panes } }
            .collect { open -> frame.openThread = open?.let { "${it.environmentId}:${it.threadId}" } }
    }
    if (!rail) RestingDock(placesDock(workspace, places) { writes })
    val hero = LocalHero.current
    Box(Modifier.fillMaxSize().onFocusChanged { writes = it.hasFocus }) {
        // Beside other panes the wave runs behind the rail as well, so the whole window draws it.
        if (!workspace.room.panes) Backdrop(here, !covered(), Modifier.fillMaxWidth())
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Only a list that can be put away has something above it.
            val away = workspace.room.panes && !workspace.listCrowded && !workspace.laidAlone || workspace.listOver
            SideEffect { hero.lowered = if (away) 54.dp else 0.dp }
            if (away) Box(Modifier.align(Alignment.End).height(54.dp).padding(top = 6.dp, end = 8.dp)) {
                // Its room stays, so that nothing moves when a page opens beside it.
                if (workspace.listOver || workspace.main.top != null) IconButton(ListIcon, stringResource(R.string.app_hide_list), tint = Vita.colors.muted, onClick = workspace::toggleList)
            }
            Box(Modifier.weight(1f).onGloballyPositioned { hero.touch.listLeft = it.positionInRoot().x; hero.touch.listWidth = it.size.width.toFloat() }) { Panes(passage, places, here, if (rail) dockPadding(24.dp) else dockPadding()) }
        }
        SoftTop(hero)
    }
}

/** A page over the lists, with the places in the bar as long as it puts nothing else there, if it is one [ofSettings]. */
@Composable
fun OverPlaces(workspace: Workspace, places: List<Place>, route: Route, content: @Composable () -> Unit) {
    if (workspace.room.rail || !route.ofSettings) return content()
    var writes by remember { mutableStateOf(false) }
    // Usage opens these same pages inside its own tab. Other links may arrive over any list,
    // which should still be there for Back without lending its name or icon to Settings.
    val owner = if (workspace.place == Place.Usage && route.ofUsage) Place.Usage else Place.Settings
    RestingDock(placesDock(workspace, places, owner) { writes })
    Box(Modifier.fillMaxSize().onFocusChanged { writes = it.hasFocus }) { content() }
}

/** The tab bar follows the current list unless a page supplies its own [owner]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun placesDock(workspace: Workspace, places: List<Place>, owner: Place? = null, writes: () -> Boolean): DockForm {
    val graph = LocalGraph.current
    val frame = workspace.frame
    // Only Home tells the frame about itself, and only while it is on screen.
    val here = owner ?: workspace.place
    val speaks = owner == null && here == Place.Home
    val aside = speaks && frame.busy || writes() && WindowInsets.isImeVisible
    val tabs = places.map { it.tab() }
    val told = placesNow(places, here, workspace.read?.words)
    // One of the two says it. What was seen on Home is no news in another place.
    val onHome = speaks && frame.warns
    val now = rememberUpdatedState(if (onHome) told.copy(trouble = null) else told)
    val strains by rememberStrains()
    val trouble = told.trouble?.words
    LaunchedEffect(workspace, onHome, trouble, strains) {
        val computers = strains.filterValues { it }.keys
        // Without one the trouble is just over, and forgetting it is up to [ForgetsTrouble].
        if (onHome && trouble != null && computers.isNotEmpty()) workspace.read = ReadTrouble(trouble, computers)
    }
    val showTrouble by rememberUpdatedState(rememberTroublePage(frame))
    return if (aside) DockForm.Hidden else remember(tabs, here, owner, graph, workspace) {
            DockForm.Places(
                tabs, places.indexOf(here).coerceAtLeast(0), { now.value },
                onNew = { workspace.fromList.open(workspace.newTask(graph, speaks)) },
                onTrouble = { showTrouble() }, onOpen = { now.value.trouble?.let { workspace.read = ReadTrouble(it.words, strains.filterValues { strained -> strained }.keys) } },
                passage = if (owner == null) workspace.passage else null,
                onSelect = { if (workspace.main.top != null) workspace.goTo(places[it]) else if (places[it] == here) workspace.chooseAgain() else workspace.choose(places[it]) },
            )
        }
}

/** What scrolls up fades below the clock instead of being cut there. At the top of a page there is nothing to fade. */
@Composable
private fun SoftTop(hero: Hero) {
    val ground = Vita.colors.ground
    val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Spacer(
        Modifier.fillMaxWidth().height(clock + 28.dp).drawWithCache {
            val solid = clock.toPx() / size.height
            val fade = Brush.verticalGradient(0f to ground, solid to ground, solid + (1f - solid) * 0.45f to ground.copy(alpha = 0.62f), 1f to ground.copy(alpha = 0f))
            onDrawBehind { drawRect(fade, alpha = hero.under(40.dp.toPx())) }
        },
    )
}

/** The wave behind the clock and the room above a headline. It is [whole] where nothing hides an end of it. It is as high as that room asks for, and leaves with the headline. From one place to another it only takes on what that one has to measure. */
@Composable
fun Backdrop(here: Place, running: Boolean, modifier: Modifier, whole: () -> Boolean = { true }) {
    val environments = LocalGraph.current.environments
    val activity by remember(environments) { environments.activity() }.collectAsStateWithLifecycle(Activity())
    val hero = LocalHero.current
    // Those who wait come first in the list, and so along the wave.
    val own = hero.page(here.ordinal).measure
    // After the first start it is the wave that has led there.
    val led = LocalWaveBody.current
    val body = remember { led ?: WaveBody(asked = hero.pull.asked) }
    if (own == null) body.Follow(remember(environments) { environments.steps() })
    val (works, waits, at) = own ?: Measure(activity.working.size, activity.needsYou.isNotEmpty(), wavePlace(0, activity.needsYou.size + activity.working.size))
    val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val visibility = LocalWaveVisibility.current
    val leaves = with(LocalDensity.current) { HeadLeaves.toPx() }
    Wave(
        rememberWave(LocalGraph.current.prefs, here.wave), waveEnergy(works),
        modifier.height((clock + hero.lowered + HeadRoom) * WaveReach).graphicsLayer {
            val position = hero.there(HeadLeaves.toPx())
            alpha = position * visibility()
            translationY = (position - 1f) * 60.dp.toPx()
        },
        running = running, waits = waits, waitsAt = at, lean = { (hero.passage?.number ?: 0f) * 0.42f }, body = body,
        on = Vita.colors.ground, whole = { hero.there(leaves) == 1f }, lands = remember { Lands(across = whole) },
    )
}

/** Keep visited tabs ready to return to, except the image gallery. */
@Composable
private fun Panes(passage: Passage, places: List<Place>, current: Place, padding: PaddingValues) {
    val visited = remember { mutableSetOf<Place>() }
    // The gallery can own decoded pictures and chat sessions. Retain its scroll position only.
    val gallery = rememberSaveableStateHolder()
    SideEffect { if (current != Place.Gallery) visited += current }
    // One that is hidden is there for as long as it can be seen.
    Place.entries.filter { it == current || it in visited && it in places || passage.has(it.ordinal) }.forEach { place ->
        key(place) {
            PlacePage(passage, place.ordinal, stringResource(place.title), place == current) {
                if (place == Place.Gallery) gallery.SaveableStateProvider(place.name) { Pane(place, padding) }
                else Pane(place, padding)
            }
        }
    }
}

/** There are examples of Home alone. */
@Composable
private fun Pane(place: Place, padding: PaddingValues) = if (LocalExamples.current != null && place != Place.Home) NeedsComputer() else when (place) {
    Place.Home -> HomePane(padding)
    Place.PullRequests -> PullRequestsPane(padding)
    Place.Issues -> IssuesPane(padding)
    Place.Gallery -> GalleryPane()
    Place.Usage -> UsagePane()
    Place.Settings -> SettingsPane()
}

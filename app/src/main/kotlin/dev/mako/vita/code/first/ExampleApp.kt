package dev.mako.vita.code.first

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.composer.polishShown
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ExampleWorld
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Home
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalScreenKeys
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ScreenKeys
import dev.mako.vita.code.ui.Window
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.rememberHinge
import dev.mako.vita.code.ui.rememberWorkspace
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.tour.Tour
import dev.mako.vita.code.ui.tour.TourHost
import dev.mako.vita.code.ui.tour.TourSpot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.press

/** The step the tour is at, held by the whole window. An app that Android ended comes back to it. */
val LocalTourStep = staticCompositionLocalOf<MutableState<String?>> { mutableStateOf(null) }
val TourStep = Saver<MutableState<String?>, String>({ it.value.orEmpty() }) { mutableStateOf(it.ifEmpty { null }) }

/** What the screens may know while they show examples. A [replay] leads back to Settings. */
@Stable
class Examples(val replay: Boolean, val leave: (Rect) -> Unit, private val real: Prefs?, private val begin: () -> Unit) {
    /** A replay offers the tour each time, independently of the one-time offer on Home. */
    var offersTour by mutableStateOf(real?.get(FirstPrefs.tourGone) != true)
        private set

    fun takeTour() = begin()
    fun refuseTour() {
        offersTour = false
        real?.set(FirstPrefs.tourGone, true)
    }
}

/** Null everywhere but among the examples. */
val LocalExamples = staticCompositionLocalOf<Examples?> { null }

/** The app's parts around a computer that is only an example, for as long as somebody looks at it. */
private class Around(real: Graph, words: android.content.res.Resources) {
    private val scope = CoroutineScope(SupervisorJob(real.scope.coroutineContext.job) + Dispatchers.Default)
    private val context = real.context.also(ExampleWorld::clear)
    val computer = ExampleComputer(words, scope)
    val graph = Graph.examples(real, scope, computer.world)

    fun end() {
        scope.cancel()
        ExampleWorld.clear(context)
    }
}

/**
 * The whole app once more, with a few made-up threads and no computer. The screens are the real ones and only what
 * they are fed with is not. With [Route.Examples.tour] the cards guide the user through the controls.
 */
@Composable
fun ExampleApp(route: Route.Examples) {
    val real = LocalGraph.current
    val outer = LocalNavigator.current
    val words = LocalResources.current
    val around = remember { Around(real, words) }
    DisposableEffect(around) { onDispose(around::end) }
    val workspace = rememberWorkspace()
    // Only first-run and Home tours share saved progress and one-time hints.
    val progress = real.prefs.takeUnless { route.replay }
    val step = if (route.replay) null else LocalTourStep.current
    var led by remember { mutableStateOf(step?.value?.let { Tour(TourSpot.valueOf(it)) } ?: if (route.tour) Tour() else null) }
    if (step != null) {
        LaunchedEffect(step) { snapshotFlow { led?.spot?.name }.collect { step.value = it } }
        DisposableEffect(step) { onDispose { step.value = null } }
    }
    val examples = remember {
        val leave: (Rect) -> Unit = { if (route.replay) outer.back() else outer.replace(Route.Pair()) }
        Examples(route.replay, leave, progress) { led = Tour() }
    }
    // Taken is taken, however far somebody goes.
    LaunchedEffect(led != null) { if (led != null) examples.refuseTour() }
    LaunchedEffect(led?.spot) {
        if (led?.spot == TourSpot.Polish && around.graph.prefs[DevicePrefs.writingHelp].allows(SmartFeature.Polish)) {
            polishShown(around.graph.prefs)
            progress?.let(::polishShown)
        }
    }
    // The bar of the page this lies on stays empty. The examples bring their own.
    PageDock(DockForm.Hidden)

    /** A tour taken inside the sample returns to its Home. A direct tour returns to the page that opened it. */
    fun end() {
        led = null
        if (route.tour) outer.back() else workspace.goTo(Place.Home).also { workspace.frame.toTop++ }
    }

    fun go(by: Int) {
        val now = led ?: return
        val next = TourSpot.entries.getOrNull(now.spot.ordinal + by) ?: return end()
        now.show(next)
    }
    CompositionLocalProvider(LocalGraph provides around.graph, LocalExamples provides examples, LocalNavigator provides workspace.fromOutside, LocalScreenKeys provides remember { ScreenKeys() }) {
        // The tour says itself where one is, and how to leave.
        Sample(examples.takeIf { !route.tour && led == null }) {
            TourHost(led, onNext = { go(1) }, onBack = { if (led?.spot == TourSpot.entries.first()) end() else go(-1) }, onLeave = { end() }) {
                Window(workspace) { Home(workspace, rememberHinge()) }
            }
        }
    }
    led?.let { Leads(it, workspace, around.computer, around.graph) }
}

/** Something of the examples stands open over the page. The plus of the bar opens a page of its own. */
private fun Workspace.busy(spot: TourSpot) = sheets.covers || main.raised || spot == TourSpot.Bar && front != null

/** Brings the page of each step to the front and closes what the last one left open. It never goes on by itself. */
@Composable
private fun Leads(tour: Tour, workspace: Workspace, computer: ExampleComputer, graph: Graph) {
    LaunchedEffect(tour, tour.spot) {
        val spot = tour.spot
        tour.rail = workspace.room.rail
        // What an earlier step left open.
        workspace.sheets.leave()
        workspace.main.foldPlaces()
        workspace.main.foldCard()
        if (spot == TourSpot.Polish || spot == TourSpot.Send || spot == TourSpot.Push || spot == TourSpot.Tools || spot == TourSpot.Model) {
            graph.drafts.awaitLoaded()
            val draft = graph.drafts.open(Drafts.thread(ExampleWorld.Id, ExampleComputer.DraftChat))
            if ((spot == TourSpot.Polish || spot == TourSpot.Send) && draft.blank) draft.setText(computer.roughWords)
            val chat = Route.Thread(ExampleWorld.Id, ExampleComputer.DraftChat, graph.environments.find(ExampleWorld.Id)?.shell?.value?.threads?.get(ExampleComputer.DraftChat)?.title.orEmpty())
            val front = workspace.front as? Route.Thread
            // Somebody has pushed the header aside, and goes back to where the tour is.
            if (front == null) workspace.fromOutside.open(chat) else if (front.threadId != chat.threadId) workspace.main.replace(chat)
        } else {
            if (workspace.place != Place.Home || workspace.front != null) workspace.goTo(Place.Home) else workspace.frame.toTop++
            if (spot == TourSpot.Answer) computer.asksAgain()
        }
    }
    LaunchedEffect(tour) { snapshotFlow { workspace.busy(tour.spot) }.collect { tour.aside = it } }
    // Only held and not touched on this step. A chat that opens all the same goes back into its row.
    LaunchedEffect(tour) { snapshotFlow { tour.spot == TourSpot.Thread && workspace.main.top != null }.collect { if (it) workspace.main.pop() } }
}

/** Stands where the examples end: what is really on a computer. */
@Composable
fun NeedsComputer(modifier: Modifier = Modifier) {
    if (LocalExamples.current == null) return
    // SampleLine already offers to connect. Go back within the sample, whether this is a tab or a page.
    val back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
    Box(modifier.fillMaxSize().background(Vita.colors.ground).statusBarsPadding(), contentAlignment = Alignment.Center) {
        Empty(
            stringResource(R.string.first_needs), stringResource(R.string.first_needs_computer),
            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()),
            action = stringResource(R.string.app_back), onAction = back::onBackPressed,
        )
    }
}

/**
 * All pages of the examples, and below them for as long as somebody looks around a line that says what this is and leads
 * out of it. It stands on the keyboard and on the bar of Android, where the pages leave that room free themselves. So they
 * begin in the corner of the window as ever, and only end earlier by the height of that line.
 */
@Composable
internal fun Sample(examples: Examples?, pages: @Composable () -> Unit) {
    val edge = WindowInsets.navigationBars.union(WindowInsets.ime)
    Layout({
        Box(propagateMinConstraints = true) { pages() }
        if (examples != null) SampleLine(examples)
    }, Modifier.fillMaxSize().background(Vita.colors.ground)) { parts, constraints ->
        val line = parts.getOrNull(1)?.measure(constraints.copy(minHeight = 0))
        val taken = line?.height ?: 0
        val shown = parts[0].measure(Constraints.fixed(constraints.maxWidth, (constraints.maxHeight - taken).coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            shown.place(0, 0)
            line?.place(0, constraints.maxHeight - taken - edge.getBottom(this@Layout))
        }
    }
}

@Composable
private fun SampleLine(examples: Examples) {
    val at = remember { arrayOf(Rect.Zero) }
    Box(Modifier.fillMaxWidth().background(Vita.colors.ground), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.first_examples), Vita.type.label, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 2)
            Box(
                Modifier.weight(1f, fill = false).onGloballyPositioned { at[0] = it.boundsInRoot() }.press { examples.leave(at[0]) }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(if (examples.replay) R.string.first_leave else R.string.first_connect), Vita.type.label, maxLines = 2) }
        }
    }
}

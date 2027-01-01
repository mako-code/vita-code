package dev.mako.vita.code.ui

import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.R
import dev.mako.vita.code.composer.AddProjectScreen
import dev.mako.vita.code.composer.DictationPill
import dev.mako.vita.code.composer.LocalWaitingChats
import dev.mako.vita.code.composer.NewThreadScreen
import dev.mako.vita.code.composer.RequestAnswer
import dev.mako.vita.code.composer.WaitingChats
import dev.mako.vita.code.connect.ConnectPrompts
import dev.mako.vita.code.connect.LocalNetworkPrompt
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ExampleWorld
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.VaultNews
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.first.ExampleApp
import dev.mako.vita.code.first.FilmAgain
import dev.mako.vita.code.first.FirstPage
import dev.mako.vita.code.first.FirstScenes
import dev.mako.vita.code.first.FirstStart
import dev.mako.vita.code.first.LocalExamples
import dev.mako.vita.code.first.OnboardingAgain
import dev.mako.vita.code.first.LocalTourStep
import dev.mako.vita.code.first.NeedsComputer
import dev.mako.vita.code.first.Note
import dev.mako.vita.code.VitaApp
import dev.mako.vita.code.settings.LocalUpdates
import dev.mako.vita.code.update.UpdatePlace
import dev.mako.vita.code.update.afterUpdate
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.first.TourStep
import dev.mako.vita.code.first.film.FilmPrefs
import dev.mako.vita.code.first.rememberFirstLight
import dev.mako.vita.code.home.ArchiveScreen
import dev.mako.vita.code.home.BookmarksScreen
import dev.mako.vita.code.links.Incoming
import dev.mako.vita.code.links.LinkOpener
import dev.mako.vita.code.links.launch
import dev.mako.vita.code.links.receive
import dev.mako.vita.code.live.BrowserScreen
import dev.mako.vita.code.live.DeviceScreen
import dev.mako.vita.code.live.LocalPreviewScreen
import dev.mako.vita.code.live.TerminalScreen
import dev.mako.vita.code.review.AttachmentScreen
import dev.mako.vita.code.review.file.WebPdfScreen
import dev.mako.vita.code.review.FileScreen
import dev.mako.vita.code.review.FilesScreen
import dev.mako.vita.code.review.IssueScreen
import dev.mako.vita.code.review.issue.IssueDraftSheet
import dev.mako.vita.code.review.PullRequestDiffScreen
import dev.mako.vita.code.review.PullRequestScreen
import dev.mako.vita.code.review.ReviewParts
import dev.mako.vita.code.review.ReviewScreen
import dev.mako.vita.code.settings.EnvironmentScreen
import dev.mako.vita.code.settings.LocalPairShelf
import dev.mako.vita.code.settings.PairScreen
import dev.mako.vita.code.settings.PairShelf
import dev.mako.vita.code.settings.PermissionNotices
import dev.mako.vita.code.settings.SettingsScreen
import dev.mako.vita.code.system.RecentThread
import dev.mako.vita.code.system.RecentThreads
import dev.mako.vita.code.system.remembered
import dev.mako.vita.code.thread.CardPictures
import dev.mako.vita.code.thread.PicturesScreen
import dev.mako.vita.code.thread.ThreadScreen
import dev.mako.vita.code.thread.WorkflowDraftSheet
import dev.mako.vita.code.thread.WorkflowRunScreen
import dev.mako.vita.code.thread.WorkflowsScreen
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.light.LocalWaveBody
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.motion.Solid
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.opening.Beneath
import dev.mako.vita.code.ui.opening.HoldsOpening
import dev.mako.vita.code.ui.opening.LocalOpening
import dev.mako.vita.code.ui.opening.LocalWaits
import dev.mako.vita.code.ui.opening.Opening
import dev.mako.vita.code.ui.opening.OpeningGround
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.watch.Watch
import dev.mako.vita.protocol.LinkedTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

@Composable
fun App(graph: Graph, watch: Watch, incoming: Incoming?, startOver: Boolean = false, onPage: () -> Unit = {}, onTaken: () -> Unit) {
    // Android may end the app while it is away. It then comes back on the tab it was left on, with the pages that lay open there.
    val updates = (graph.context as? VitaApp)?.updates
    val restored = remember { if (updates != null && !startOver) graph.afterUpdate() else null }
    var last by rememberSaveable { mutableStateOf(restored?.place ?: Place.Home) }
    val pages = rememberSaveable(saver = OpenPages.Saver) { OpenPages(restored?.pages ?: OpenPages.Kept()) }
    var read by rememberSaveable(stateSaver = ReadTrouble.Saver) { mutableStateOf(null) }
    val pairing = rememberSaveable(saver = PairShelf.Saver) { PairShelf() }
    val touring = rememberSaveable(saver = TourStep) { mutableStateOf<String?>(null) }
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val room = roomOf()
    val workspace = rememberWorkspace {
        if (!startOver) {
            it.place = last
            it.reopen(pages.before, room)
            // Whoever was writing goes on writing.
            if (pages.before.writes) (it.front as? Route.Thread)?.let { chat -> graph.drafts.open(Drafts.thread(chat.environmentId, chat.threadId)).focusAsked++ }
        }
        it.read = read
        // A new thread that was just sent comes back as its chat.
        fun List<Route>.sent() = map { page -> if (page is Route.NewThread) graph.drafts.leadsTo ?: page else page }
        pages.now = { it.open().run { copy(main.sent(), side, over.sent(), writes = keyboard.getBottom(density) > 0 && !it.sheets.open) } }
        // A screen that is made anew is the other way in which a page can go.
        PageTrail.say("${PageTrail.names(it.open().all)} on a new screen at ${it.place.name}${if (startOver) ", since a page has failed" else ""}")
    }
    LaunchedEffect(workspace) {
        var before = workspace.open().all
        snapshotFlow { workspace.open().all }.collect { now -> PageTrail.tell(before, now); before = now }
    }
    LaunchedEffect(workspace) { snapshotFlow { workspace.place }.collect { last = it } }
    LaunchedEffect(workspace) { snapshotFlow { workspace.read }.collect { read = it } }
    val hinge = rememberHinge()
    val opener = remember(workspace) { LinkOpener(graph, workspace.fromOutside, { Triple(workspace.front, workspace.place, workspace.sheets.open) }) { tab ->
            if (tab == LinkedTab.Threads) workspace.frame.wish = HomeWish.Threads
            workspace.goTo(
                when (tab) {
                    null, LinkedTab.Threads -> Place.Home
                    LinkedTab.PullRequests -> Place.PullRequests
                    LinkedTab.Issues -> Place.Issues
                    LinkedTab.Gallery -> Place.Gallery
                },
            )
        }
    }
    val screenKeys = remember { ScreenKeys() }
    val opening = LocalOpening.current
    val waits = LocalWaits.current
    val asks = remember { incoming != null }
    val inSight = remember(workspace) { InSight(watch, workspace) }
    DisposableEffect(inSight) { onDispose(inSight::end) }
    LaunchedEffect(incoming) {
        val asked = incoming ?: return@LaunchedEffect
        inSight.passed = workspace.front
        onTaken()
        // Kept going when the next request arrives, since a link may wait for a computer to answer.
        graph.launch {
            try {
                if (asked is Incoming.Idea) {
                    workspace.fromOutside.open(Route.NewThread(draftId = "idea-" + java.util.UUID.randomUUID()))
                } else if (asked is Incoming.Preview) {
                    val page = graph.previewReturns.resolve(asked.token)
                    val host = page?.host?.get()
                    if (page != null && host != null && graph.environments.find(host.id) === host &&
                        asked.fallback.environmentId == host.id && asked.fallback.threadId == page.thread &&
                        host.shell.value.threads[page.thread]?.let { it.archivedAt == null && it.deletedAt == null } == true) {
                        workspace.fromOutside.open(Route.LocalPreview(host.id, page.url, page.thread))
                    } else opener.open(asked.fallback)
                } else if (asked is Incoming.Share) receive(graph, workspace, asked) else if (asked is Incoming.Follow) opener.open(asked.target)
            } finally {
                inSight.passed = null
                inSight.tell()
            }
        }
    }
    LaunchedEffect(workspace) {
        snapshotFlow { workspace.front as? Route.Thread }.collect { thread ->
            inSight.tell()
            if (thread != null) graph.prefs[RecentThreads] = remembered(graph.prefs[RecentThreads], RecentThread(thread.environmentId, thread.threadId, thread.title))
        }
    }
    DisposableEffect(workspace) {
        val page: () -> String? = { workspace.front?.javaClass?.name?.substringAfterLast('$') ?: workspace.place.name }
        CrashLog.page = page
        onDispose { if (CrashLog.page === page) CrashLog.page = null }
    }
    if (updates != null) DisposableEffect(workspace) {
        val current = {
            val chat = workspace.front as? Route.Thread
            val unfinished = chat != null && !graph.drafts.open(Drafts.thread(chat.environmentId, chat.threadId)).blank
            UpdatePlace.capture(workspace.place, pages.now(), unfinished)
        }
        updates.screen = current
        onDispose { if (updates.screen === current) updates.screen = null }
    }
    LaunchedEffect(workspace) { tellCrash(graph, workspace) }
    LaunchedEffect(workspace) { tellVault(graph, workspace) }
    LaunchedEffect(workspace) {
        var some = false
        graph.environments.connections.filterNotNull().collect { all ->
            if (all.isEmpty() && some) workspace.startOver()
            some = all.isNotEmpty()
        }
    }
    CompositionLocalProvider(LocalUpdates provides updates, LocalGraph provides graph, LocalNavigator provides workspace.fromOutside, LocalScreenKeys provides screenKeys, LocalTourStep provides touring, LocalPairShelf provides pairing, LocalForgeParts provides ReviewParts, LocalHomeSlots provides Slots) {
        val connections by graph.environments.connections.collectAsStateWithLifecycle()
        val saved = connections ?: return@CompositionLocalProvider
        // Android hands the mark over once the window has drawn, whatever that is. So the first picture is only the ground, and
        // the page is made behind the mark while that is on its way here.
        var drawn by remember { mutableStateOf(waits == null) }
        LaunchedEffect(Unit) { if (!drawn) withFrameNanos { drawn = true } }
        if (!drawn) return@CompositionLocalProvider
        // The frame after this one comes once the page has been drawn.
        LaunchedEffect(Unit) {
            repeat(2) { withFrameNanos { } }
            if (waits != null) {
                val had = waits.none
                opening?.stands = waits.over()
                if (!had) repeat(2) { withFrameNanos { } }
            }
            onPage()
        }
        // Whoever came for a page sees the mark until that has opened.
        val opens by remember { derivedStateOf { asks && !workspace.sheets.open && (workspace.front == null || workspace.main.layers.any { it.progress.value < 1f }) } }
        HoldsOpening(opens)
        KeyCommands(workspace)
        ForgetsTrouble(workspace)
        val first = remember { FirstStart(graph.prefs, saved.isNotEmpty()).also { restore(workspace, it, touring.value != null) } }
        LaunchedEffect(saved.isEmpty()) {
            val before = first.page
            first.computers(saved.isNotEmpty())
            // The page a computer was connected on does not stay over Home.
            if (before == FirstPage.Start && first.page == FirstPage.App) workspace.startOver()
        }
        SideEffect { workspace.single = first.page != FirstPage.App }
        Follows(workspace, first)
        // Android may have ended the app while somebody looked at the examples.
        LaunchedEffect(Unit) { if (!workspace.any { it is Route.Examples }) withContext(Dispatchers.IO) { ExampleWorld.clear(graph.context) } }
        MediaHost(Modifier.background(Vita.colors.ground)) {
            Beneath(opening) {
                Window(workspace) {
                    val leads = remember { arrayOf<WaveBody?>(null) }
                    // Home comes over the light of the first start, whose wave it takes over.
                    AnimatedContent(first.page == FirstPage.App, transitionSpec = { if (targetState) Pages.come.togetherWith(ExitTransition.KeepUntilTransitionsFinished) else Pages.come.togetherWith(Pages.leave) }, label = "root") { home ->
                        if (home) CompositionLocalProvider(LocalWaveBody provides leads[0]) { Solid({ transition.currentState == transition.targetState }) { Home(workspace, hinge) } }
                        else {
                            val light = rememberFirstLight(film = first.page == FirstPage.Start && first.fresh && remember { !graph.prefs[FilmPrefs.seen] })
                            SideEffect { leads[0] = light.body }
                            FirstScenes(workspace, first, light, saved.firstOrNull())
                        }
                    }
                }
                // Questions about computers wait until the first start has asked its own.
                if (first.page == FirstPage.App) {
                    ConnectPrompts()
                    LocalNetworkPrompt()
                    PermissionNotices()
                }
                Dictating(workspace, Modifier.align(Alignment.CenterEnd).safeDrawingPadding())
            }
            opening?.let { Opens(it, workspace) }
        }
    }
}

/** The mark on its way into the wave, over everything. Whoever goes on to something else by hand does not have to wait for it. */
@Composable
private fun Opens(opening: Opening, workspace: Workspace) {
    OpeningGround(opening)
    // Whoever goes back means the page, whose own ways back are held as well.
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    if (opening.runs && back != null) DisposableEffect(opening, back) {
        val first = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                isEnabled = false
                opening.end(now = true)
                back.onBackPressed()
            }
        }
        back.addCallback(first)
        onDispose { first.remove() }
    }
    if (opening.runs) LaunchedEffect(opening) {
        val began = Beat.of.touches
        snapshotFlow { listOf(workspace.front, workspace.place, workspace.sheets.open) }.drop(1).collect { if (Beat.of.touches != began) opening.hurries = true }
    }
}

/** Tells [watch] which thread is on screen, whose alert goes then. */
private class InSight(private val watch: Watch, private val workspace: Workspace) {
    /** What was in front as a link came. The link leads away from it, so nobody looks at that. */
    var passed: Route? = null
    private var ended = false

    fun tell() {
        val front = workspace.front
        if (ended || front != null && front === passed) return
        watch.openThread = (front as? Route.Thread)?.let { it.environmentId to it.threadId }
    }

    fun end() {
        ended = true
        watch.openThread = null
    }
}

/** What Home shows of other features. */
private val Slots = HomeSlots(
    requestAnswer = { environmentId, threadId, modifier, onOpen -> RequestAnswer(environmentId, threadId, modifier, onOpen) },
    note = { Note(it) },
    pictures = { environmentId, threadId, modifier -> CardPictures(environmentId, threadId, modifier) },
    issueDraft = { address, close -> IssueDraftSheet(address, close) },
    workflowDraft = { pairing, id, close -> WorkflowDraftSheet(pairing, id, close) },
)

private val Pages = Handover()

private val CrashTold = pref("crashTold", 0L)

/**
 * A screen that fails takes the app with it, since Compose can't contain it. The app then opens again and says so once, with
 * the way to the reason. What a page got over by itself is only kept there.
 */
private suspend fun tellCrash(graph: Graph, workspace: Workspace) {
    val last = withContext(Dispatchers.IO) { CrashLog.read(graph.context).firstOrNull { it.wentOn == null } } ?: return
    val told = graph.prefs[CrashTold]
    if (last.at <= told) return
    graph.prefs[CrashTold] = last.at
    // An old crash is not news to someone who has just updated the app.
    if (System.currentTimeMillis() - last.at > 60 * 60_000L) return
    val text = Language.resources
    workspace.toasts.show(text.getString(R.string.app_crashed), text.getString(R.string.app_crashed_why)) { workspace.fromOutside.open(Route.Settings("diagnostics")) }
}

/**
 * What the phone could not read or write of its saved sign-ins and drafts, each said once where the app says such
 * things. Nothing of it is lost by then: the vault keeps what it could not read and what it could not write.
 */
private suspend fun tellVault(graph: Graph, workspace: Workspace) {
    val vault = graph.vault
    var waiting: String? = null
    vault.trouble.collect { trouble ->
        val text = Language.resources
        if (trouble.waiting.isEmpty()) waiting?.let(workspace.toasts::withdraw)
        when {
            vault.tell(VaultNews.Lost) ->
                workspace.toasts.show(text.getString(if (trouble.signIns(trouble.lost)) R.string.app_vault_lost_signins else R.string.app_vault_lost), null) {}
            vault.tell(VaultNews.Unsaved) -> workspace.toasts.show(text.getString(R.string.app_vault_unsaved), text.getString(R.string.app_vault_try)) { graph.vault.retry() }
            vault.tell(VaultNews.Waiting) -> {
                val words = text.getString(if (trouble.signIns(trouble.waiting)) R.string.app_vault_waiting_signins else R.string.app_vault_waiting)
                waiting = words
                workspace.toasts.show(words, text.getString(R.string.app_vault_try)) { graph.environments.wakeAll() }
            }
        }
    }
}

/** Messages also stay above the bar for selected threads. */
@Composable
private fun selectionRoom(workspace: Workspace): Dp {
    val selecting = workspace.frame.busy && workspace.front == null
    val room by animateDpAsState(if (selecting) 138.dp else 14.dp, Springs.settle(), label = "toast room")
    return room.coerceAtLeast(0.dp)
}

/** A recording that goes on after its screen was left leads back to where its words will go. */
@Composable
private fun Dictating(workspace: Workspace, modifier: Modifier) {
    val shown = when (val front = workspace.front) {
        is Route.Thread -> Drafts.thread(front.environmentId, front.threadId)
        is Route.NewThread -> front.draftId?.let { if (':' in it) it else Drafts.task(it) } ?: Drafts.task()
        else -> null
    }
    DictationPill(shown, { key -> draftRoute(key)?.let(workspace.fromOutside::open) }, modifier)
}

/** The screen a draft is written on, read from the draft's key. */
internal fun draftRoute(key: String): Route? {
    // A comment on an issue is written in a sheet, which has no address of its own.
    if (key.startsWith("issue:")) return null
    val rest = key.substringAfter(':')
    if (key.startsWith("task:")) return if (key == Drafts.task()) Route.NewThread() else Route.NewThread(draftId = key)
    val parts = rest.split('/')
    return if (parts.size >= 2) Route.Thread(parts[0], parts[1]) else null
}

@Composable
private fun roomOf(): Room {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    return Room.of(size.width / density, size.height / density)
}

/** The stages of a window and what they share. [begin] sets it up before it is first shown. */
@Composable
internal fun rememberWorkspace(begin: (Workspace) -> Unit = {}): Workspace {
    val density = LocalDensity.current
    fun tall(route: Route): Int = with(density) { if (route.inBar) 252.dp.roundToPx() else if (route is Route.Thread) 110.dp.roundToPx() else 0 }
    val single = remember { mutableStateOf(false) }
    val main = rememberStage<Route>({ it.inBar }, { tall(it) }) { single.value && it is Route.Pair }
    val side = rememberStage<Route>()
    val over = rememberStage<Route>({ it.inBar }, { tall(it) })
    val workspace = remember { Workspace(main, side, over, SheetStack(), ToastState(), single).also(begin) }
    val room = roomOf()
    LaunchedEffect(room, workspace.single) { workspace.resize(if (workspace.single) Room.Phone else room) }
    return workspace
}

/** Everything [workspace] can show, with [content] as the lowest: pages over the whole window, sheets, menus and what is said for a moment. */
@Composable
internal fun Window(workspace: Workspace, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    val over = workspace.over
    WaitingChats(workspace.front, { workspace.returnTo(it) }) {
        SheetHost(workspace.sheets) {
            // What lies over the window is all there is for a screen reader, too.
            Box(if (over.top != null) Modifier.clearAndSetSemantics { } else Modifier) { content() }
            if (over.layers.isNotEmpty()) {
                CompositionLocalProvider(LocalNavigator provides workspace.fromOver) {
                    DockHost(over, returns = LocalWaitingChats.current) { StageHost(over, root = {}, overlay = true) { Destination(workspace, over, it) } }
                }
            }
        }
    }
    val edge = WindowInsets.navigationBars.union(WindowInsets.ime)
    val aside = selectionRoom(workspace)
    // Over whatever the bar has become, which already stands on the keyboard.
    ToastHost(workspace.toasts, Modifier.align(Alignment.BottomCenter).offset { IntOffset(0, -maxOf(workspace.dockTaken, edge.getBottom(this) + aside.roundToPx())) }.padding(bottom = 10.dp))
}

private fun Workspace.any(which: (Route) -> Boolean) = (main.layers + over.layers).any { !it.leaving && which(it.screen) }

/** An app that Android ended comes back to the step it was at. */
private fun restore(workspace: Workspace, first: FirstStart, tours: Boolean) {
    workspace.single = first.page != FirstPage.App
    if (first.page == FirstPage.App && tours) return workspace.main.put(Route.Examples(tour = true))
    if (first.page != FirstPage.Start || workspace.front != null) return
    when (first.step) {
        Step.Connect, Step.Setup -> workspace.main.put(Route.Pair())
        Step.Look -> workspace.main.put(Route.Examples())
        else -> Unit
    }
}

/** Keeps which step is in front, for the next time. */
@Composable
private fun Follows(workspace: Workspace, first: FirstStart) = LaunchedEffect(workspace, first) {
    snapshotFlow {
        when {
            workspace.any { it is Route.Pair } -> Step.Connect
            workspace.any { it is Route.Examples } -> Step.Look
            workspace.any { it is Route.Settings } -> Step.Connect
            else -> Step.Welcome
        }
    }.collect(first::at)
}

/** The page [route] on [stage]. */
@Composable
internal fun Destination(workspace: Workspace, stage: Stage<Route>, route: Route) {
    val around = LocalNavigator.current
    CompositionLocalProvider(LocalNavigator provides remember(stage, route, around) { workspace.ofPage(stage, route, around) }) { Destination(route) }
}

@Composable
private fun Destination(route: Route) {
    if (LocalExamples.current != null && route !is Route.Thread && route !is Route.NewThread) return NeedsComputer()
    when (route) {
        is Route.Examples -> ExampleApp(route)
        is Route.Film -> FilmAgain()
        is Route.Onboarding -> OnboardingAgain()
        is Route.Thread -> ThreadScreen(route)
        is Route.NewThread -> NewThreadScreen(route)
        is Route.AddProject -> AddProjectScreen(route)
        is Route.Workflows -> WorkflowsScreen(route.environmentId)
        is Route.Pictures -> PicturesScreen(route)
        is Route.WorkflowRun -> WorkflowRunScreen(route)
        is Route.Pair -> PairScreen(route, LocalNavigator.current::back)
        is Route.Environment -> EnvironmentScreen(route)
        is Route.Settings -> SettingsScreen(route)
        is Route.Archive -> ArchiveScreen(route)
        Route.Bookmarks -> BookmarksScreen()
        is Route.PullRequest -> PullRequestScreen(route)
        is Route.PullRequestDiff -> PullRequestDiffScreen(route)
        is Route.Issue -> IssueScreen(route)
        is Route.Review -> ReviewScreen(route)
        is Route.Files -> FilesScreen(route)
        is Route.File -> FileScreen(route)
        is Route.Attachment -> AttachmentScreen(route)
        is Route.WebPdf -> WebPdfScreen(route)
        is Route.Terminal -> TerminalScreen(route)
        is Route.Browser -> BrowserScreen(route)
        is Route.LocalPreview -> LocalPreviewScreen(route) { thread -> ThreadScreen(thread) }
        is Route.Device -> DeviceScreen(route)
    }
}

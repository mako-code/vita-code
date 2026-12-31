package dev.mako.vita.code.home

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.HomeSlots
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalHomeSlots
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.protocol.BoardEntry
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.PullRequestSnapshot
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.homeBoard
import dev.mako.vita.protocol.status
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home drawn, and the moment when a thread goes from Working to Finished followed frame by frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeBoardScreenTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private val clock = BroadcastFrameClock()
    private var time = 0L
    private val now = System.currentTimeMillis()
    private lateinit var root: View
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    private fun frame() {
        val looper = shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        looper.idle()
        (owner(root) as? RootForTest)?.measureAndLayoutForTest()
        // Only screenshots need to wait for tiles drawn on a worker. The looper drives the pacer.
        if (folder != null) Thread.sleep(16)
    }

    private fun owner(view: View): View? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    private fun lines(): Map<String, Float> = buildMap {
        fun visit(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }?.let { putIfAbsent(it, node.positionInRoot.y) }
            node.children.forEach(::visit)
        }
        visit((owner(root) as RootForTest).semanticsOwner.unmergedRootSemanticsNode)
    }

    private fun draw() = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }

    private fun save(name: String, picture: Bitmap) {
        folder?.mkdirs()
        folder?.let { File(it, "$name.png").outputStream().use { out -> picture.compress(Bitmap.CompressFormat.PNG, 90, out) } }
    }

    private fun card(
        id: String, title: String, section: BoardSection, status: ThreadStatus, reply: String = "", unread: Boolean = false, note: String? = null, started: Long = now - 5 * 60_000, ended: Long = now - 12 * 60_000, agents: Int = 0, machine: String? = null, silent: Long? = null, letter: String = "S", pull: PullBadge? = null,
    ): HomeCard {
        val shell = ThreadShell(
            id = id, projectId = "p", title = title, modelSelection = ModelSelection("claudeAgent", "m"), latestRunId = "r$id", activeRunId = "r$id".takeIf { section == BoardSection.Now },
            pendingRuntimeRequest = PendingRequest("q", "command", started).takeIf { status == ThreadStatus.Approval || status == ThreadStatus.Input }, activityRunStartedAt = started, latestRunStartedAt = started, latestRunCompletedAt = ended.takeIf { section != BoardSection.Now }, createdAt = started,
        )
        val row = ThreadRow(
            key = "a:$id", environmentId = "a", threadId = id, section = ThreadSection.Active, title = title,
            status = when (status) {
                ThreadStatus.Working -> RowStatus("Working", status, started)
                ThreadStatus.Failed -> RowStatus("Failed", status)
                ThreadStatus.Approval -> RowStatus("Asks to run a command", status)
                ThreadStatus.Input -> RowStatus("Has a question", status)
                ThreadStatus.Offline -> RowStatus("Offline", status)
                else -> null
            },
            time = if (section == BoardSection.Now) ago(started, now) else ago(ended, now), note = note, messageId = null, mark = ProjectMark(letter), project = "demo-shop", machine = machine, branch = null, worktree = false, pull = pull, issues = emptyList(), providers = emptyList(), subagents = agents,
            pinned = false, queued = false, pending = false, pressure = null, unread = unread, stale = false, retitling = false, group = null, lastOfGroup = false,
            swipe = RowSwipe(RowAction.Settle, RowAction.Snooze), launching = false, said = reply.ifEmpty { null },
        )
        return HomeCard(BoardEntry(HomeThread("a", shell), section, status), row, "r$id", silentSince = silent)
    }

    private fun state(vararg cards: HomeCard, settled: Int = 0, next: HomeCard? = null, places: List<StartPlace> = emptyList()) = HomeState(
        loaded = true, needsYou = cards.count { it.entry.asks }, working = cards.count { it.entry.works },
        cards = cards.associateBy { it.key }, live = cards.map { it.entry }, items = if (settled == 0) emptyList() else listOf(HomeItem.Shelf(ThreadSection.Settled, settled, open = false)), next = next, places = places,
    )

    private val waiting = card("w", "Fix the race between saving a draft and sending it", BoardSection.Now, ThreadStatus.Approval, started = now - 4 * 60_000)
    private val one = card("1", "Move the payment form to the new API", BoardSection.Now, ThreadStatus.Working, agents = 2)
    private val two = card("2", "Plan the search rewrite", BoardSection.Now, ThreadStatus.Working, started = now - 42_000)
    private fun pull(number: Int, state: String, added: Int, removed: Int, checks: String? = null, count: Int = 1) =
        PullBadge(PullRequestLink(repository = "acme/shop", number = number, url = "u", snapshot = PullRequestSnapshot(if (state == "draft") "open" else state, "Title", additions = added, deletions = removed, checksState = checks)), count, false, state)
    private val done = card("3", "Upgrade the image pipeline", BoardSection.Finished, ThreadStatus.Done, unread = true, reply = "All 214 images now go through the new pipeline. The old one is still there behind a flag, so you can switch back. I left the thumbnails for a second step.", letter = "V", pull = pull(9, "merged", 53, 45))
    private val failed = card("4", "Trace the memory leak in the worker", BoardSection.Finished, ThreadStatus.Failed, note = "The build ran out of memory while linking the release binary", ended = now - 50 * 60_000)
    private val old = card("5", "Rename Basket to Cart everywhere", BoardSection.Finished, ThreadStatus.Ready, reply = "Renamed in 38 files, and the tests pass.", ended = now - 3 * 3_600_000, pull = pull(12, "open", 380, 380, "failing"))

    private var answers = 0
    private var shown by mutableStateOf(state())
    private var dark by mutableStateOf(true)
    private var font by mutableStateOf(1f)
    private var scene by mutableStateOf(0)
    private var work by mutableStateOf(false)

    private val slots = HomeSlots(
        requestAnswer = { _, _, modifier, _ ->
            Column(modifier.padding(horizontal = 12.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                answers++
                Text("npm run migrate -- --env staging", Vita.type.code, Modifier.fillMaxWidth().background(Vita.colors.lifted, Shapes.tile).padding(12.dp))
                ButtonPair(back = { Button("Decline", it, Tone.Quiet) { } }, ahead = { Button("Allow once", it) { } })
            }
        },
    )

    private fun fresh(next: HomeState, frames: Int = 40) {
        shown = next
        // A new page shows at once what it is given, so nothing waits for the pacer here.
        scene++
        repeat(frames) { frame() }
    }

    @Test fun `large previews and a late plan keep the next card in place`() {
        var preview by mutableStateOf("Checking")
        var plan by mutableStateOf<PlanProgress?>(null)
        HomeStage {
            Column {
                ThreadBeat(one.row, Word(preview), changes = true, fine = true, steps = plan)
                ThreadBeat(two.row, Word("Shop"), fine = true)
            }
        }.use { stage ->
            stage.speed = 0f
            val title = Regex.fromLiteral(two.row.title)
            fun next(): Float {
                stage.rest(64)
                return stage.places(title).getValue(two.row.title)
            }
            val spoken = say(R.string.home_spoken_steps, 1, 4)
            for (scale in listOf(1f, LargeText, 2f)) {
                stage.font = scale
                preview = "Checking"
                val before = next()
                // Force the break independently of the phone's fonts.
                preview = "Checking\nresults"
                assertEquals("preview at $scale", before, next(), 0f)
                assertTrue(stage.sees(preview))
                assertEquals("both lines at large type", scale >= LargeText, stage.whole(preview))
                plan = PlanProgress(1, 4, null)
                assertEquals("plan at $scale", before, next(), 0f)
                assertEquals(1, stage.words().count { it == spoken })
                plan = null
                assertEquals("plan cleared at $scale", before, next(), 0f)
                assertTrue(!stage.sees(spoken))
            }
        }
    }

    @Test fun `Home explains what to do once it has read an empty list of computers`() {
        HomeStage { HomePane(it) }.use { stage ->
            stage.until("the empty Home page") { stage.sees("No computer yet") }
            stage.rest(400)
            stage.shot("home-new")
        }
    }

    @Test fun `a finished thread says so, then goes to its new place as one card`() {
        // Such as "+de-w320dp-h640dp", to look at another language on a smaller phone.
        val other = System.getenv("VITA_LOCALE")?.also { RuntimeEnvironment.setQualifiers(it) }
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().actionBar?.hide()
        root = controller.get().window.decorView
        val graph = Graph(controller.get(), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        fun finish() {
            recomposer.cancel()
            frames.cancel()
            graph.scope.cancel()
            controller.pause().stop().destroy()
        }
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(controller.get())
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent {
            val density = LocalDensity.current
            VitaTheme(dark) {
                CompositionLocalProvider(LocalGraph provides graph, LocalMenus provides remember { Menus() }, LocalNavigator provides Nowhere, LocalHomeSlots provides slots, LocalHomeFrame provides remember { HomeFrame() }, LocalDensity provides Density(density.density, font)) {
                    val view = LocalView.current
                    val context = LocalContext.current
                    val scope = rememberCoroutineScope()
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        if (work) Column(Modifier.padding(top = 60.dp)) {
                            // With progress and a plan, as the engine will tell them.
                            listOf(
                                Triple(one, "Rewriting the validation of the address form so that it runs on the server too", PlanProgress(3, 7, null)),
                                Triple(two, "Editing ThreadList.kt", null), Triple(two, "Comparing both themes", PlanProgress(18, 31, null)),
                            ).forEachIndexed { index, (card, words, plan) ->
                                val at = place(index, 3)
                                Box(Modifier.onCard(at)) { ThreadBeat(card.row, Word(words), Modifier.cardEnds(at), fine = true, steps = plan) { Helpers(card.row) } }
                            }
                        } else key(scene) {
                            val parts = remember {
                                val store = HomeStore.of(graph)
                                val ui = HomeUi()
                                val actions = HomeActions(store, ui, Nowhere, HomeFrame(), view, scope)
                                HomeParts(store, ui, actions, MenuMaker(actions, Nowhere, Menus(), { vitaColors(context, Tint.Anthracite, true) }), Nowhere, ThreadRowLayout.Default)
                            }
                            val list = rememberLazyListState()
                            val flights = remember { Flights() }
                            HomeList(parts, pacedPage(rememberUpdatedState(shown), list, flights, awake = true) { false }, flights, list, PaddingValues(bottom = 96.dp))
                        }
                    }
                }
            }
        }
        // With progress and a plan, as the engine will tell them.
        val all = state(waiting, one, two, done, failed, old, settled = 48)
        fresh(all)
        save("home-dark", draw())
        fresh(state(done, old, failed, settled = 48))
        save("home-results", draw())
        fresh(state(two, settled = 48))
        save("home-one", draw())
        dark = false
        fresh(all)
        save("home-light", draw())
        font = 2f
        fresh(all)
        save("home-large", draw())
        font = 1f
        val more = listOf("Pick a payment provider", "Prepare the holiday banner", "Split the order service into modules").mapIndexed { index, title -> card("w$index", title, BoardSection.Now, if (index == 0) ThreadStatus.Input else ThreadStatus.Approval, started = now - (3 - index) * 60_000L) }
        fresh(state(waiting, *more.toTypedArray(), two, card("away", "Trace the slow query", BoardSection.Now, ThreadStatus.Offline, machine = "Laptop", silent = now - 47 * 60_000), settled = 48))
        save("home-many", draw())
        fresh(state(settled = 48, next = card("6", "Write the migration guide", BoardSection.Finished, ThreadStatus.Ready), places = listOf(StartPlace("a", "p", "demo-shop", ProjectMark("D")), StartPlace("a", "q", "review-lab", ProjectMark("R")))))
        save("home-calm", draw())
        dark = true
        work = true
        repeat(40) { frame() }
        save("home-progress", draw())
        work = false
        if (other != null) return finish()

        // A preview may be much longer when Home resumes. Its neighbours must stay put.
        val preview = "Checking a very long list of checkout screens and comparing the results on two phones"
        val updated = one.copy(row = one.row.copy(messageId = "progress", note = preview))
        fresh(state(one, two))
        val belowPreview = lines().getValue(two.row.title)
        fresh(state(updated, two))
        val afterPreview = lines()
        assertTrue("the updated preview is on the card", preview in afterPreview)
        assertEquals("a longer preview must not shift the next card", belowPreview, afterPreview.getValue(two.row.title), 0.5f)

        // The moment: the first of two agents ends.
        fresh(state(one, two, done, old, settled = 48))
        val before = lines()
        val ended = card("1", one.row.title, BoardSection.Finished, ThreadStatus.Done, unread = true, reply = "The form talks to the new API. Two old calls are gone.", ended = now)
        shown = state(two, ended, done, old, settled = 48)
        val names = listOf(one.row.title, two.row.title, done.row.title, old.row.title)
        val path = mutableListOf<Map<String, Float>>()
        val times = mutableListOf<Long>()
        val strip = mutableListOf<Bitmap>()
        var said = -1
        repeat(130) {
            frame()
            val here = lines()
            times += SystemClock.uptimeMillis()
            path += here
            if (said < 0 && "Done" in here) said = it
            val moved = abs(here.getValue(names[0]) - before.getValue(names[0]))
            if (folder != null && strip.size < 18 && (it == said || (moved > 1f && it % 2 == 0))) strip += draw()
        }
        save("home-moment-end", draw())
        if (strip.isNotEmpty()) sheet("home-moment", strip)
        // And back: somebody writes to it, and it works again.
        val start = lines().getValue(names[0])
        shown = state(card("1", one.row.title, BoardSection.Now, ThreadStatus.Working, started = now), two, done, old, settled = 48)
        val again = mutableListOf<Bitmap>()
        repeat(110) {
            frame()
            if (folder != null && again.size < 18 && it % 3 == 0) again += draw()
        }
        if (again.isNotEmpty()) sheet("home-again", again)
        assertTrue("it is back at the top", lines().getValue(names[0]) < start - 100f)
        shown = state(two, ended, done, old, settled = 48)
        // Until it has gone down once more, below the other agent.
        for (at in 0 until 130) {
            frame()
            if (lines().let { it.getValue(names[0]) > it.getValue(names[1]) }) break
        }
        val travel = path.map { it.getValue(names[0]) - before.getValue(names[0]) }
        val left = travel.indexOfFirst { abs(it) > 1f }
        println("said Done at frame $said, left at $left, arrived at ${travel.indexOfFirst { abs(it - travel.last()) < 1f && abs(it) > 1f }}, way ${travel.last()} px")
        assertTrue("it says Done first", said in 0..12)
        assertTrue("the card leaves after saying Done", left > said)
        val held = times[left] - times[said]
        assertTrue("expected a 950 ms hold, got $held ms from frame $said to $left", held in 900L..1_100L)
        val steps = travel.drop(left).zipWithNext { a, b -> b - a }
        assertTrue("it goes down past the other agent", travel.last() > 100f && path.last().getValue(names[0]) > path.last().getValue(names[1]))
        assertTrue("never back by more than the spring gives: ${steps.min()}", steps.min() > -4f)
        assertTrue("never in a leap: ${steps.max()}", steps.max() < travel.last() * 0.3f)
        // What it leaves behind closes up as one.
        val stayed = path.drop(left).map { it.getValue(names[1]) }
        assertEquals("the other agent takes its place and stays there", before.getValue(names[0]), stayed.last(), 1.5f)
        assertTrue("and only goes up: $stayed", stayed.zipWithNext().all { (a, b) -> b - a < 4f })
        // 300 threads, one of which has news in every frame.
        val asks = List(4) { card("w$it", "Question $it", BoardSection.Now, ThreadStatus.Approval, started = now - 9_000L + it) }
        val busy = List(40) { card("b$it", "Agent $it", BoardSection.Now, ThreadStatus.Working, started = now - 8_000L + it) }
        val ends = List(8) { card("e$it", "Result $it", BoardSection.Finished, ThreadStatus.Done, reply = "It is done.", ended = now - it * 60_000L) }
        val rest = List(248) { card("s$it", "Old $it", BoardSection.Finished, ThreadStatus.Ready, ended = now - (30 + it) * 3_600_000L) }
        val threads = (asks + busy + ends + rest).map { it.entry }
        val below = rest.map { HomeItem.Row(it.row) }
        val sorting = List(200) { val from = System.nanoTime(); homeBoard(threads.map { it.thread }, now, emptySet()) { thread -> thread.shell.status(connected = true, connecting = false, thread.child) }; (System.nanoTime() - from) / 1e6 }.drop(100).sorted()
        fresh(state(*(asks + busy + ends).toTypedArray()).copy(items = below))
        fun turn(news: Int): Double {
            val changed = busy.toMutableList().also { it[0] = it[0].copy(row = it[0].row.copy(subagents = news)) }
            shown = state(*(asks + changed + ends).toTypedArray()).copy(items = below)
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idle()
            val from = System.nanoTime()
            time += 8_000_000
            clock.sendFrame(time)
            shadowOf(Looper.getMainLooper()).idle()
            (owner(root) as RootForTest).measureAndLayoutForTest()
            return (System.nanoTime() - from) / 1e6
        }
        repeat(150) { turn(it) }
        answers = 0
        val turns = List(150) { turn(1_000 + it) }.sorted()
        println("300 threads: sorted in ${"%.2f".format(sorting[50])} ms, a frame with news ${"%.2f".format(turns[75])} ms, slowest of 20 ${"%.2f".format(turns[142])} ms, cards of others composed again $answers")
        assertEquals("news of one agent leaves the questions alone", 0, answers)

        finish()
    }

    private fun sheet(name: String, strip: List<Bitmap>) {
        val scale = 0.36f
        val width = (root.width * scale).toInt()
        val height = (root.height * 0.72f * scale).toInt()
        val sheet = Bitmap.createBitmap(width * 6, height * ((strip.size + 5) / 6), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        strip.forEachIndexed { index, one ->
            canvas.save()
            canvas.translate((index % 6 * width).toFloat(), (index / 6 * height).toFloat())
            canvas.clipRect(0, 0, width - 6, height - 6)
            canvas.scale(scale, scale)
            canvas.drawBitmap(one, 0f, 0f, null)
            canvas.restore()
        }
        save(name, sheet)
    }
}

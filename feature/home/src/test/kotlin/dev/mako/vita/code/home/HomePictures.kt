package dev.mako.vita.code.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.kit.SearchFrame
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.sign.SignChoice
import dev.mako.vita.code.ui.sign.SignKind
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.protocol.HomePart
import dev.mako.vita.protocol.GroupDifferences
import dev.mako.vita.protocol.HiddenSignal
import dev.mako.vita.protocol.HostPressure
import dev.mako.vita.protocol.PressureKind
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadStatus
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val Projects = listOf("S" to "Shop", "V" to "violet", "B" to "Billing", "L" to "lantern", "P" to "Pocket", "E" to "Ember", "A" to "Arbor").associate { (letter, name) -> letter to TileProject("a/$name", name, null, null) }

/**
 * Draws the list's screens into VITA_PICTURES, to look at them without a phone. Four classes run beside each
 * other, with one test each: Compose keeps one dispatcher for the process, which does not survive the reset
 * between two tests.
 */
abstract class HomePictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    @Before fun wanted() {
        assumeTrue(folder != null)
        // "+en-rXA" shows every translatable word accented and about 40% longer.
        System.getenv("VITA_LOCALE")?.let { org.robolectric.RuntimeEnvironment.setQualifiers(it) }
    }

    private class Stub(val sheets: SheetStack) : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private val now = System.currentTimeMillis()

    private fun row(
        id: String, title: String, status: RowStatus? = null, time: String = "12m", section: ThreadSection = ThreadSection.Active, machine: String? = "Studio Mac",
        note: String? = null, pull: PullBadge? = null, unread: Boolean = false, provider: List<String> = listOf("Claude"), letter: String = "S",
        group: GroupDifferences? = null, last: Boolean = false, queued: Boolean = false, sought: String? = null, pressure: String? = null, said: String? = null,
    ) = ThreadRow(
        key = "a:$id", runId = "run-$id", environmentId = "a", threadId = id, section = section, title = title, status = status, time = time, note = note, messageId = "m".takeIf { sought != null && note != null },
        mark = ProjectMark("", project = Projects.getValue(letter), thread = TileThread(status?.kind, if (provider.lastOrNull() == "Claude") "claudeAgent" else "codex", "a:$id")), project = "Shop", machine = machine, branch = "main", worktree = false, pull = pull, issues = emptyList(), providers = provider, subagents = 0,
        pinned = false, queued = queued, pending = false, pressure = pressure, unread = unread, stale = false, retitling = false, group = group, lastOfGroup = last,
        swipe = RowSwipe(if (section == ThreadSection.Settled) RowAction.Unsettle else RowAction.Settle, RowAction.Snooze), launching = false, sought = sought, said = said,
    )

    /** The six rows of design/tiles.png. */
    private val drawn = listOf(
        row("1", "Smooth chats list", RowStatus("Working", ThreadStatus.Working, now - 134_000), letter = "P").copy(project = "Pocket"),
        row("2", "Terminal colors", RowStatus("Working", ThreadStatus.Working, now - 41_000), letter = "L", provider = listOf("Codex")).copy(project = "lantern"),
        row("3", "Release build", RowStatus("Wants to run a command", ThreadStatus.Approval), "1m", letter = "E").copy(project = "Ember"),
        row("4", "Panel redesign", time = "5h", letter = "A", provider = listOf("Codex")).copy(project = "Arbor"),
        row("5", "Release readiness", RowStatus("Working", ThreadStatus.Working, now - 7_000), letter = "V").copy(project = "violet"),
        row("6", "Icon cleanup", RowStatus("Failed", ThreadStatus.Failed), "9h", letter = "P").copy(project = "No project").let { it.copy(mark = ProjectMark("·", thread = it.mark.thread, none = true)) },
    ).map { HomeItem.Row(it.copy(machine = null, branch = null)) }

    private fun Scene.set(show: TileShow) {
        val graph = parts.store.graph
        graph.prefs[TilePrefs.show] = show
        parts.store.facts.progress.show("a:1", KeptDoing("run-1", null, PlanProgress(5, 8, "Editing ThreadList.kt")))
        parts.store.facts.progress.show("a:2", KeptDoing("run-2", null, PlanProgress(2, 8, "Comparing both themes")))
        listOf("P" to WaveSet.Aurora, "L" to WaveSet.Dusk, "E" to WaveSet.Lagoon, "A" to WaveSet.Coral, "V" to WaveSet.Lavender).forEach { (letter, set) -> graph.tiles.choose(listOf(Projects.getValue(letter)), if (show == TileShow.Emoji || show == TileShow.Letter) null else SignChoice(SignKind.Wave, set)) }
    }

    protected fun tiles() {
        fun one(name: String, show: TileShow, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false) = shoot("tile-$name", dark, font) { scene ->
            remember { scene.set(show) }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) { List(scene, HomeState(loaded = true, needsYou = 1, working = 3, items = drawn)) }
        }
        TileShow.entries.forEach { one(it.name.lowercase(), it) }
        one("light", TileShow.SignProgress, dark = false)
        one("light-state", TileShow.State, dark = false)
        one("large", TileShow.SignProgress, font = 2f)
        one("rtl", TileShow.SignProgress, rtl = true)
    }

    private fun pull(number: Int, state: String) = PullBadge(PullRequestLink(repository = "acme/shop", number = number, url = "u"), 1, false, state)

    private val rows = listOf(
        HomeItem.Label("l0", "Not sent"),
        HomeItem.Unsent(UnsentRow("task:1", true, "Try the new checkout flow on a slow connection", "Shop", "Studio Mac", "Draft")),
        HomeItem.Label("l1", "Pinned"),
        HomeItem.Row(row("1", "Release notes for 2.4", section = ThreadSection.Pinned, pull = pull(218, "open"))),
        HomeItem.Label("l2", "Recent"),
        HomeItem.Heading(HeadingRow("g", ThreadGroup("g", "Checkout"), ThreadSection.Active, listOf("a:2", "a:3"), "2", true, null, 2, null, true, true, true, true)),
        HomeItem.Row(row("2", "Move payment form to the new API", RowStatus("Working", ThreadStatus.Working, now - 42_000), group = GroupDifferences(false, true, false, false))),
        HomeItem.Row(row("3", "Write tests for refunds", time = "1h", group = GroupDifferences(false, true, false, false), provider = listOf("Codex"), last = true)),
        HomeItem.Row(row("4", "Fix the race between saving a draft and sending it when the phone comes back online", RowStatus("Asks to run a command", ThreadStatus.Approval), pull = pull(221, "draft"), provider = listOf("Codex", "Claude"))),
        HomeItem.Row(row("5", "Upgrade to the new image pipeline", RowStatus("Failed", ThreadStatus.Failed), note = "The build ran out of memory while linking the release binary", letter = "V", machine = "Laptop")),
        HomeItem.Row(row("6", "Why is search slow on large projects?", RowStatus("Done", ThreadStatus.Done), unread = true, letter = "V", pressure = "x", said = "Every keystroke reads the whole index. It now reads one page, which takes 4 ms.")),
        HomeItem.Row(row("7", "Tidy up settings", time = "3h", queued = true, pull = pull(190, "merged"))),
        HomeItem.Shelf(ThreadSection.Snoozed, 3, false),
        HomeItem.Shelf(ThreadSection.Settled, 48, true),
        HomeItem.Row(row("8", "Dark mode for the admin pages", time = "1d", section = ThreadSection.Settled)),
        HomeItem.Row(row("9", "Rename the billing module and update every import in the monorepo", time = "2d", section = ThreadSection.Settled, letter = "B")),
        HomeItem.MoreSettled(38, HomeItem.MoreSettled.State.Ready),
    )
    private val state = HomeState(loaded = true, needsYou = 1, working = 1, items = rows, notice = LinkNotice("Laptop isn't answering", LinkNotice.Kind.Trying, "b"))

    private class Scene(val parts: HomeParts, val sheets: SheetStack, val menus: Menus)

    private fun shoot(name: String, dark: Boolean = true, font: Float = 1f, steps: List<(View, Scene) -> Unit> = emptyList(), content: @Composable (Scene) -> Unit) {
        // A line that wanders would compute frames without an end.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        shadowOf(org.robolectric.RuntimeEnvironment.getApplication().packageManager).addActivityIfNotPresent(android.content.ComponentName(org.robolectric.RuntimeEnvironment.getApplication(), ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val lifetime = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val graph = Graph(activity, lifetime)
            val sheets = SheetStack()
            val navigator = Stub(sheets)
            var scene: Scene? = null
            val menus = Menus()
            activity.setTestContent {
                val density = LocalDensity.current
                activity.actionBar?.hide()
                VitaTheme(dark) {
                    CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides navigator, LocalHomeFrame provides remember { HomeFrame() }, LocalDensity provides Density(density.density, font)) {
                        val view = LocalView.current
                        val context = LocalContext.current
                        val scope = rememberCoroutineScope()
                        val made = remember {
                            val store = HomeStore.of(graph)
                            val ui = HomeUi()
                            val actions = HomeActions(store, ui, navigator, HomeFrame(), view, scope)
                            Scene(HomeParts(store, ui, actions, MenuMaker(actions, navigator, menus, { vitaColors(context, Tint.Anthracite, dark) }), navigator, ThreadRowLayout.Default), sheets, menus).also { scene = it }
                        }
                        MenuHost(menus) {
                            Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                                content(made)
                                SheetHost(sheets)
                            }
                        }
                    }
                }
            }
            val root = activity.window.decorView
            settle()
            steps.forEach { it(root, scene!!); settle() }
            val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(picture)
                // Popups are windows of their own, so every window is drawn in order.
                windows().forEach { view -> view.draw(canvas) }
                folder!!.mkdirs()
                File(folder, "$name.png").outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 90, it)) }
            } finally {
                picture.recycle()
            }
        } finally {
            lifetime.cancel()
            controller.pause().stop().destroy()
        }
    }

    private fun settle() {
        // A lazy item's placement animation can start on the first draw. Give it frames
        // before capturing the screen, including after the connection warning appears.
        val sample = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sample)
            val looper = shadowOf(Looper.getMainLooper())
            val interval = Duration.ofMillis(16)
            // 96 frames include the 800 ms grace period for a lost connection and its transition.
            repeat(12) {
                repeat(8) {
                    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    looper.idleFor(interval)
                }
                windows().forEach { it.draw(canvas) }
                // Tile previews are supplied by background workers.
                Thread.sleep(2)
            }
        } finally {
            sample.recycle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun windows(): List<View> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val global = type.getMethod("getInstance").invoke(null)
        return (type.getDeclaredField("mViews").apply { isAccessible = true }.get(global) as List<View>).toList()
    }

    private fun drag(view: View, y: Float, by: Float, release: Boolean = false) {
        val down = SystemClock.uptimeMillis()
        val from = view.width * 0.9f
        fun send(action: Int, x: Float, at: Long) = MotionEvent.obtain(down, at, action, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, from, down)
        repeat(20) { step -> send(MotionEvent.ACTION_MOVE, from - by * (step + 1) / 20f, down + 16L * (step + 1)); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        if (release) send(MotionEvent.ACTION_UP, from - by, down + 700)
    }

    @Composable private fun List(scene: Scene, shown: HomeState = state) = HomeList(scene.parts, shown, rememberLazyListState(), PaddingValues(bottom = 96.dp))

    @Composable private fun Found(scene: Scene) = androidx.compose.foundation.layout.Column(Modifier.background(Vita.colors.ground)) {
        SearchFrame(Modifier.padding(horizontal = 12.dp)) { dev.mako.vita.code.ui.Text("refund", Vita.type.body) }
        SectionLabel("Threads")
        listOf(row("n", "Refund mails", time = "2h", sought = "refund"), row("o", "Old refund flow", time = "3d", section = ThreadSection.Settled, sought = "refund")).forEachIndexed { index, hit -> place(index, 2).let { at -> ThreadItem(hit, scene.parts, Modifier.onCard(at), at) } }
        SectionLabel("Messages")
        listOf(row("m", "Split the ledger test", note = "Partial refunds need their own ledger entry, so I split the test", sought = "refund"), row("p", "Answer the bank", time = "4d", note = "The bank asks for a refund id with every call", sought = "refund")).forEachIndexed { index, hit -> place(index, 2).let { at -> ThreadItem(hit, scene.parts, Modifier.onCard(at), at) } }
    }

    /** One project on one computer with one agent, where most facts say nothing. */
    private val plain = listOf(
        row("1", "Outbox check", RowStatus("Asks to run a command", ThreadStatus.Approval), "2m"), row("2", "Write the migration guide", time = "36m"),
        row("3", "Refactor cart totals", RowStatus("Done", ThreadStatus.Done), unread = true), row("4", "Plan the search rewrite", RowStatus("Working", ThreadStatus.Working, now - 42_000)),
        row("5", "Pick a payment provider", RowStatus("Has a question", ThreadStatus.Input), "8m", pull = pull(12, "open")), row("6", "Add a clamp helper and ask me before writing", time = "1h"),
        row("7", "Run the test suite", RowStatus("Failed", ThreadStatus.Failed), note = "The runner could not find a config file"),
    ).map { HomeItem.Row(it.copy(project = "demo-shop", machine = null, branch = "fix-totals".takeIf { _ -> it.threadId == "3" }, providers = emptyList())) }

    protected fun list() {
        val settled = listOf(HomeItem.Shelf(ThreadSection.Settled, 12, true), HomeItem.Row(plain[1].row.copy(key = "s1", section = ThreadSection.Settled, title = "Dark mode for the admin pages", time = "1d")), HomeItem.MoreSettled(2, HomeItem.MoreSettled.State.Ready))
        shoot("plain-dark") { List(it, HomeState(loaded = true, needsYou = 2, items = plain + settled)) }
        shoot("plain-light", dark = false) { List(it, HomeState(loaded = true, needsYou = 2, items = plain + settled)) }
        shoot("plain-large", font = 2f) { List(it, HomeState(loaded = true, needsYou = 2, items = plain + settled)) }
        shoot("list-dark") { List(it) }
        shoot("list-light", dark = false) { List(it) }
        shoot("list-large", font = 2f) { List(it) }
        shoot("list-rtl") { scene -> CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) { List(scene) } }
        val two = listOf(MachineChoice("a", "Studio Mac"), MachineChoice("b", "Laptop"))
        shoot("list-computers") { List(it, state.copy(notice = null, machines = two, machine = "a", projects = listOf(ProjectChoice("s", "Shop")), project = "s")) }
        for (count in listOf(1, 3, 300)) shoot("list-$count") { scene -> List(scene, HomeState(loaded = true, items = List(count) { at -> HomeItem.Row(row("n$at", plain[at % plain.size].row.title, time = "${at + 1}m", letter = "SVLP"[at % 4].toString(), provider = emptyList(), machine = null)) })) }
    }

    protected fun tint() {
        val colored = state.copy(items = rows.map { if (it is HomeItem.Heading) HomeItem.Heading(it.row.copy(group = it.row.group.copy(icon = dev.mako.vita.protocol.ProjectIcon("monogram", text = "C", color = "teal")))) else it })
        fun tinted(scene: Scene, on: Boolean) { scene.parts.store.graph.prefs[dev.mako.vita.code.data.DevicePrefs.groupTint] = on }
        shoot("tint-dark") { scene -> remember { tinted(scene, true) }; List(scene, colored) }
        shoot("tint-light", dark = false) { scene -> remember { tinted(scene, true) }; List(scene, colored) }
        shoot("tint-swipe", steps = listOf { view, _ -> drag(view, view.height * 0.585f, view.width * 0.32f, release = true) }) { scene -> remember { tinted(scene, true) }; List(scene, colored) }
        shoot("tint-swipe-light", dark = false, steps = listOf { view, _ -> drag(view, view.height * 0.585f, view.width * 0.32f, release = true) }) { scene -> remember { tinted(scene, true) }; List(scene, colored) }
        shoot("tint-off", steps = listOf { _, scene -> tinted(scene, false) }) { scene -> remember { tinted(scene, false) }; List(scene, colored) }
    }

    protected fun swipe() {
        shoot("swipe-open", steps = listOf { view, _ -> drag(view, view.height * 0.66f, view.width * 0.32f, release = true) }) { List(it) }
        shoot("swipe-first-light", dark = false, steps = listOf { view, _ -> drag(view, view.height * 0.19f, view.width * 0.32f, release = true) }) { List(it, HomeState(loaded = true, needsYou = 2, items = plain)) }
        shoot("swipe-armed", steps = listOf { view, _ -> drag(view, view.height * 0.66f, view.width * 0.66f) }) { List(it) }
    }

    protected fun select() = shoot("select", steps = listOf { _, scene -> scene.parts.ui.selected = setOf("a:4", "a:5") }) { scene ->
        List(scene)
        if (scene.parts.ui.selected != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SelectionBar(scene.parts, HomePage.of(state).keys) }
    }

    protected fun sheets() {
        shoot("group-edit", dark = false, steps = listOf { _, scene -> scene.parts.navigator.editGroup(ThreadGroup("g", "Checkout", dev.mako.vita.protocol.ProjectIcon("monogram", text = "C", color = "teal"))) { } }) { List(it) }
        val threads = listOf("Release notes for 2.4", "Refactor cart totals", "Pick a payment provider", "Fix the race between saving a draft and sending it").mapIndexed { index, title ->
            dev.mako.vita.protocol.HomeThread("a", dev.mako.vita.protocol.ThreadShell("$index", "p", title, dev.mako.vita.protocol.ModelSelection("c", "m"), createdAt = 100L - index))
        }
        val parts = mapOf(HomePart.Pinned to threads.take(1), HomePart.Finished to threads.subList(1, 3), HomePart.Recent to threads.drop(3), HomePart.Settled to threads.take(1))
        shoot("arrange", steps = listOf { _, scene -> scene.sheets.show { ArrangeList(scene.parts.actions, HomeState(), parts, Arranged.UntilWork) } }) { List(it) }
        shoot("filter", steps = listOf { _, scene -> scene.menus.openFilter(state.copy(projects = listOf(ProjectChoice("s", "Shop"), ProjectChoice("v", "Vita")), project = "s"), 9, scene.parts, arranges = true, Origin()) }) { List(it) }
    }

    protected fun others() {
        shoot("search", steps = listOf { _, scene -> scene.parts.store.graph.prefs[HomePrefs.searches] = listOf("refunds", "image pipeline") }) { SearchPage(it.parts, rememberLazyListState(), PaddingValues()) }
        shoot("search-results", dark = false) { Found(it) }
        shoot("search-found") { Found(it) }
        val unsent = HomeItem.Unsent(UnsentRow("task:1", true, "Look at the checkout flow, it feels slow", "", "Demo Mac", say(R.string.home_unsent_draft)))
        val lost = HomeState(trouble = say(R.string.home_headline_unreachable, "Demo Mac"), notice = LinkNotice(say(R.string.home_notice_trying), LinkNotice.Kind.Trying, "a"))
        shoot("unreachable") { List(it, lost.copy(items = listOf(HomeItem.Label("l0", say(R.string.home_section_unsent)), unsent))) }
        shoot("unreachable-empty", dark = false) { List(it, lost.copy(empty = EmptyHome("Demo Mac", say(R.string.home_empty_unreachable, "Demo Mac"), EmptyHome.Action.Reconnect, environmentId = "a"))) }
        shoot("empty", dark = false) { List(it, HomeState(loaded = true, empty = EmptyHome("No threads yet", "Threads you start here or on your computer show up here.", EmptyHome.Action.Thread))) }
        shoot("loading") { List(it, HomeState(empty = EmptyHome("Loading", "", loading = true))) }
        shoot("archive", dark = false) { ArchiveScreen(Route.Archive()) }
        val note = PressureNote("a", "Studio Mac", HostPressure(memory = "severe"), listOf(PressureKind.Memory), emptyList())
        shoot("pressure") { scene -> List(scene, state.copy(pressure = listOf(note))) }
        shoot("folders") { scene ->
            List(scene, state.copy(items = listOf(
                HomeItem.Folder(FolderRow("s", "Shop", ProjectMark("S"), true, 0, null, "a" to "s")), HomeItem.Row((rows[3] as HomeItem.Row).row.copy(inFolder = true)), HomeItem.Row((rows[8] as HomeItem.Row).row.copy(inFolder = true)),
                HomeItem.FolderMore("s", 4), HomeItem.Folder(FolderRow("v", "Vita", ProjectMark("V"), false, 3, HiddenSignal.NeedsYou, "a" to "v")),
            ), notice = null))
        }
    }
}

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeListPictures : HomePictures() {
    @Test fun pictures() = list()
}

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeTouchPictures : HomePictures() {
    @Test fun pictures() { tint(); swipe(); select() }
}

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeStatePictures : HomePictures() {
    @Test fun pictures() { sheets(); others() }
}

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeTilePictures : HomePictures() {
    @Test fun pictures() = tiles()
}

package dev.mako.vita.code.home

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadStatus
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Follows the lines of the list from frame to frame while something above them changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeMotionTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private fun row(id: String, title: String, section: ThreadSection = ThreadSection.Active) = HomeItem.Row(
        ThreadRow(
            key = "a:$id", environmentId = "a", threadId = id, section = section, title = title, status = null, time = "2m", note = null, messageId = null,
            mark = ProjectMark("S"), project = "Shop", machine = null, branch = null, worktree = false, pull = null, issues = emptyList(), providers = emptyList(), subagents = 0,
            pinned = false, queued = false, pending = false, pressure = null, unread = false, stale = false, retitling = false, group = null, lastOfGroup = false, swipe = null, launching = false,
        ),
    )

    private val items = listOf(
        HomeItem.Label("l0", "Not sent"), HomeItem.Unsent(UnsentRow("task:1", true, "Draft line", "Shop", "Studio Mac", "Draft")),
        HomeItem.Label("l1", "Recent"), row("1", "First line"), row("2", "Second line"),
        HomeItem.Shelf(ThreadSection.Snoozed, 1, false), HomeItem.Shelf(ThreadSection.Settled, 9, true), row("8", "Old line", ThreadSection.Settled), HomeItem.MoreSettled(3, HomeItem.MoreSettled.State.Ready),
    )
    private var state by mutableStateOf(HomeState(loaded = true, needsYou = 1, items = items))
    private lateinit var root: View
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    /** The test's own, since the one of the system lets every animation end in its first frame here. */
    private val clock = BroadcastFrameClock()
    private var time = 0L

    private fun frame() {
        val looper = shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        looper.idle()
        owner(root)?.measureAndLayoutForTest()
    }

    private fun owner(view: View): RootForTest? = view as? RootForTest ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    /** Where each line stands now, by its words. */
    private fun lines(): Map<String, Float> = buildMap {
        fun visit(node: SemanticsNode) {
            val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            if (words != null) putIfAbsent(words, node.positionInRoot.y)
            node.children.forEach(::visit)
        }
        visit(checkNotNull(owner(root)).semanticsOwner.unmergedRootSemanticsNode)
    }

    /** How far the headline's lower edge reaches past the top of the first line below it. */
    private fun headlineOverlap(): Float {
        val nodes = mutableListOf<SemanticsNode>()
        fun visit(node: SemanticsNode) {
            nodes += node
            node.children.forEach(::visit)
        }
        visit(checkNotNull(owner(root)).semanticsOwner.unmergedRootSemanticsNode)
        fun words(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        val top = nodes.first { words(it) == "Not sent" }.positionInRoot.y
        return nodes.filter { "need" in words(it) }.maxOf { it.positionInRoot.y + it.size.height } - top
    }

    private fun Map<String, Float>.of(words: String) = entries.firstOrNull { words in it.key }?.value

    /** Runs a change and returns how far each named line had moved at every frame. */
    private fun follow(what: String, names: List<String>, change: HomeState): List<List<Float>> {
        val from = lines().let { now -> names.map { checkNotNull(now.of(it)) { "$it is not in ${now.keys}" } } }
        state = change
        val strip = mutableListOf<Bitmap>()
        var overlap = Float.NEGATIVE_INFINITY
        return List(110) {
            frame()
            overlap = maxOf(overlap, headlineOverlap())
            val now = lines()
            val moved = names.mapIndexed { index, name -> checkNotNull(now.of(name)) { name } - from[index] }
            if (folder != null && strip.size < 12 && (strip.isNotEmpty() || moved.any { it != 0f })) strip += Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
            moved
        }.also {
            if (strip.isNotEmpty()) save(what, strip)
            println("$what: headline ends ${-overlap} px above the list at its closest")
            assertTrue("$what laid the headline $overlap px over the list", overlap <= 0f)
        }
    }

    /** The first frames of a change side by side, to look at them without a phone. */
    private fun save(what: String, strip: List<Bitmap>) {
        val scale = 0.38f
        val width = (root.width * scale).toInt()
        val height = (root.height * 0.55f * scale).toInt()
        val sheet = Bitmap.createBitmap(width * 6, height * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        strip.forEachIndexed { index, one ->
            canvas.save()
            canvas.translate((index % 6 * width).toFloat(), (index / 6 * height).toFloat())
            canvas.clipRect(0, 0, width - 6, height - 6)
            canvas.scale(scale, scale)
            canvas.drawBitmap(one, 0f, 0f, null)
            canvas.restore()
        }
        folder!!.mkdirs()
        File(folder, "motion-${what.lowercase().replace(' ', '-')}.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** How strongly teal shows between two heights. Only the line of the row that comes or goes is teal. */
    private fun teal(picture: Bitmap, top: Float, bottom: Float): Int {
        val from = top.toInt().coerceIn(0, picture.height - 1)
        val rows = (bottom.toInt().coerceAtMost(picture.height) - from).coerceAtLeast(0)
        val pixels = IntArray(picture.width * rows)
        if (rows > 0) picture.getPixels(pixels, 0, picture.width, 0, from, picture.width, rows)
        return pixels.maxOfOrNull { (it shr 8 and 0xff) - (it shr 16 and 0xff) } ?: 0
    }

    /**
     * Follows a row that comes or goes and the one that moves out of or into its place. While their
     * words lie on each other, the row must be next to invisible.
     */
    private fun apart(what: String, name: String, next: String, change: HomeState) {
        val pad = 12f * root.resources.displayMetrics.density
        val before = lines()
        var place = before.of(name)
        val seen = mutableListOf<Pair<Float, Int>>()
        val strip = mutableListOf<Bitmap>()
        val height = 78f * root.resources.displayMetrics.density
        fun draw() = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        var full = before.of(name)?.let { teal(draw(), it, it + height) } ?: 0
        state = change
        repeat(60) {
            frame()
            val now = lines()
            place = now.of(name) ?: place
            val top = place ?: return@repeat
            val picture = draw()
            if (folder != null && strip.size < 12) strip += picture
            // How far the moving row's first line still reaches into the last line of the other one.
            val overlap = top + height - pad - (checkNotNull(now.of(next)) + pad)
            // Rows that were removed are not drawn here, so their strength comes from the fade itself.
            val strength = if (now.of(name) != null) teal(picture, if (overlap > 0f) checkNotNull(now.of(next)) else top, top + height) else (full * Leave.vectorize(Float.VectorConverter).getValueFromNanos(it * 16_000_000L, AnimationVector1D(1f), AnimationVector1D(0f), AnimationVector1D(0f)).value).toInt()
            seen += overlap to strength
        }
        if (folder != null) save(what, strip)
        full = maxOf(full, seen.maxOf { it.second })
        assertTrue("$what showed nothing", full > 60)
        val worst = seen.filter { it.first > 0f }.maxOfOrNull { it.second } ?: 0
        println("$what: ${worst * 100 / full}% visible at most while covered, ${seen.count { it.first > 0f }} frames covered")
        println("$what: strength by frame ${seen.take(14).map { it.second * 100 / full }}, overlap ${seen.take(14).map { it.first.toInt() }}")
        assertTrue("$what showed ${worst * 100 / full}% of a row while another lay on it", worst <= full * 0.15f)
    }

    private fun together(what: String, names: List<String>, change: HomeState) {
        val frames = follow(what, names, change)
        val apart = frames.maxOf { moved -> moved.max() - moved.min() }
        val steps = frames.map { it.first() }.distinct().size
        println("$what: moved ${frames.last()} in $steps steps, at most $apart px apart")
        assertTrue("$what moved nothing", abs(frames.last().first()) > 20f)
        assertTrue("$what jumped", steps > 5)
        assertTrue("$what pulled the lines $apart px apart", apart <= 1.5f)
    }

    /** One test, since Compose keeps one dispatcher for the process, which does not survive the reset between two. */
    @Test fun `what is below a change moves as one block`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val graph = Graph(controller.get(), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        root = controller.get().window.decorView
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val scopeOfFrames = CoroutineScope(Dispatchers.Main + clock)
        scopeOfFrames.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(controller.get())
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent {
            VitaTheme(true) {
                CompositionLocalProvider(LocalGraph provides graph, LocalMenus provides remember { Menus() }, LocalNavigator provides Nowhere) {
                    val view = LocalView.current
                    val context = LocalContext.current
                    val scope = rememberCoroutineScope()
                    val parts = remember {
                        val store = HomeStore.of(graph)
                        val ui = HomeUi()
                        val actions = HomeActions(store, ui, Nowhere, HomeFrame(), view, scope)
                        HomeParts(store, ui, actions, MenuMaker(actions, Nowhere, Menus(), { vitaColors(context, Tint.Anthracite, true) }), Nowhere, ThreadRowLayout.Default)
                    }
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { HomeList(parts, state, rememberLazyListState(), PaddingValues()) }
                }
            }
        }
        repeat(60) { frame() }
        val all = listOf("Search all threads", "Not sent", "Draft line", "Recent", "First line", "Second line", "Snoozed", "Settled", "Old line", "Show 3 more")
        val below = listOf("Settled", "Old line", "Show 3 more")
        val calm = state
        val trouble = calm.copy(notice = LinkNotice("Laptop isn't answering", LinkNotice.Kind.Trying, "b"))
        val failures = listOf(
            runCatching { together("Notice coming", all, trouble) },
            runCatching { together("Notice leaving", all, calm) },
            runCatching { together("Headline to two lines", all, calm.copy(needsYou = 1_000_000_000)) },
            runCatching { together("Headline to one line", all, calm) },
            runCatching {
                val open = items.flatMap { if (it is HomeItem.Shelf && it.section == ThreadSection.Snoozed) listOf(it.copy(open = true), row("s", "Asleep", ThreadSection.Snoozed), row("t", "Asleep too", ThreadSection.Snoozed)) else listOf(it) }
                together("Shelf opening", below, calm.copy(items = open))
                together("Shelf closing", below, calm)
            },
            runCatching {
                val asking = row("new", "Brand new line").let { it.copy(row = it.row.copy(status = RowStatus("Asks to run a command", ThreadStatus.Approval))) }
                val more = calm.copy(items = items.flatMap { if (it.key == "a:1") listOf(asking, it) else listOf(it) })
                apart("Row coming", "Brand new line", "First line", more)
                apart("Row leaving", "Brand new line", "First line", calm)
            },
        ).mapNotNull { it.exceptionOrNull()?.message }
        recomposer.cancel()
        scopeOfFrames.cancel()
        controller.pause().stop().destroy()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}

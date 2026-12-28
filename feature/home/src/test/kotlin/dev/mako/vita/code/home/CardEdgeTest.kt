package dev.mako.vita.code.home

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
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
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ThreadSection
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

/** Reads the lower corners of a card in every frame while its rows come and go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardEdgeTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private fun row(id: String, title: String, section: ThreadSection = ThreadSection.Active, folder: Boolean = true) = HomeItem.Row(
        ThreadRow(
            key = "a:$id", environmentId = "a", threadId = id, section = section, title = title, status = null, time = "2m", note = null, messageId = null,
            mark = ProjectMark("S"), project = "Shop", machine = null, branch = null, worktree = false, pull = null, issues = emptyList(), providers = listOf("Codex"), subagents = 0,
            pinned = false, queued = false, pending = false, pressure = null, unread = false, stale = false, retitling = false, group = null, lastOfGroup = false, swipe = null, launching = false, inFolder = folder,
        ),
    )

    private fun folder(id: String, open: Boolean) = HomeItem.Folder(FolderRow(id, "Project $id", ProjectMark(id), open, 0, null, "a" to id))
    private fun settled(open: Boolean = false) = HomeItem.Shelf(ThreadSection.Settled, 353, open)

    private var items by mutableStateOf<List<HomeItem>>(emptyList())
    private lateinit var root: View
    private val clock = BroadcastFrameClock()
    private var time = 0L
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    private fun owner(view: View): RootForTest? = view as? RootForTest ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    private fun frame() {
        val looper = shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        looper.idle()
        owner(root)?.measureAndLayoutForTest()
    }

    private fun touch(words: String) {
        val node = owner(root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, node.positionInRoot.x + 20f, node.positionInRoot.y + 10f, 0).let { root.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN)
        repeat(4) { frame() }
        send(MotionEvent.ACTION_UP)
    }

    private val dp get() = root.resources.displayMetrics.density
    private var ground = 0
    private var raised = 0

    private fun light(pixel: Int) = (pixel shr 8) and 0xff

    /** The lowest place of the first card in the column [x], from the middle of its first row on. */
    private fun Bitmap.lowest(x: Float, from: Int): Int {
        val pixels = IntArray(height).also { getPixels(it, 0, 1, x.toInt(), 0, 1, height) }
        val half = (light(ground) + light(raised)) / 2
        var y = from
        while (y < height - 1 && light(pixels[y + 1]) > half) y++
        return y
    }

    private class Edge(val at: Int, val left: Int, val right: Int)

    private fun Bitmap.edge(top: Int): Edge {
        val middle = lowest(30 * dp, top)
        return Edge(middle, middle - lowest(13.5f * dp, top), middle - lowest(width - 13.5f * dp, top))
    }

    // Inspect all frames at full resolution without holding a screen-sized native buffer per frame.
    private val picture by lazy { Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888) }
    private fun draw(): Bitmap {
        picture.eraseColor(0)
        root.draw(Canvas(picture))
        return picture
    }

    /** Runs a change and looks at the card's lower end in every frame. [turn] is a second change on the way. */
    private fun follow(what: String, next: List<HomeItem>, turn: List<HomeItem>? = null, lit: String? = null) {
        val top = owner(root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith("Project") } }.positionInRoot.y.toInt()
        val before = draw().edge(top)
        if (lit != null) touch(lit)
        items = next
        val strip = folder?.let { Strip(it) }
        val seen = List(70) {
            if (turn != null && it == 8) items = turn
            frame()
            val picture = draw()
            strip?.add(picture)
            picture.edge(top)
        }
        strip?.save(what)
        println("$what: from ${before.at} by ${seen.map { it.at }.distinct()}, corners ${seen.minOf { minOf(it.left, it.right) } / dp} dp at least")
        seen.forEachIndexed { index, edge ->
            // A corner of 26 dp is 17 dp high where this looks. A square one would be nothing.
            assertTrue("$what, frame $index: a square corner, ${edge.left / dp} and ${edge.right / dp} dp", minOf(edge.left, edge.right) > 13 * dp)
        }
        val way = listOf(before.at) + seen.map { it.at }
        val whole = way.max() - way.min()
        assertTrue("$what moved nothing", whole > 30 * dp)
        val leap = way.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue("$what leapt $leap of $whole px", leap < whole * 0.35f)
    }

    /** Every raised block below the first [label] has round corners at both ends, in every frame in which it is there. */
    private fun blocks(what: String, next: List<HomeItem>, label: String) {
        val strip = folder?.let { Strip(it) }
        items = next
        repeat(50) { index ->
            frame()
            val picture = draw()
            strip?.add(picture)
            val half = (light(ground) + light(raised)) / 2
            fun column(x: Float) = IntArray(picture.height).also { picture.getPixels(it, 0, 1, x.toInt(), 0, 1, picture.height) }.map { light(it) > half }
            val middle = column(30 * dp)
            val side = column(13.5f * dp)
            // The search has corners of its own and stands above.
            var y = (170 * dp).toInt()
            while (y < middle.size) {
                if (!middle[y]) { y++; continue }
                val from = y
                while (y < middle.size && middle[y]) y++
                if (y - from < 60 * dp || y >= middle.size) continue
                val above = (from until y).first { side[it] } - from
                val below = y - 1 - (from until y).last { side[it] }
                assertTrue("$what, frame $index: a square corner at $from to $y, ${above / dp} and ${below / dp} dp ($label)", minOf(above, below) > 13 * dp)
            }
        }
        strip?.save(what)
    }

    /** Copy the first 18 samples directly to their places in the optional contact sheet. */
    private inner class Strip(private val folder: File) {
        private val scale = 0.4f
        private val width = (root.width * scale).toInt()
        private val height = (root.height * 0.62f * scale).toInt()
        private val sheet = Bitmap.createBitmap(width * 6, height * 3, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(sheet)
        private var index = 0

        fun add(one: Bitmap) {
            if (index >= 18) return
            canvas.save()
            canvas.translate((index % 6 * width).toFloat(), (index / 6 * height).toFloat())
            canvas.clipRect(0, 0, width - 6, height - 6)
            canvas.scale(scale, scale)
            canvas.drawBitmap(one, 0f, 0f, null)
            canvas.restore()
            index++
        }

        fun save(what: String) {
            folder.mkdirs()
            File(folder, "card-${what.lowercase().replace(' ', '-')}.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
            sheet.recycle()
        }
    }

    @Test
    fun `a card has round corners in every frame`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().actionBar?.hide()
        root = controller.get().window.decorView
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(controller.get(), work)
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val shut = listOf(folder("V", false), settled())
        val rows = listOf(row("1", "First thread"), row("2", "Second thread"), row("3", "Third thread"))
        val open = listOf<HomeItem>(folder("V", true)) + rows + settled()
        items = shut
        val page = ComposeView(controller.get())
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent {
            VitaTheme(true) {
                CompositionLocalProvider(LocalGraph provides graph, LocalMenus provides remember { Menus() }, LocalNavigator provides Nowhere) {
                    val view = LocalView.current
                    val scope = rememberCoroutineScope()
                    val colors = Vita.colors
                    ground = colors.ground.value.shr(32).toInt()
                    raised = colors.raised.value.shr(32).toInt()
                    val parts = remember {
                        val store = HomeStore.of(graph)
                        val ui = HomeUi()
                        val actions = HomeActions(store, ui, Nowhere, HomeFrame(), view, scope)
                        HomeParts(store, ui, actions, MenuMaker(actions, Nowhere, Menus(), { colors }), Nowhere, ThreadRowLayout.Default)
                    }
                    Box(Modifier.fillMaxSize().background(colors.ground)) { HomeList(parts, HomeState(loaded = true, items = items), rememberLazyListState(), PaddingValues()) }
                }
            }
        }
        repeat(60) { frame() }
        val failures = mutableListOf<String>()
        fun check(what: String, from: List<HomeItem>, to: List<HomeItem>, turn: List<HomeItem>? = null, lit: String? = null) {
            items = from
            repeat(90) { frame() }
            runCatching { follow(what, to, turn, lit) }.exceptionOrNull()?.let { failures += it.toString() }
        }
        check("Only group opens", shut, open, lit = "Project V")
        check("Only group closes", open, shut, lit = "Project V")
        check("Turned round while it opens", shut, open, turn = shut)
        check("Turned round while it closes", open, shut, turn = open)
        val several = listOf<HomeItem>(folder("A", true), row("9", "Another thread"))
        check("Last group opens", several + shut, several + open, lit = "Project V")
        check("Last group closes", several + open, several + shut, lit = "Project V")
        val group = listOf<HomeItem>(folder("A", false))
        check("First group opens", group + shut, several + shut)
        check("Last row goes", several + open, several + open - rows.last())
        check("Several rows go", several + open, group + shut)
        // Cards that were not there, or are gone: whatever is seen of them is round, above and below.
        val before = listOf<HomeItem>(settled())
        val old = listOf<HomeItem>(settled(open = true)) + listOf("4", "5", "6").map { row(it, "Old thread $it", ThreadSection.Settled, folder = false) }
        fun look(what: String, from: List<HomeItem>, to: List<HomeItem>, label: String) {
            items = from
            repeat(90) { frame() }
            runCatching { blocks(what, to, label) }.exceptionOrNull()?.let { failures += it.toString() }
        }
        /** The count stays with its label while the chevron turns in place at the trailing edge. Its width changes as it turns, so track its centre. */
        fun centres(to: List<HomeItem>): List<Int> {
            val nodes = owner(root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            fun words(value: String) = nodes.first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value } }
            val label = words("Settled")
            val gap = words("353").positionInRoot.x - label.positionInRoot.x - label.size.width
            assertTrue("the count follows the label at ${gap / dp} dp", gap / dp in 8f..22f)
            items = to
            return List(30) {
                frame()
                val picture = draw()
                val rows = label.size.height
                val pixels = IntArray(picture.width * rows).also { picture.getPixels(it, 0, picture.width, 0, label.positionInRoot.y.toInt(), picture.width, rows) }
                fun lit(x: Int) = (0 until rows).any { light(pixels[it * picture.width + x]) > light(ground) + 20 }
                val end = (picture.width - 1 downTo 0).first(::lit)
                val start = (end downTo 0).first { !lit(it) } + 1
                val inset = (picture.width - (start + end) / 2f) / dp
                assertTrue("chevron at the trailing edge, inset $inset dp", inset in 31f..37f)
                (start + end) / 2
            }
        }
        items = before
        repeat(90) { frame() }
        (centres(old) + centres(before)).let { all -> if (all.max() - all.min() > 4) failures += "The chevron moved: ${all.distinct()}" }
        look("Settled unfolds", before, old, "Settled")
        look("Settled folds", old, before, "Settled")
        look("Only row goes", listOf(HomeItem.Label("l", "Today"), row("7", "Lonely thread"), settled()), listOf(settled()), "Settled")
        recomposer.cancel()
        frames.cancel()
        work.cancel()
        controller.pause().stop().destroy()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}

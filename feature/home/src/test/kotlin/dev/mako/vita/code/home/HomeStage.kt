package dev.mako.vita.code.home

import android.app.Instrumentation
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.Moves
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.HomeSlots
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalHomeSlots
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Home, Threads and the archive with the real store, connected to computers that a test plays. */
class HomeStage(vararg macs: StandInMac, waitForPermissions: Boolean = true, /** Whether [seen] follows the tasks of an office. It reads every word on the page in every frame, so nobody else pays for it. */ private val tracks: Boolean = false, private val page: @Composable (PaddingValues) -> Unit) : AutoCloseable {
    val opened = mutableListOf<String>()
    val answered = mutableListOf<String>()
    var dark by mutableStateOf(true)
    var font by mutableStateOf(1f)
    val frame = HomeFrame()
    val graph: Graph
    val root: View
    val seen = Moves(800f)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = BroadcastFrameClock()
    var speed = 1f
    private val duration = object : MotionDurationScale { override val scaleFactor get() = speed }
    private var time = 0L
    private val close: () -> Unit

    private val navigator = object : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += (route as? Route.Thread)?.threadId ?: route.toString() }
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }
    private val slots = HomeSlots(requestAnswer = { _, thread, modifier, _ ->
        Column(modifier.fillMaxWidth().height(120.dp)) { Button("Allow $thread", Modifier.fillMaxWidth()) { answered += thread } }
    })

    init {
        SoftKeyStore.install()
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().actionBar?.hide()
        root = controller.get().window.decorView
        graph = Graph(controller.get(), scope)
        val recomposer = Recomposer(Dispatchers.Main + clock + duration)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val view = ComposeView(controller.get())
        view.setParentCompositionContext(recomposer)
        controller.get().setContentView(view)
        view.setContent {
            VitaTheme(dark) {
                CompositionLocalProvider(
                    LocalGraph provides graph, LocalNavigator provides navigator, LocalHomeFrame provides frame, LocalHomeSlots provides slots,
                    LocalDensity provides Density(LocalDensity.current.density, font),
                ) { MenuHost { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { page(PaddingValues(bottom = 96.dp)) } } }
            }
        }
        close = { recomposer.cancel(); frames.cancel(); scope.cancel(); controller.pause().stop().destroy() }
        until("the saved computers") { graph.environments.connections.value != null }
        macs.forEach { join(it, waitForPermissions) }
    }

    val back get() = (root.context as? ComponentActivity ?: (root.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).context as ComponentActivity)).onBackPressedDispatcher

    private fun join(mac: StandInMac, waitForPermissions: Boolean) {
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        val host = make.newInstance(
            SavedEnvironment(mac.id, StandInMac.Label, listOf(SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("stand-in")))), Http,
            Streams, SoftwareDpopKey.generate(), ClientIdentity("Vita test", "0.0.1", false), graph.connect, yes, part("cache"), scope, saved,
        ) as EnvironmentConnection
        @Suppress("UNCHECKED_CAST")
        val all = part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>
        all.value = all.value.orEmpty() + host
        host.start()
        until("connected") { host.link.value == Link.Online && host.config.value != null && host.shell.value.live && (!waitForPermissions || host.scopes.value != null) }
    }

    /** Whether all of the computers answer. */
    val online get() = graph.environments.connections.value.orEmpty().all { it.link.value == Link.Online && it.shell.value.live }

    private fun owners(view: View = root): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { owners(view.getChildAt(it)) } else emptyList()
    private fun nodes() = owners().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }
    private fun said(node: SemanticsNode) = with(node.config) { getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    fun words() = nodes().flatMap(::said).filter { it.isNotBlank() }
    fun sees(words: String) = words().any { words in it }

    /** Tell Compose as Android does when someone uses a hardware key. */
    fun keyboard() {
        Instrumentation().setInTouchMode(false)
        owners().forEach { (it as ViewTreeObserver.OnTouchModeChangeListener).onTouchModeChanged(false) }
        frame()
    }

    fun heading(name: String): SemanticsNode = nodes().filter { name in said(it) }.firstNotNullOfOrNull { node ->
        generateSequence(node) { it.parent }.firstOrNull { SemanticsProperties.Heading in it.config && SemanticsActions.OnClick in it.config }
    } ?: error("No heading for $name in ${words()}")

    fun states() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }

    /** Whether these words can be read to their end, with nothing cut off. */
    fun whole(words: String) = nodes().filter { node -> said(node).any { words in it } }.any { node ->
        val laid = ArrayList<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
        laid.isNotEmpty() && laid.all { one -> one.getLineEnd(one.lineCount - 1) == one.layoutInput.text.length && (0..<one.lineCount).none { one.isLineEllipsized(it) || one.getLineRight(it) > one.size.width + 1 } }
    }

    /** Where a thing with these words at its beginning stands, in dp. */
    fun places(words: Regex) = buildMap { for (node in nodes()) said(node).firstNotNullOfOrNull { words.find(it)?.value }?.let { putIfAbsent(it, node.positionInRoot.y / density) } }
    val density get() = root.resources.displayMetrics.density
    fun order() = seen.places.entries.sortedBy { it.value }.map { it.key }

    /** One picture. It takes [wall] of real time at least, by default as long as it does on a phone. */
    fun frame(nanos: Long = 16_000_000L, wall: Long = nanos) {
        val start = System.nanoTime()
        Snapshot.sendApplyNotifications()
        val looper = shadowOf(Looper.getMainLooper())
        looper.idleFor(Duration.ofNanos(nanos))
        time += nanos
        clock.sendFrame(time)
        looper.idle()
        owners().forEach { it.measureAndLayoutForTest() }
        if (tracks) seen.see(places(Task))
        // The store, the pacer and the connections live by the real clock.
        Thread.sleep((wall / 1_000_000 - (System.nanoTime() - start) / 1_000_000).coerceAtLeast(0))
    }

    fun watch(ms: Long, each: () -> Unit = {}) {
        val end = System.currentTimeMillis() + ms
        var pictures = 0L
        while (System.currentTimeMillis() < end || pictures * 16 < ms) { each(); frame(); pictures++ }
    }

    /**
     * Lets something come to rest that only frames and the looper's clock move: a menu, a sheet, a fold, a fling or
     * another text size. It is as many pictures as in [watch], in less real time. What waits for the store, the pacer or
     * a computer needs [until], and what must not happen needs [watch].
     */
    fun rest(ms: Long, each: () -> Unit = {}) {
        // Tiles are drawn away from the main thread, and a picture to look at has to have them.
        if (Records) return watch(ms, each)
        repeat(((ms + 15) / 16).toInt()) { each(); frame(wall = Quick) }
    }

    fun until(what: String, ms: Long = 15_000, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ready()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what\nOn screen: ${words()}")
            frame()
        }
    }

    private var since = 0L
    fun finger(action: Int, at: Offset) {
        if (action == MotionEvent.ACTION_DOWN) since = SystemClock.uptimeMillis()
        MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, at.x * density, at.y * density, 0).let { root.dispatchTouchEvent(it); it.recycle() }
        // A gesture is timed by the looper's clock.
        frame(wall = if (Records) 16_000_000L else Quick)
    }

    fun tap(at: Offset) { finger(MotionEvent.ACTION_DOWN, at); frame(); finger(MotionEvent.ACTION_UP, at) }

    /** Touches what has these words as a screen reader does, with no finger. */
    fun press(words: String) {
        until("“$words”") { nodes().any { words in said(it) } }
        generateSequence(nodes().last { words in said(it) }) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick)?.action != null }.config[SemanticsActions.OnClick].action!!()
        frame()
    }

    /** Opens the menu of the row that begins with [words], as TalkBack does. */
    fun menu(words: String) {
        fun more() = nodes().filter { node -> said(node).any { it.startsWith(words) } }.firstNotNullOfOrNull { node -> generateSequence(node) { it.parent }.firstNotNullOfOrNull { one -> one.config.getOrNull(SemanticsActions.CustomActions).orEmpty().find { it.label == "More actions" } } }
        until("the row “$words”") { more() != null }
        more()!!.action()
        rest(600)
    }

    /** What TalkBack offers for the row that begins with [words], beside a touch. */
    fun offers(words: String): List<String> = nodes().filter { node -> said(node).any { it.startsWith(words) } }
        .firstNotNullOfOrNull { node -> generateSequence(node) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.CustomActions) } }.orEmpty().map { it.label }

    /** Pulls the row with these words from one place to another, in dp, and lets go. */
    fun pull(words: String, from: Float, to: Float) {
        val at = places(Regex(Regex.escape(words))).values.first() + 10f
        finger(MotionEvent.ACTION_DOWN, Offset(from, at))
        repeat(14) { finger(MotionEvent.ACTION_MOVE, Offset(from + (to - from) * (it + 1) / 14, at)) }
        finger(MotionEvent.ACTION_UP, Offset(to, at))
    }

    fun type(words: String) {
        until("a field") { nodes().any { it.config.getOrNull(SemanticsActions.SetText)?.action != null } }
        nodes().last { it.config.getOrNull(SemanticsActions.SetText)?.action != null }.config[SemanticsActions.SetText].action!!(AnnotatedString(words))
        frame()
    }

    fun shot(name: String, fit: Boolean = false) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        val height = if (fit) minOf(root.height, (nodes().filter { said(it).isNotEmpty() }.maxOf { it.boundsInRoot.bottom } + 48f * density).toInt()) else root.height
        if (fit) check(height < root.height) { "The last row must fit in $name" }
        val picture = Bitmap.createBitmap(root.width, height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    override fun close() = close.invoke()

    private companion object {
        val Task = Regex("^Task \\d\\d")
        val Records = System.getenv("VITA_PICTURES") != null
        const val Quick = 4_000_000L

        // One for all, or every computer of every test would read the system's certificates and start threads of its own.
        val Http: OkHttpClient = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val Streams: OkHttpClient = Http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
    }
}

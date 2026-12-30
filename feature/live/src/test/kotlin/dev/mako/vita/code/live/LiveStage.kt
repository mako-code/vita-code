package dev.mako.vita.code.live

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import java.io.File
import java.security.Security
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer

/** A live page as the app shows it, over the one bar and joined to a computer that the test plays. */
internal class LiveStage(private val mac: StandInMac, private val dark: Boolean = true, private val font: Float = 1f, private val rtl: Boolean = false) : Navigator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("in the background: $error") })
    private val controller = run {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    val activity: ComponentActivity get() = controller.get()
    val root: View get() = activity.window.decorView
    val graph = Security.addProvider(PhoneKeys).let { Graph(activity, scope) }
    val opened = ArrayList<Route>()
    val toasts = ArrayList<String>()
    var backs = 0
    private val sheets = SheetStack()
    private val menus = Menus()

    // Compose's own clock stops for good when a test leaves a frame behind, so each stage has one of its own.
    private val clock = BroadcastFrameClock()
    private var nanos = 0L
    private val drawing = CoroutineScope(Dispatchers.Main + clock)
    private val recomposer = Recomposer(drawing.coroutineContext)
    private var page by mutableStateOf<(@Composable () -> Unit)?>(null)
    lateinit var host: EnvironmentConnection
        private set

    override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
    override fun back() { backs++ }
    override fun replace(route: Route) { opened += route }
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
    override fun toast(message: String, action: String?, onAction: () -> Unit) { toasts += message }

    init {
        activity.actionBar?.hide()
        drawing.launch { recomposer.runRecomposeAndApplyChanges() }
        activity.setContent(recomposer) {
            CompositionLocalProvider(
                LocalGraph provides graph, LocalNavigator provides this, LocalDensity provides Density(LocalDensity.current.density, font),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                VitaTheme(dark) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        SheetHost(sheets) {
                            val stage = rememberStage<Unit>()
                            MenuHost(menus) { DockHost(stage) { StageHost(stage, root = { page?.invoke() }) { } } }
                        }
                    }
                }
            }
        }
        join()
    }

    private fun join() {
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
        val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        host = make.newInstance(
            SavedEnvironment(mac.id, StandInMac.Label, listOf(SavedRoute.paired(mac.url.toHttpUrl(), Credential.Bearer("stand-in")))), http,
            http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), SoftwareDpopKey.generate(), ClientIdentity("Vita stage", "0.0.1", false), graph.connect, yes, part("cache"), scope, saved,
        ) as EnvironmentConnection
        until("the saved computers are read") { graph.environments.connections.value != null }
        @Suppress("UNCHECKED_CAST")
        (part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>).value = listOf(host)
        host.start()
        until("connected") { host.link.value == Link.Online && host.config.value != null && host.shell.value.live && host.scopes.value != null }
    }

    /** Shows [content], or nothing, as when the user has gone back. */
    fun show(content: (@Composable () -> Unit)?) {
        page = content
        pass(200)
    }

    private fun picture() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        nanos += 16_666_667
        clock.sendFrame(nanos)
        shadowOf(Looper.getMainLooper()).idle()
        roots().forEach { it.measureAndLayoutForTest() }
    }

    /**
     * Lets [ms] pass on the page's own clock, as fast as this computer can. Animations, delays and effects of the page
     * go by it. The computer on the other side does not, so what it sends is waited for with [until].
     */
    fun pass(ms: Long) = repeat(((ms + 15) / 16).toInt()) { picture() }

    /** Lets [ms] pass for the page and for the threads and sockets behind it. */
    fun turn(ms: Long = 32) {
        val end = System.currentTimeMillis() + ms
        // As many pictures as [ms] have, however busy this computer is.
        var pictures = 0L
        do {
            pictures++
            picture()
            Thread.sleep(4)
        } while (System.currentTimeMillis() < end || pictures * 16 < ms)
    }

    fun until(what: String, ms: Long = 10_000, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ready()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what\nOn screen: ${words()}\nToasts: $toasts").also { runCatching { shot("failed") } }
            turn(16)
        }
    }

    private fun roots(view: View = root): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }
    private fun said(node: SemanticsNode): List<String> = with(node.config) {
        getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(getOrNull(SemanticsProperties.EditableText)?.text)
    }

    fun words(): List<String> = nodes().flatMap(::said).filter { it.isNotBlank() }
    fun placeOf(text: String): Rect = nodes().last { text in said(it) }.boundsInRoot
    fun sees(text: String): Boolean = words().any { text in it }

    fun tap(text: String) {
        fun target(): SemanticsNode? = nodes().filter { node -> said(node).any { it == text } }.reversed().firstNotNullOfOrNull { found ->
            generateSequence(found) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action != null && it.config.getOrNull(SemanticsProperties.Disabled) == null }
        }
        until("“$text” can be tapped") { target() != null }
        target()!!.config[SemanticsActions.OnClick].action!!()
        pass(300)
    }

    inline fun <reified T : View> view(): T = find(root) { it is T } as T
    fun find(view: View, wanted: (View) -> Boolean): View? =
        if (wanted(view)) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it), wanted) } }

    /** Fingers on [view], each step the places of all that are down, in its own pixels. The first of them lifts first. */
    fun fingers(view: View, vararg steps: List<Pair<Float, Float>>, lift: Int = 0) {
        val start = SystemClock.uptimeMillis()
        var down = emptyList<Int>()
        var last = emptyList<Pair<Float, Float>>()
        fun send(action: Int, index: Int, ids: List<Int>, at: List<Pair<Float, Float>>) {
            val event = MotionEvent.obtain(
                start, SystemClock.uptimeMillis(), action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), ids.size,
                Array(ids.size) { MotionEvent.PointerProperties().apply { id = ids[it]; toolType = MotionEvent.TOOL_TYPE_FINGER } },
                Array(ids.size) { MotionEvent.PointerCoords().apply { x = at[it].first; y = at[it].second; pressure = 1f; size = 1f } }, 0, 0, 1f, 1f, 0, 0, 0, 0,
            )
            view.dispatchTouchEvent(event)
            event.recycle()
            turn(8)
        }
        for (step in steps) {
            while (down.size < step.size) {
                down = down + (down.maxOrNull()?.plus(1) ?: 0)
                send(if (down.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, down.size - 1, down, step.take(down.size))
                last = step.take(down.size)
            }
            while (down.size > step.size) {
                send(MotionEvent.ACTION_POINTER_UP, lift, down, last)
                down = down.filterIndexed { index, _ -> index != lift }
                last = last.filterIndexed { index, _ -> index != lift }
            }
            send(MotionEvent.ACTION_MOVE, 0, down, step)
            last = step
        }
        send(MotionEvent.ACTION_UP, 0, down, last)
    }

    val asksForKeyboard: Boolean get() = shadowOf(activity.getSystemService(InputMethodManager::class.java)).isSoftInputVisible

    /** Puts a keyboard over the lower part of the screen, or takes it away. */
    fun keyboard(shown: Boolean) {
        val type = WindowInsetsCompat.Type.ime()
        val tall = if (shown) (root.height * 0.38f).toInt() else 0
        ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder().setInsets(type, Insets.of(0, 0, 0, tall)).setVisible(type, shown).build())
        pass(600)
    }

    fun shot(name: String) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    fun leave() = controller.pause().stop().let { pass(200) }
    fun come() = controller.restart().start().resume().let { pass(200) }

    fun end() {
        page = null
        turn(50)
        recomposer.cancel()
        drawing.cancel()
        controller.pause().stop().destroy()
        host.stop()
        scope.cancel()
    }
}

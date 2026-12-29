package dev.mako.vita.code.composer

import dev.mako.vita.code.ServerOnRequest
import dev.mako.vita.code.testing.StandInMac
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config
import org.junit.runner.RunWith
import org.junit.Before
import org.junit.After
import javax.crypto.spec.SecretKeySpec
import java.util.Enumeration
import java.util.Date
import java.util.Collections
import java.security.cert.Certificate
import java.security.Security
import java.security.Provider
import java.security.KeyStoreSpi
import java.security.Key
import java.io.OutputStream
import java.io.InputStream
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedDraft
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.Vault
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The composer's own screens on the JVM, joined to the real test server. What is on screen is found
 * and tapped by its words, as TalkBack would, so a test goes through the same code as a finger.
 */
class Stage(private val helper: dev.mako.vita.code.data.Smart? = null, look: String? = null) : Navigator {
    val looks = (System.getenv("VITA_LOOK") ?: look).orEmpty().split(',').filter { it.isNotBlank() }
    init {
        // Such as "+de-w360dp-h640dp", to look at the same scenario on another phone.
        looks.filter { it.startsWith("+") }.forEach { RuntimeEnvironment.setQualifiers(it) }
        if ("still" in looks) android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("in the background: $error") })
    private val controller = run {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().windowFocusChanged(true)
    }
    private val activity = controller.get()
    // A window recomposer uses the process-wide Choreographer. Robolectric resets the looper at
    // the end of each method, so the next scenario can wait forever on the previous window's frame.
    private val clock = BroadcastFrameClock()
    private val pace = object : androidx.compose.ui.MotionDurationScale {
        override val scaleFactor = if ("still" in looks) 0f else 1f
    }
    // Also report a failed composition when the abandoned window has no semantics to inspect.
    @Volatile private var uiError: Throwable? = null
    private val ui = CoroutineScope(Dispatchers.Main + clock + pace + CoroutineExceptionHandler { _, error -> uiError = error })
    private val recomposer = Recomposer(ui.coroutineContext)
    val changes get() = recomposer.changeCount
    private var frameNanos = 0L
    /** Pictures that were asked for one at a time, as those of a film or of a finger's way are. */
    private var singles = 0
    val graph = Security.addProvider(PhoneKeys).let { Graph(activity, scope) }.also { graph ->
        looks.firstNotNullOfOrNull { look -> look.removePrefix("language=").takeIf { it != look } }?.let { graph.prefs[dev.mako.vita.code.data.DevicePrefs.language] = it }
        Language.start(activity, graph.prefs)
        if (helper != null) Graph::class.java.getDeclaredField("smart").apply { isAccessible = true }.set(graph, helper)
    }
    val opened = ArrayList<Route>()
    val toasts = ArrayList<String>()
    var backs = 0
    internal val sheets = SheetStack()
    private var round by mutableIntStateOf(0)
    private var content: @Composable () -> Unit = {}
    val made = ArrayList<String>()

    override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
    override fun back() { backs++ }
    override fun replace(route: Route) { opened += route }
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
    override fun toast(message: String, action: String?, onAction: () -> Unit) { toasts += message }

    init {
        // Endless animations ask for the next frame at once. Without a clock of its own that never ends.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        activity.actionBar?.hide()
        ui.launch { recomposer.runRecomposeAndApplyChanges() }
        activity.setContent(recomposer) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val large = looks.firstNotNullOfOrNull { it.toFloatOrNull() } ?: density.fontScale
            CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides this, androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, large),
                androidx.compose.ui.platform.LocalLayoutDirection provides if ("rtl" in looks) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.platform.LocalLayoutDirection.current) {
                VitaTheme("light" !in looks) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        SheetHost(sheets) {
                            // The bar of the app, without its places.
                            val pages = dev.mako.vita.code.ui.motion.rememberStage<Unit>()
                            key(round) { dev.mako.vita.code.ui.dock.DockHost(pages) { dev.mako.vita.code.ui.motion.StageHost(pages, root = { Box(Modifier.fillMaxSize()) { content() } }) { } } }
                        }
                    }
                }
            }
        }
    }

    /** A finger at this place, in dp from the top left. */
    fun touch(x: Float, y: Float) {
        val density = activity.resources.displayMetrics.density
        val at = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            activity.dispatchTouchEvent(android.view.MotionEvent.obtain(at, android.os.SystemClock.uptimeMillis(), action, x * density, y * density, 0))
            turn(60)
        }
        turn(1_200)
    }

    /** A finger that goes down from the middle of these words by [by] dp and lets go after resting there. */
    fun drag(text: String, by: Float) {
        val density = activity.resources.displayMetrics.density
        val from = place(text).center
        val start = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = activity.dispatchTouchEvent(android.view.MotionEvent.obtain(start, android.os.SystemClock.uptimeMillis(), action, from.x, y, 0)).also { turn(20) }
        send(android.view.MotionEvent.ACTION_DOWN, from.y)
        for (step in 1..10) send(android.view.MotionEvent.ACTION_MOVE, from.y + by * density * step / 10)
        repeat(8) { send(android.view.MotionEvent.ACTION_MOVE, from.y + by * density) }
        send(android.view.MotionEvent.ACTION_UP, from.y + by * density)
        turn(900)
    }

    /** A finger that lets go [x] and [y] dp from where it came down in the middle of these words, on a way of a tenth of a second. */
    fun finger(text: String, x: Float, y: Float, wait: Long = 500, back: Float = 0f, /** Where it comes down instead, in pixels. */ from: Float? = null, cancel: Boolean = false) {
        val density = activity.resources.displayMetrics.density
        val down = place(text).center.let { if (from == null) it else it.copy(y = from) }
        val start = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, share: Float, returned: Float = 0f) = activity.dispatchTouchEvent(android.view.MotionEvent.obtain(start, android.os.SystemClock.uptimeMillis(), action, down.x + x * density * share, down.y + y * density * share + back * density * returned, 0)).also { turn(1) }
        send(android.view.MotionEvent.ACTION_DOWN, 0f)
        for (step in 1..6) send(android.view.MotionEvent.ACTION_MOVE, step / 6f)
        if (back != 0f) for (step in 1..12) send(android.view.MotionEvent.ACTION_MOVE, 1f, step / 12f)
        send(if (cancel) android.view.MotionEvent.ACTION_CANCEL else android.view.MotionEvent.ACTION_UP, 1f, if (back != 0f) 1f else 0f)
        turn(wait)
    }

    /** What TalkBack goes through, each with all of its words. */
    fun spoken(): List<String> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.filter { it.layoutInfo.isPlaced }.map { said(it).joinToString(", ") }.filter { it.isNotBlank() }

    fun entireTextVisible(text: String): Boolean {
        val node = find(text, exact = true) ?: return false
        val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        val layout = layouts.singleOrNull() ?: return false
        return !layout.hasVisualOverflow && !layout.isLineEllipsized(0) && layout.getLineEnd(0, visibleEnd = true) == text.length
    }

    /** Where these words are on the screen, in pixels. */
    fun place(text: String): Rect = find(text, exact = false)!!.boundsInRoot

    /** The same, also for what is scrolled out of sight. */
    fun lies(text: String): Rect = find(text, exact = false)!!.let { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    /** Where the card is that stands over the page. */
    fun pane(): Rect = nodes().last { it.config.getOrNull(SemanticsProperties.PaneTitle) != null }.boundsInRoot
    val tall: Int get() = activity.window.decorView.height

    fun pressBack() { activity.onBackPressedDispatcher.onBackPressed(); turn(900) }

    fun window(): View = activity.window.decorView
    fun picker() = shadowOf(activity)

    /** Whether Android was last asked to show the keyboard. */
    val asksForKeyboard: Boolean get() = shadowOf(activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)).isSoftInputVisible

    /** What stands in the field that has the cursor, or null. */
    fun writesIn(): String? = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    /** What Back does first: the keyboard goes, and the field keeps its place. */
    fun closeKeyboard() {
        activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
        turn(200)
    }

    /** Puts a keyboard over the lower part of the screen, or takes it away. */
    fun keyboard(shown: Boolean) {
        val root = activity.window.decorView
        val tall = if (shown) (root.height * 0.38f).toInt() else 0
        val type = androidx.core.view.WindowInsetsCompat.Type.ime()
        androidx.core.view.ViewCompat.dispatchApplyWindowInsets(root, androidx.core.view.WindowInsetsCompat.Builder().setInsets(type, androidx.core.graphics.Insets.of(0, 0, 0, tall)).setVisible(type, shown).build())
        turn(600)
    }

    /** For screens with a shader, which nothing on the JVM can draw. Everything but the picture goes on. */
    fun undrawn() { activity.window.decorView.visibility = View.INVISIBLE }

    fun show(content: @Composable () -> Unit) {
        this.content = content
        round++
        turn(300)
    }

    fun thread(host: EnvironmentConnection, id: String) = show {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, id, host.thread(id), remember { NowState() }) }
    }

    /** Pairs with the test server, or with what stands in for a second one at [url]. */
    fun connect(label: String = "Test Mac", url: String? = Companion.url): EnvironmentConnection {
        assumeTrue(url != null && codes.isNotEmpty())
        val key = SoftwareDpopKey.generate()
        val api = EnvironmentApi(http, url!!.toHttpUrl(), key)
        val (id, route) = wait { val id = api.descriptor().environmentId; id to SavedRoute.paired(url.toHttpUrl(), api.redeem(codes.removeAt(0), client, bindToKey = true)) }
        return join(id, label, route, key)
    }

    /** Connects to a computer that only this test plays. */
    internal fun connect(mac: StandInMac): EnvironmentConnection =
        join(mac.id, mac.id, SavedRoute.paired(mac.url.toHttpUrl(), dev.mako.vita.protocol.Credential.Bearer("stand-in")), SoftwareDpopKey.generate())

    private val client = ClientIdentity("Vita stage", "0.0.1", false)

    private fun join(id: String, label: String, route: SavedRoute, key: SoftwareDpopKey): EnvironmentConnection {
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        val host = make.newInstance(SavedEnvironment(id, label, listOf(route)), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), key, client, graph.connect, yes, part("cache"), scope, saved) as EnvironmentConnection
        @Suppress("UNCHECKED_CAST")
        val all = part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>
        all.value = all.value.orEmpty().filter { it.id != id } + host
        host.start()
        until("connected") { host.link.value == Link.Online && host.config.value != null && host.shell.value.live }
        return host
    }

    var frameTime: Duration = Duration.ofMillis(16)
        set(value) {
            field = value
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(value)
        }

    /** Let the UI finish the requested animation. RPCs run on worker threads and use real time. */
    fun turn(ms: Long = 32) {
        val frames = ((ms * 1_000_000L + frameTime.toNanos() - 1) / frameTime.toNanos()).coerceAtLeast(1).toInt()
        repeat(frames) { i ->
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(frameTime)
            frameNanos += frameTime.toNanos()
            clock.sendFrame(frameNanos)
            shadowOf(Looper.getMainLooper()).idle()
            uiError?.let { throw AssertionError("The test window stopped rendering", it) }
            roots().forEach { it.measureAndLayoutForTest() }
            // Every third picture leaves the threads behind it some time, also where each is asked for by itself.
            // What is recorded to be looked at keeps the time it had, since tiles are drawn on those threads.
            if (if (frames == 1 && !Records) singles++ % 3 == 0 else i % 3 == 0) Thread.sleep(4)
        }
    }

    fun until(what: String, ms: Long = if (url == null) 10_000 else 25_000, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ready()) {
            if (System.currentTimeMillis() > end) runCatching { shot("failed") }.let { throw AssertionError("Never happened: $what\nOn screen: ${words()}\nToasts: $toasts\nOpened: $opened") }
            turn()
        }
    }

    /** Exercise the real debounced vault write before simulating a fresh process. */
    fun awaitSaved(key: String, matches: (SavedDraft) -> Boolean) {
        val serializer = MapSerializer(String.serializer(), SavedDraft.serializer())
        until("the draft in the vault") {
            graph.vault.read("drafts", serializer)?.get(key)?.let(matches) == true
        }
    }

    fun reopenDrafts(): Drafts {
        val fresh = Drafts(Vault(File(graph.context.filesDir, "vault")), graph.drafts.files, scope)
        wait { fresh.awaitLoaded() }
        check(fresh.whole) { "Could not read the draft vault" }
        return fresh
    }

    fun <T> wait(work: suspend () -> T): T {
        val job = scope.async { runCatching { work() } }
        until("an answer") { job.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return job.getCompleted().getOrThrow()
    }

    private fun roots(view: View = activity.window.decorView): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }

    private fun said(node: SemanticsNode): List<String> = with(node.config) {
        getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(getOrNull(SemanticsProperties.EditableText)?.text)
    }

    /** What TalkBack says about the state of things, such as "On". */
    fun states(): List<String> = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }

    fun words(): List<String> = nodes().flatMap(::said).filter { it.isNotBlank() }
    fun hasMessageField(): Boolean = nodes().any { it.config.getOrNull(SemanticsActions.SetText)?.action != null } &&
        (sees("Reply") || sees("Ask anything") || sees("Add something while it works"))

    fun sees(text: String): Boolean = words().any { text in it }

    private fun find(text: String, exact: Boolean, first: Boolean = false): SemanticsNode? = nodes().filter { node -> said(node).any { if (exact) it == text else text in it } }.let { if (first) it.firstOrNull() else it.lastOrNull() }

    /** Taps the last thing on screen with these words, or the [first], or whatever around it can be tapped. */
    fun tap(text: String, exact: Boolean = true, long: Boolean = false, first: Boolean = false, settle: Boolean = true) {
        val action = if (long) SemanticsActions.OnLongClick else SemanticsActions.OnClick
        fun target(): SemanticsNode? = generateSequence(find(text, exact, first)) { it.parent }.firstOrNull { it.config.getOrNull(action)?.action != null && it.config.getOrNull(SemanticsProperties.Disabled) == null }
        until("“$text” can be tapped") { target() != null }
        target()!!.config[action].action!!()
        if (settle) turn(500)
    }

    /** Reads one viewport at a time, with an overlap, as a screen reader can. */
    fun readCard() {
        repeat(30) {
            val scroll = nodes().lastOrNull { node ->
                val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                range != null && range.value() < range.maxValue() && node.config.getOrNull(SemanticsActions.ScrollBy) != null
            } ?: return
            scroll.config[SemanticsActions.ScrollBy].action!!(0f, scroll.size.height * 0.7f)
            turn(500)
        }
    }

    fun canTap(text: String): Boolean = generateSequence(find(text, true)) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }?.let { it.config.getOrNull(SemanticsProperties.Disabled) == null } == true

    /** Whether the whole of what can be tapped under these words is on the screen, with no part of it cut off. */
    fun whole(text: String): Boolean = generateSequence(find(text, true)) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null }?.let { node ->
        node.boundsInWindow.height >= node.size.height - 1 && node.boundsInWindow.bottom <= activity.window.decorView.height
    } == true

    /** What else TalkBack offers for the things on screen. */
    fun actions(): List<String> = nodes().flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }.map { it.label }

    fun tapAction(label: String) {
        until("“$label” is offered") { label in actions() }
        nodes().flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }.last { it.label == label }.action()
        turn(250)
    }

    /** Writes into the last field on screen, or the one with this label. */
    fun type(text: String, into: String? = null) {
        fun field(): SemanticsNode? {
            val fields = nodes().filter { it.config.getOrNull(SemanticsActions.SetText)?.action != null }
            if (into == null) return fields.lastOrNull()
            // The field closest to its label, since several share the same sheet.
            return (0..4).firstNotNullOfOrNull { up -> fields.firstOrNull { field -> generateSequence(field) { it.parent }.elementAtOrNull(up)?.let { near -> (listOf(near) + near.children).any { into in said(it).joinToString() } } == true } }
        }
        until("a field${into?.let { " for $it" }.orEmpty()}") { field() != null }
        field()!!.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
        turn(100)
        field()!!.config[SemanticsActions.SetText].action!!(AnnotatedString(text))
        turn(250)
    }

    /** Selects everything in the last field and copies it, or pastes into it, with the keys for that. */
    fun copyAll() = press(android.view.KeyEvent.KEYCODE_COPY) { it.config[SemanticsActions.SetSelection].action!!(0, it.config[SemanticsProperties.EditableText].length, false) }
    fun paste() = press(android.view.KeyEvent.KEYCODE_PASTE) {}

    private fun press(code: Int, first: (SemanticsNode) -> Unit) {
        fun field() = nodes().lastOrNull { it.config.getOrNull(SemanticsActions.SetText)?.action != null }
        until("editable composer") { field() != null }
        field()!!.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
        turn(200)
        until("focused composer") { field()?.config?.getOrNull(SemanticsProperties.Focused) == true }
        first(field()!!)
        turn(100)
        for (action in 0..1) activity.dispatchKeyEvent(android.view.KeyEvent(action, code))
        turn(300)
    }

    fun clip(next: android.content.ClipData) = activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(next)
    fun clip() = activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip

    /** Lets a computer say something about itself that the test server never would. */
    fun <T> pretend(host: EnvironmentConnection, field: String, change: (T) -> T) {
        @Suppress("UNCHECKED_CAST")
        val flow = EnvironmentConnection::class.java.getDeclaredField(field).apply { isAccessible = true }.get(host) as MutableStateFlow<T>
        flow.value = change(flow.value)
        turn(300)
    }

    /** The app leaves the front and comes back. */
    fun away() {
        val lifecycle = androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle as androidx.lifecycle.LifecycleRegistry
        lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_RESUME); turn(100)
        lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_STOP); turn(200)
        lifecycle.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_START); turn(200)
    }

    /** The screen goes off, [meanwhile] happens, and it goes on again. */
    fun sleep(meanwhile: () -> Unit) {
        recomposer.pauseCompositionFrameClock()
        controller.pause().stop()
        meanwhile()
        controller.restart().start().resume()
        recomposer.resumeCompositionFrameClock()
        turn(200)
    }

    fun closeSheets() {
        while (sheets.open) { activity.onBackPressedDispatcher.onBackPressed(); turn(700) }
    }

    private fun picture(): Bitmap {
        val root = activity.window.decorView
        return Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
    }

    /** Whether a good part of the screen, a hundred points or more, has just this color. */
    fun shows(rgb: Int): Boolean = picture().let { seen -> IntArray(seen.width * seen.height).also { seen.getPixels(it, 0, seen.width, 0, 0, seen.width, seen.height) } }.count { it and 0xFFFFFF == rgb } >= 100

    fun shot(name: String) = shot(name, expectContent = false)

    fun shot(name: String, expectContent: Boolean) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        val picture = picture()
        try {
            if (expectContent) {
                check(words().isNotEmpty()) { "No text or controls on $name" }
                val background = picture.getPixel(0, 0)
                check((picture.height - 1 downTo 0 step 12).any { y ->
                    (0 until picture.width step 12).any { x -> picture.getPixel(x, y) != background }
                }) { "The screenshot of $name only contains the background" }
            }
            File(folder, "$name.png").outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 90, it)) }
        } finally {
            picture.recycle()
        }
    }

    fun end() {
        recomposer.cancel()
        ui.cancel()
        controller.pause().stop().destroy()
        scope.cancel()
        uiError?.let { throw AssertionError("The test window stopped rendering", it) }
    }

    companion object {
        val url: String? = System.getenv("VITA_TEST_URL")
        private val Records = System.getenv("VITA_PICTURES") != null
        val codes = System.getenv("VITA_TEST_CODES").orEmpty().split(',').filter { it.isNotBlank() }.toMutableList()
        val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
}

/** Takes the place of the phone's key store, which the JVM does not have, so that saving works as it does there. */
private object PhoneKeys : Provider("AndroidKeyStore", 1.0, "for tests") {
    init { put("KeyStore.AndroidKeyStore", Keys::class.java.name) }

    class Keys : KeyStoreSpi() {
        override fun engineGetKey(alias: String?, password: CharArray?): Key = secret
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineGetCertificateChain(alias: String?): Array<Certificate> = emptyArray()
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date = Date(0)
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineContainsAlias(alias: String?) = true
        override fun engineSize() = 1
        override fun engineIsKeyEntry(alias: String?) = true
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    }

    private val secret = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
}

/** Each scenario owns its [Stage], frame clock, and recomposer. */
@RunWith(ServerOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class StageTest {
    protected lateinit var stage: Stage
    protected lateinit var host: EnvironmentConnection
    protected val projects = ArrayList<String>()
    protected val folders = ArrayList<File>()
    private val worktrees = ArrayList<TestWorktree>()

    // Only directories made locally go into folders. T3 owns its worktrees, including their Git registration.
    protected fun worktree(project: String, thread: String, root: File, child: String = ""): File {
        check(project in projects && thread in stage.made)
        check(folders.any { root.canonicalFile.toPath().startsWith(it.canonicalFile.toPath()) })
        val checkout = checkNotNull(host.shell.value.threads[thread])
        check(checkout.projectId == project)
        val path = File(checkNotNull(checkout.worktreePath))
        val owned = TestWorktree(thread, root, path, child)
        owned.verify()
        worktrees += owned
        return path
    }

    @Before fun begin() {
        assumeTrue(Stage.url != null)
        stage = Stage()
        host = stage.connect()
    }

    @OptIn(ExperimentalPathApi::class)
    @After fun end() {
        if (!::stage.isInitialized) return
        try {
            if (::host.isInitialized) stage.clean(host, projects, worktrees)
        } finally {
            stage.end()
            // Clones can contain symlinks. Delete the links themselves, never their targets.
            folders.forEach { it.toPath().deleteRecursively() }
        }
    }
}

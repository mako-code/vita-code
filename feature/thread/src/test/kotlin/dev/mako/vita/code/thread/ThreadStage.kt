package dev.mako.vita.code.thread

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import coil3.SingletonImageLoader
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadReadError
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.media
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.MediaHost
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.motion.Below
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.resolveViewedImageAsset
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.time.Duration
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog

/** Counts the computers of all stages in this process. What the app keeps by the name of a computer is then never another test's. */
private val Computers = AtomicInteger()

/** What the next computer that [ThreadStage.begin] makes is called. */
internal val nextComputer: String get() = "mac${Computers.get() + 1}"

/** A whole conversation on the JVM, drawn from a state that the test writes. No computer is asked for anything. */
internal class ThreadStage(private val dark: Boolean = true, private val font: Float = 1f) : Navigator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    private val controller = run {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().windowFocusChanged(true).also {
            // Endless animations ask for the next frame at once. Without a clock of its own that never ends.
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        }
    }
    private val activity = controller.get()
    // Robolectric resets the main looper between tests. A process-wide recomposer can still
    // be waiting for a frame on the old looper. Drive and dispose each window on its own.
    private val clock = BroadcastFrameClock()
    private val ui = CoroutineScope(Dispatchers.Main + clock)
    private val recomposer = Recomposer(ui.coroutineContext)
    private var frameNanos = 0L
    val root: View get() = activity.window.decorView
    val graph = Security.addProvider(PhoneKeys).let { Graph(activity, scope) }.also { Language.start(activity, it.prefs) }
    lateinit var host: ThreadHost
        private set
    private var shown by mutableStateOf<ThreadHost?>(null)
    private var sheets by mutableStateOf(SheetStack())

    /** What draws the wave and the like under the window, if the test has one. */
    var below by mutableStateOf<Below?>(null)

    /** From right to left. */
    var mirrored by mutableStateOf(false)
    lateinit var colors: VitaColors
        private set
    val opened = ArrayList<Route>()
    val toasts = ArrayList<String>()

    override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
    override fun back() { over = null }
    /** A page over the conversation, which stays beneath it. */
    var over by mutableStateOf<(@Composable () -> Unit)?>(null)
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
    override fun toast(message: String, action: String?, onAction: () -> Unit) { toasts += message }

    init {
        activity.actionBar?.hide()
        ui.launch { recomposer.runRecomposeAndApplyChanges() }
        activity.setContent(recomposer) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalBelow provides below, LocalGraph provides graph, LocalNavigator provides this, LocalDensity provides Density(density.density, font), LocalLayoutDirection provides if (mirrored) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                VitaTheme(dark) {
                    colors = Vita.colors
                    MediaHost(Modifier.background(Vita.colors.ground)) {
                        key(shown) {
                            shown?.let {
                                SheetHost(sheets) {
                                    Barred { Conversation(it, Route.Thread(it.environmentId, "t")) }
                                    over?.let { page -> Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { page() } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Whether the conversation stands in the app's own bar. What sits on the edge of the bar needs it. Say so before [show]. */
    var bar = false

    /** What lies over the conversation in the bar's own stage. */
    lateinit var pages: dev.mako.vita.code.ui.motion.Stage<Unit>
        private set

    @Composable
    private fun Barred(content: @Composable () -> Unit) {
        if (!bar) return content()
        val pages = dev.mako.vita.code.ui.motion.rememberStage<Unit>().also { pages = it }
        dev.mako.vita.code.ui.dock.DockHost(pages) { dev.mako.vita.code.ui.motion.StageHost(pages, root = { Box(Modifier.fillMaxSize()) { content() } }) { } }
    }

    /** Opens a conversation of a computer of its own, so that nothing is left of the one before. */
    fun show(shell: Shell, state: ThreadState) {
        begin(shell, state, ThreadPhase.Live)
        turn(1_200)
    }

    /** The same up to the moment it opens. */
    fun begin(shell: Shell, state: ThreadState, phase: ThreadPhase, computerId: String = "mac${Computers.incrementAndGet()}") {
        fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
        val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
        val http = OkHttpClient()
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        files = null
        // The socket is supplied by PlayedLine. Its fixture URLs already point at
        // local files, so the route must not prepend a network address to them.
        val route = SavedRoute("stage")
        val computer = SavedEnvironment(computerId, "Tower Mac", routes = listOf(route))
        val connection = make.newInstance(computer, http, http, SoftwareDpopKey.generate(), ClientIdentity("Vita stage", "0.0.1", false), graph.connect, yes, part("cache"), scope, saved) as EnvironmentConnection
        @Suppress("UNCHECKED_CAST")
        (part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>).value = listOf(connection)
        set(connection, "_shell", shell)
        // A live subscription follows the selected route. Without one it correctly
        // treats even a fully built conversation as an offline copy.
        set(connection, "_route", route)
        set(connection, "_link", Link.Online)
        set(connection, "_scopes", Scope.entries.mapTo(HashSet()) { it.wire })
        enter(connection, state, phase)
    }

    /** Return from Home with the same pairing, including its in-memory copy of the conversation. */
    fun reopen() {
        shown = null
        turn(80)
        enter(host.connection, ThreadState(), ThreadPhase.Opening)
    }

    private fun enter(connection: EnvironmentConnection, state: ThreadState, phase: ThreadPhase) {
        val session = ThreadSession(connection, "t", ThreadCache.of(activity))
        set(session, "_state", state)
        set(session, "_phase", phase)
        // ThreadScreen creates the host with rememberCoroutineScope. UI state and delays
        // such as batching thread title requests belong on the same looper as the reader.
        host = ThreadHost(session, graph, this, ui, activity.window.decorView)
        sheets = SheetStack()
        shown = host
    }

    /** What the computer's list says from now on. */
    fun set(shell: Shell) = set(host.connection, "_shell", shell)

    fun serverConfig(config: ServerConfig) = set(host.connection, "_config", config)
    fun permissions(scopes: Set<String>) = set(host.connection, "_scopes", scopes)

    fun failSync(error: ThreadReadError? = ThreadReadError.Sync) = set(host.session, "_error", error)

    fun phase(next: ThreadPhase) = set(host.session, "_phase", next)

    fun link(next: Link) = set(host.connection, "_link", next)

    fun state(next: ThreadState, wait: Long = 700) = set(host.session, "_state", next).also { if (wait > 0) turn(wait) }

    private fun set(owner: Any, field: String, value: Any?) {
        @Suppress("UNCHECKED_CAST")
        (owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as MutableStateFlow<Any?>).value = value
    }

    /** Lets a picture of the computer be [file]. */
    fun mint(path: String, file: File) {
        val found = resolveViewedImageAsset(path, host.threadId, host.cwd)!!
        mint(AssetRef.media(host.environmentId, found.threadId, found.path), AssetUrl("file://${file.absolutePath}", Long.MAX_VALUE, "1"))
    }

    private var files: PlayedLine? = null

    /** Fill the same cache as a real assets.createUrl reply, including the pairing and chat revision. */
    fun mint(ref: AssetRef, url: AssetUrl) {
        val line = files ?: PlayedLine(host.connection).also { files = it }
        line.assets[ref.resource] = buildJsonObject {
            put("relativeUrl", url.url)
            put("expiresAt", url.expiresAtMs)
            put("fileRevision", url.revision)
            url.size?.let { size ->
                putJsonObject("imageDimensions") { put("width", size.width); put("height", size.height) }
            }
        }
        val issued = runBlocking { withTimeout(3_000) { graph.assets.url(ref, renew = true) } }
        check(issued.url == url.url) { "The fixture URL was rewritten while signing" }
    }

    /** Lets the screen go on until it says [words]. What it shows is worked out on other threads, which can be slow. */
    fun sees(words: String) = sees { it == words }

    fun sees(matching: (String) -> Boolean): Boolean = waitFor { words().any(matching) }

    fun waitFor(ready: () -> Boolean): Boolean {
        val end = System.nanoTime() + 15_000_000_000L
        while (!ready()) {
            if (System.nanoTime() > end) return false
            turn(30)
        }
        return true
    }

    /** Android time drives Compose. Give background work time to run without sleeping through animations. Without [others] none is given, for what only the main thread does. */
    fun turn(ms: Long, others: Boolean = true) {
        val frames = ((ms + 15) / 16).coerceAtLeast(1).toInt()
        repeat(frames) { i ->
            render(16)
            if (others && i % 3 == 0) Thread.sleep(4)
        }
    }

    /** Exactly one picture, a hundred and twentieth of a second later. Without [others] no time is left for work on other threads, for what only the frame clock moves. */
    fun frame(others: Boolean = true) {
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(8))
        render(8)
        if (others) Thread.sleep(3)
    }

    private fun render(ms: Long) {
        Snapshot.sendApplyNotifications()
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(ms))
        frameNanos += ms * 1_000_000L
        clock.sendFrame(frameNanos)
        main.idle()
        roots().forEach { it.measureAndLayoutForTest() }
    }

    /** The same words can also occur in the conversation or the message field. */
    fun placesInPane(title: String, text: String): List<Rect> = nodes().filter { node ->
        node.layoutInfo.isPlaced && text in said(node) && node.inPane(title)
    }.map { it.boundsInRoot }

    fun placeInPane(title: String, text: String): Rect = placesInPane(title, text).single()

    private fun SemanticsNode.inPane(title: String) =
        generateSequence(this) { it.parent }.any { it.config.getOrNull(SemanticsProperties.PaneTitle) == title }

    fun typeInFocusedField(text: String) {
        val field = nodes().single { it.config.getOrNull(SemanticsProperties.Focused) == true && SemanticsActions.SetText in it.config }
        check(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
    }

    /** The text node can span several screens. Check the actual glyph within the clipped viewport. */
    fun visibleWord(word: String) = nodes().any { node ->
        if (!node.layoutInfo.isPlaced || said(node).none { word in it }) return@any false
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.any { layout ->
            val start = layout.layoutInput.text.text.indexOf(word)
            start >= 0 && node.boundsInRoot.contains(node.positionInRoot + layout.getBoundingBox(start).center)
        }
    }

    /** Where everything that says [text] stands now. */
    fun places(text: String): List<Rect> = nodes().filter { it.layoutInfo.isPlaced && text in said(it) }.map { it.boundsInRoot }

    /** Read the semantics tree once for all labels in a screenshot, keeping label and node order. */
    fun wordPlaces(names: List<String>): List<Rect> {
        val placed = names.associateWith { mutableListOf<Rect>() }
        for (node in nodes()) if (node.layoutInfo.isPlaced) {
            for (name in said(node).distinct()) placed[name]?.add(node.boundsInRoot)
        }
        return placed.values.flatten().filter { it.width > 0 && it.height > 0 }
    }

    fun seen(scale: Float = 1f): Bitmap {
        val root = activity.window.decorView
        return Bitmap.createBitmap((root.width * scale).toInt(), (root.height * scale).toInt(), Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it).apply { scale(scale, scale) }) }
    }

    /** The points of one part of [seen]. Nothing else is drawn, which is much of the time of a test that looks at every picture. Nor is what lies in [unread], a part of the window that the test never looks at. */
    fun pixels(left: Int, top: Int, wide: Int, high: Int, unread: android.graphics.Rect? = null): IntArray {
        val points = IntArray(wide * high)
        if (points.isEmpty()) return points
        val part = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888)
        activity.window.decorView.draw(Canvas(part).apply { translate(-left.toFloat(), -top.toFloat()); if (unread != null) clipOutRect(unread) })
        part.getPixels(points, 0, wide, 0, 0, wide, high)
        part.recycle()
        return points
    }

    private val strip = ArrayList<Bitmap>()

    /** Lets [frames] pass. Every third is kept for a sheet called [name], if somebody wants to look. */
    fun film(name: String, frames: Int = 60, each: Int = 3, during: (Int) -> Unit = {}) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File)
        repeat(frames) {
            frame()
            during(it)
            if (folder != null && it % each == 0) strip += seen(0.36f)
        }
        if (folder == null) return
        folder.mkdirs()
        val wide = strip[0].width + 6
        val high = strip[0].height + 6
        val sheet = Bitmap.createBitmap(wide * 8, high * ((strip.size + 7) / 8), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        strip.forEachIndexed { at, one -> canvas.drawBitmap(one, (at % 8) * wide.toFloat(), (at / 8) * high.toFloat(), null) }
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
        strip.clear()
    }

    /** The page and any platform dialogs it opened. */
    private fun windows(): List<View> = listOf(activity.window.decorView) + ShadowDialog.getShownDialogs().filter { it.isShowing }.mapNotNull { it.window?.decorView }

    private fun roots(): List<RootForTest> = windows().flatMap { roots(it) }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }

    fun announcements() = nodes().filter { SemanticsProperties.LiveRegion in it.config }
        .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    private fun said(node: SemanticsNode): List<String> = with(node.config) { getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    /** What a screen reader is told about the thing that says [text]: its words, its state and what a touch does. */
    fun told(text: String): Triple<List<String>, String?, String?> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.last { node -> node.layoutInfo.isPlaced && text in said(node) }
        .let { Triple(said(it), it.config.getOrNull(SemanticsProperties.StateDescription), it.config.getOrNull(SemanticsActions.OnClick)?.label) }

    fun words(): List<String> = nodes().flatMap(::said).filter { it.isNotBlank() }

    /** Taps the last thing with these words, or whatever around it can be tapped. */
    fun tap(text: String, long: Boolean = false, wait: Long = 900, pane: String? = null) {
        val act = if (long) SemanticsActions.OnLongClick else SemanticsActions.OnClick
        val node = nodes().filter { text in said(it) && (pane == null || it.inPane(pane)) }.asReversed().firstNotNullOfOrNull { found -> generateSequence(found) { it.parent }.firstOrNull { it.config.getOrNull(act)?.action != null } } ?: error("Nothing to tap says “$text”: ${words()}")
        node.config[act].action!!()
        if (wait > 0) turn(wait)
    }

    private var pressed = 0L

    fun finger(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) pressed = now
        MotionEvent.obtain(pressed, now, action, x, y, 0).let { root.dispatchTouchEvent(it); it.recycle() }
    }

    fun goBack(wait: Long = 900) {
        val above = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }
        @Suppress("DEPRECATION")
        if (above != null) above.onBackPressed() else activity.onBackPressedDispatcher.onBackPressed()
        if (wait > 0) turn(wait)
    }

    /** Moves the conversation, or the page over it, as a screen reader would. */
    fun scroll(by: Float, inside: String? = null) {
        val candidates = when {
            inside != null -> generateSequence(nodes().last { it.layoutInfo.isPlaced && inside in said(it) }) { it.parent }
            over == null -> nodes().asSequence()
            else -> nodes().asReversed().asSequence()
        }
        val list = candidates.first { SemanticsActions.ScrollBy in it.config && SemanticsProperties.VerticalScrollAxisRange in it.config }
        check(list.config[SemanticsActions.ScrollBy].action!!(0f, by))
        turn(900)
    }

    fun shot(name: String) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        val root = activity.window.decorView
        // A picture that fades in goes on only while it is drawn.
        repeat(5) { windows().forEach { it.draw(Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))) }; turn(60) }
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        windows().forEach { it.draw(Canvas(picture)) }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** The user goes to another app, and comes back. */
    fun leave() { controller.pause().stop(); turn(50) }
    fun comeBack() { controller.start().resume() }

    fun end() {
        recomposer.cancel()
        ui.cancel()
        controller.pause().stop().destroy()
        scope.cancel()
        letGo()
    }

    /**
     * What belongs to a conversation is closed on the main thread once its scope has come to an end, and parts of that end on other threads.
     * Robolectric throws away what still waits there after a test, and the next one in this process would meet players and pages of this one.
     */
    private fun letGo() {
        val main = shadowOf(Looper.getMainLooper())
        val job = ui.coroutineContext.job
        val end = System.nanoTime() + 2_000_000_000L
        main.idle()
        while (!job.isCompleted && System.nanoTime() < end) { Thread.sleep(1); main.idle() }
        main.idle()
        // It is made with the application of the first test that shows a picture, whose files are gone with that test.
        SingletonImageLoader.reset()
    }
}

/** Takes the place of the phone's key store, which the JVM does not have. */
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

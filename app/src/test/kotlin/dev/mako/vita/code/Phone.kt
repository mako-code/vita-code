package dev.mako.vita.code

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.BackEventCompat
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.first.film.FilmPrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.withTestWindows
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.SoftwareDpopKey
import java.io.File
import java.net.InetAddress
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLog

/** The whole app on the JVM, from its manifest on. What is on screen is found and touched by its words, as TalkBack would. */
class Phone(link: String? = null, /** Nobody has been through the first start yet. */ fresh: Boolean = false, /** The first start begins with its film. */ film: Boolean = false) : AutoCloseable {
    init {
        // First of all: the app needs it as soon as it starts, and it starts with the next line.
        PhoneKeys.install()
        if (!fresh) (RuntimeEnvironment.getApplication() as VitaApp).graph.prefs.let { it[FirstPrefs.step] = Step.Done; it[FirstPrefs.tourGone] = true }
        if (!film) (RuntimeEnvironment.getApplication() as VitaApp).graph.prefs[FilmPrefs.seen] = true
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    val app = RuntimeEnvironment.getApplication() as VitaApp
    val graph get() = app.graph
    private var ended = false
    private var controller: ActivityController<MainActivity> = Robolectric.buildActivity(MainActivity::class.java, link?.let(::view) ?: Intent(Intent.ACTION_MAIN)).setup()
    val activity: MainActivity get() = controller.get()

    // The test application does not run the process lifecycle startup provider.
    init { app.watch.inFront = true }

    fun view(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link), app, MainActivity::class.java)
    fun follow(link: String, wait: Long = 300) = receive(view(link), wait)
    fun receive(intent: Intent, wait: Long = 300) = controller.newIntent(intent).let { if (wait > 0) turn(wait) }
    fun leave() = controller.pause().stop().let { app.watch.inFront = false; turn(1_200) }
    /** With an [intent] something outside brings the app back, which Android hands over only once the screen has started. */
    fun come(intent: Intent? = null) = controller.restart().start().also { if (intent != null) it.newIntent(intent) }.resume().let { app.watch.inFront = true; turn(300) }

    /** How often the app has had its screen made anew. A test that does not [expect][remakes] that ends there, with what had failed. */
    var remade = 0
        private set
    var remakes = false

    /**
     * Android measures what Compose shows as it draws a picture, before anything else goes on. Robolectric comes as far as drawing and
     * leaves that out. Measured only later, a list that is on its way scrolls by where its lines were before.
     */
    private val draws = ViewTreeObserver.OnPreDrawListener { views().forEach { it.measureAndLayoutForTest() }; true }
    private var drawn: View? = null

    /** Lets the main thread go on for [ms]. An app that asks for its screen anew gets it from Robolectric with all it has kept, as from Android. Only the window gets its focus too early there. */
    fun idle(ms: Long) {
        activity.window.decorView.let { if (it !== drawn) { drawn = it; it.viewTreeObserver.addOnPreDrawListener(draws) } }
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        } catch (early: NullPointerException) {
            if (early.stackTrace.none { it.className == ActivityController::class.java.name && it.methodName == "recreate" }) throw early
            remade++
            if (!remakes) {
                // A second recreate can report the destruction of the first window. Preserve
                // the error which initiated recovery, before that lifecycle diagnostic.
                val failures = ShadowLog.getLogsForTag("Vita").mapNotNull { it.throwable }
                val cause = failures.lastOrNull { it.stackTrace.firstOrNull()?.methodName != "madeAnew" }
                    ?: failures.lastOrNull() ?: early
                throw AssertionError("The app has had its screen made anew", cause)
            }
        }
    }

    /** The app is started again, and nothing was kept. */
    fun recreate() {
        runCatching { hide() }
        runCatching { controller.destroy() }
        controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        turn(300)
    }

    /** What Android does with an app that was away for long: it ends it, and starts it again with what it had kept. */
    fun kill() {
        val kept = android.os.Bundle()
        hide()
        controller.saveInstanceState(kept).destroy()
        controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).create(kept).start().restoreInstanceState(kept).resume().visible()
        turn(300)
    }

    /** Turns, folds or divides the screen: from now on the window is as [qualifiers] say. */
    fun fold(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller.configurationChange()
        // Compose listens through the application, which hears of it from Android and from nobody here.
        app.onConfigurationChanged(activity.resources.configuration)
        turn(100)
    }

    /** What Android does when somebody changes the size or the weight of all text: a screen that takes care of it is told, any other is made anew. */
    fun text(scale: Float = 1f, heavier: Int = 0) {
        val next = android.content.res.Configuration(activity.resources.configuration).apply { fontScale = scale; fontWeightAdjustment = heavier }
        controller.configurationChange(next)
        activity.window.decorView.dispatchConfigurationChanged(next)
        app.onConfigurationChanged(next)
        turn(600)
    }

    /** Advance app time. Wait explicitly for asynchronous disk and network work with [until]. */
    fun turn(ms: Long = 32) = advance(ms, realTime = false)

    /** Also wait for wall-clock time when the behavior under test depends on a real deadline. */
    fun elapsed(ms: Long) = advance(ms, realTime = true)

    private fun advance(ms: Long, realTime: Boolean) {
        val end = if (realTime) System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms) else 0L
        var pictures = 0L
        do {
            Snapshot.sendApplyNotifications()
            idle(16)
            views().forEach { it.measureAndLayoutForTest() }
            // Let background dispatchers publish changes without pacing every simulated animation.
            if (realTime || pictures % 3 == 0L) Thread.sleep(4)
            pictures++
        } while (pictures * 16 < ms || realTime && System.nanoTime() < end)
    }

    fun until(what: String, ms: Long = 25_000, ready: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms)
        while (!ready()) {
            if (System.nanoTime() > end) throw AssertionError("Never happened: $what\nOn screen: ${words()}")
            turn()
        }
    }

    fun <T> wait(work: suspend () -> T): T {
        val job = CoroutineScope(Dispatchers.Default).async { runCatching { work() } }
        until("an answer") { job.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return job.getCompleted().getOrThrow()
    }

    internal fun views(): List<RootForTest> = buildList {
        fun visit(view: View) {
            if (view is RootForTest) add(view)
            if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
        }
        visit(activity.window.decorView)
    }

    private fun nodes(): List<SemanticsNode> = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }

    private fun said(node: SemanticsNode): List<String> = with(node.config) {
        getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(getOrNull(SemanticsProperties.EditableText)?.text)
    }

    fun words(): List<String> = nodes().flatMap(::said).filter { it.isNotBlank() }
    fun leftOf(text: String) = nodes().last { text in said(it) }.boundsInRoot.left / activity.resources.displayMetrics.density
    fun sees(text: String): Boolean = words().any { text in it }

    /** What TalkBack finds: nothing that is covered, cleared or not laid out. */
    fun spoken(): List<String> = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.filter { it.layoutInfo.isPlaced }.flatMap(::said).filter { it.isNotBlank() }
    fun hears(text: String): Boolean = spoken().any { text in it }

    /** The back gesture from the left edge, held after [progress] of its way. */
    fun holdBack(progress: Float) = activity.onBackPressedDispatcher.run {
        dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT))
        turn(50)
        dispatchOnBackProgressed(BackEventCompat(300f, 900f, progress, BackEventCompat.EDGE_LEFT))
        turn(100)
    }

    fun cancelBack() = activity.onBackPressedDispatcher.dispatchOnBackCancelled().let { turn(500) }

    /** The capsule that opens the places. There is none beside a rail or in a chat. */
    private fun capsule(): SemanticsNode? = nodes().lastOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.label == activity.getString(dev.mako.vita.code.core.R.string.core_show_places) }

    /** Whether the place with this name is the one shown. */
    fun on(place: String): Boolean = capsule()?.let { place in said(it) } ?: nodes().any { node -> node.config.getOrNull(SemanticsProperties.Selected) == true && (listOf(node) + node.children).any { place in said(it) } }

    /** Opens the places in the bar. */
    fun places(wait: Long = 600) {
        until("the capsule") { capsule() != null }
        capsule()!!.config[SemanticsActions.OnClick].action!!()
        turn(wait)
    }

    /** The sample has its own bar above the paired workspace, which stays composed below it. */
    fun samplePlaces() {
        val label = activity.getString(dev.mako.vita.code.core.R.string.core_show_places)
        val bar = nodes().first { node ->
            node.config.getOrNull(SemanticsActions.OnClick)?.label == label && node.boundsInRoot.height > 0f
        }
        Hand(this).tap(bar.boundsInRoot.center)
        turn(700)
    }

    /** What TalkBack says after the name of [control]. */
    fun valueOf(control: String): String? = nodes().filter { control in said(it) }.reversed()
        .firstNotNullOf { found -> generateSequence(found) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null } }.config.getOrNull(SemanticsProperties.StateDescription)

    /** Goes to a place, or to the settings, through the bar. */
    fun go(place: String) {
        places()
        tap(place, wait = 600)
    }

    fun tap(text: String, wait: Long = 300) {
        fun target(): SemanticsNode? = nodes().filter { node -> said(node).any { it == text } }.reversed().firstNotNullOfOrNull { found ->
            generateSequence(found) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action != null && it.config.getOrNull(SemanticsProperties.Disabled) == null }
        }
        until("“$text” can be tapped") { target() != null }
        target()!!.config[SemanticsActions.OnClick].action!!()
        if (wait > 0) turn(wait)
    }

    /** Rests a finger on what says [text], which opens its menu. */
    fun hold(text: String) {
        fun target(): SemanticsNode? = nodes().filter { node -> said(node).any { it == text } }.reversed().firstNotNullOfOrNull { found ->
            generateSequence(found) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnLongClick)?.action != null }
        }
        until("“$text” can be held") { target() != null }
        target()!!.config[SemanticsActions.OnLongClick].action!!()
        turn(300)
    }

    fun type(text: String) {
        fun field() = nodes().lastOrNull { it.config.getOrNull(SemanticsActions.SetText)?.action != null }
        until("a field") { field() != null }
        field()!!.config[SemanticsActions.SetText].action!!(AnnotatedString(text))
        turn(200)
    }

    /** A key with Ctrl, as a keyboard sends it. Answers whether the app took it. */
    fun ctrl(code: Int, shift: Boolean = false): Boolean {
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        val taken = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { activity.dispatchKeyEvent(KeyEvent(0, 0, it, code, 0, meta)) }.first()
        turn(300)
        return taken
    }

    fun back(wait: Long = 500) = activity.onBackPressedDispatcher.onBackPressed().let { if (wait > 0) turn(wait) }

    fun shot(name: String) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** Pauses and stops only what still runs. A second pause fails on a screen that is gone, and miscounts the screens of the process. */
    private fun hide() {
        val lifecycle = activity.lifecycle
        try {
            if (lifecycle.currentState == Lifecycle.State.RESUMED) controller.pause()
        } finally {
            if (lifecycle.currentState == Lifecycle.State.STARTED) controller.stop()
        }
    }

    override fun close() = end()

    /** Ends the screen and everything the app still does. Every step runs, whatever failed before it, and a second call does nothing. */
    fun end() {
        if (ended) return
        ended = true
        val failures = ArrayList<Throwable>()
        fun step(work: () -> Unit) { try { work() } catch (failure: Throwable) { failures += failure } }
        step(::hide)
        step { if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) controller.destroy() }
        // Robolectric reuses the process. End the jobs of this install before creating another.
        step { app.endWork() }
        failures.firstOrNull()?.let { first ->
            failures.drop(1).filter { it !== first }.forEach(first::addSuppressed)
            throw first
        }
    }

    companion object {
        private val url: String? = System.getenv("VITA_TEST_URL")
        private val codes = System.getenv("VITA_TEST_CODES").orEmpty().split(',').filter { it.isNotBlank() }.toMutableList()

        fun needsServer() = assumeTrue(url != null && codes.isNotEmpty())

        /** What the test server shows for a phone to scan. */
        fun pairingLink() = "$url/pair#token=${codes.removeAt(0)}"
        val address get() = url!!.substringAfter("//")
    }
}

/** Pairs through the screens, the way a followed link does. */
fun Phone.pair(link: String = Phone.pairingLink()): EnvironmentConnection {
    follow("vitacode://connections?pairingUrl=${Uri.encode(link)}")
    until("the page with the address") { sees(Phone.address) || sees("Connect your computer") }
    tap("Connect")
    until("a computer", 40_000) { graph.environments.connections.value.orEmpty().any { it.link.value == Link.Online && it.shell.value.live && it.config.value != null } }
    return graph.environments.connections.value!!.first()
}

/** Adds a computer that only the test plays, as if it had been paired. */
fun Phone.join(mac: StandInMac, vararg others: SavedRoute, /** Another address of it, whose name leads to this computer as well. */ at: String = mac.url): EnvironmentConnection {
    fun part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments)
    val make = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
    val http = OkHttpClient.Builder().dns { name -> if (name.endsWith(".local") || name.endsWith(".ts.net")) listOf(InetAddress.getLoopbackAddress()) else Dns.SYSTEM.lookup(name) }.connectTimeout(3, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    val yes: () -> Boolean = { true }
    val saved: () -> Unit = {}
    until("the saved computers are read") { graph.environments.connections.value != null }
    val host = make.newInstance(
        SavedEnvironment(mac.id, StandInMac.Label, listOf(SavedRoute.paired(at.toHttpUrl(), Credential.Bearer("stand-in"))) + others), http,
        http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build(), SoftwareDpopKey.generate(), ClientIdentity("Vita test", "0.0.1", false), graph.connect, yes, part("cache"), app.scope, saved,
    ) as EnvironmentConnection
    @Suppress("UNCHECKED_CAST")
    val all = part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>
    // A write can have put it among the saved ones just before the app was ended. The app itself never lists a computer twice.
    all.value = all.value.orEmpty().filter { old -> (old.id != host.id).also { other -> if (!other) old.stop() } } + host
    host.start()
    until("connected") { host.link.value == Link.Online && host.config.value != null && host.shell.value.live && host.scopes.value != null }
    return host
}

/** For tests that own the entire application. Cancel delayed writes before Robolectric deletes its files. */
internal fun withTestPhone(test: Phone.() -> Unit) = withTestWindows {
    // A failure of the test stays the one reported. One at the end is added to it.
    Phone().use { it.test() }
}

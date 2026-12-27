package dev.mako.vita.code.settings

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AccountState
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.strand.ComputerShape
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer

/** Leads nowhere, and remembers where it was asked to. */
internal object Nowhere : Navigator {
    val opened = ArrayList<Route>()
    var sheets = 0
    var backs = 0
    val said = ArrayList<String>()

    /** What was raised last, which a page draws over itself. */
    var raised by mutableStateOf<(@Composable (close: () -> Unit) -> Unit)?>(null)
    override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
    override fun back() { backs++ }
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) { sheets++; raised = content }
    override fun toast(message: String, action: String?, onAction: () -> Unit) { said += message }
}

/** What coroutines say of their threads when none of them works and nothing waits for one. */
private val Resting = Regex("""\{CPU = 0, blocking = 0, .*global CPU queue size = 0, global blocking queue size = 0, .*blocking tasks = 0, CPUs acquired = 0\}""")

/** Nothing is worked out beside the main thread. When coroutines say it in other words one day, this is never so, and pages take their full time. */
private fun workersRest() = Resting.containsMatchIn(Dispatchers.Default.asExecutor().toString())

/** A page with made-up computers behind it, on a clock the test turns. */
internal class StrandPage(dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, prepare: Graph.() -> Unit = {}, /** Animations are off. */ still: Boolean = false, content: @Composable () -> Unit) {
    private val controller = run {
        SoftKeyStore.install()
        if (still) Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // What an earlier page has seen is not known to this one.
        File(RuntimeEnvironment.getApplication().filesDir, "limits.json").delete()
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    val root get() = controller.get().window.decorView
    private val menus = Menus()

    /** What a touch would offer now. The menu itself is drawn by the app, not here. */
    val menu: Menu? get() = Menus::class.java.declaredMethods.first { it.name.startsWith("getShown") }.apply { isAccessible = true }.invoke(menus)?.let { open -> open.javaClass.declaredFields.first { it.type == Menu::class.java }.apply { isAccessible = true }.get(open) as Menu }
    val graph = Graph(controller.get(), CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }))

    // Android's own clock forgets to go on after a quiet moment here, so the pages follow this one.
    private val clock = BroadcastFrameClock()

    /** Nobody waits for another frame. */
    val rests get() = !clock.hasAwaiters
    private var nanos = 0L

    /** Pictures and films keep the pace they were always taken at. */
    private val recording = System.getenv("VITA_PICTURES") != null
    private val pace = object : MotionDurationScale { override val scaleFactor = if (still) 0f else 1f }
    private val scope = CoroutineScope(Dispatchers.Main + clock + pace)
    private val recomposer = Recomposer(scope.coroutineContext)

    init {
        controller.get().actionBar?.hide()
        Nowhere.raised = null
        try {
            graph.prepare()
            begin(font, rtl, dark, content)
        } catch (error: Throwable) {
            // Nobody else can end a page that never came to be, and the next test may run in the same process.
            runCatching { end() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }

    private fun begin(font: Float, rtl: Boolean, dark: Boolean, content: @Composable () -> Unit) {
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        controller.get().setContent(recomposer) {
            CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Nowhere, LocalMenus provides menus, LocalDensity provides Density(LocalDensity.current.density, font), LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                VitaTheme(dark) { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                    content()
                    Nowhere.raised?.let { sheet -> Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Vita.colors.sheet)) { sheet { Nowhere.raised = null } } }
                } }
            }
        }
    }

    /** Computers that are asked over a real line, and not only made up. */
    private val wired get() = graph.environments.connections.value.orEmpty().filter { it.saved.enabled }

    /** Everything that has gone over the lines to the computers of this page. */
    private fun traffic() = graph.played.map { listOf(it.heard.get(), it.told.get(), it.visits.size) }

    /**
     * Pages work things out beside the main thread. This always draws 40 frames, and gives that work real time between them
     * until it has rested for a while. It rests longer where a computer may still answer.
     */
    fun ready() {
        val lines = wired
        if (recording || lines.any { it.link.value != Link.Online } || lines.isNotEmpty() && graph.played.isEmpty()) return linger()
        val enough = if (lines.isEmpty()) 8 else 16
        var rested = 0
        var before = traffic()
        repeat(40) {
            frame()
            val now = traffic()
            rested = if (now == before && workersRest()) rested + 1 else 0
            before = now
            if (rested < enough) Thread.sleep(15)
        }
    }

    /** 40 frames in no less than 0.6 real seconds, for what goes by the time of the wall. */
    fun linger() = repeat(40) {
        turn(1)
        Thread.sleep(10)
    }

    fun turn(frames: Int) = repeat(frames) {
        frame()
        // Whoever turns one frame at a time waits for something. Within many, real time is only for work that is there.
        if (it % 4 == 0 && (it == 0 || recording || wired.isNotEmpty() || !workersRest())) Thread.sleep(5)
    }

    private fun frame() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        nanos += 16_666_667
        clock.sendFrame(nanos)
        shadowOf(Looper.getMainLooper()).idle()
        // Lists make their rows while they are measured.
        owner(root)?.measureAndLayoutForTest()
    }

    private fun owner(view: View): RootForTest? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    fun picture(height: Int = root.height): Bitmap = Bitmap.createBitmap(root.width, height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }

    fun shot(name: String, height: Int = root.height) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { picture(height).compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    val semantics: RootForTest get() = owner(root)!!

    fun back() {
        controller.get().onBackPressedDispatcher.onBackPressed()
        ready()
    }

    /** What Android would write down of the page before it ends the app. */
    fun saved(): ByteArray {
        val state = android.os.Bundle().also { controller.saveInstanceState(it) }
        val parcel = android.os.Parcel.obtain()
        return try { parcel.writeBundle(state); parcel.marshall() } finally { parcel.recycle() }
    }

    /** The phone is put away, and taken out again. */
    fun away(meanwhile: () -> Unit) {
        controller.pause().stop()
        meanwhile()
        controller.start().resume()
        ready()
    }

    fun end() {
        recomposer.cancel()
        scope.cancel()
        controller.pause().stop().destroy()
        graph.scope.cancel()
    }
}

internal fun <T> Any.set(field: String, value: T) {
    @Suppress("UNCHECKED_CAST")
    (javaClass.getDeclaredField(field).apply { isAccessible = true }.get(this) as MutableStateFlow<T>).value = value
}

private const val Hour = 3_600_000L

internal fun Graph.installTestComputers(computers: List<EnvironmentConnection>, append: Boolean = false) {
    // Startup writes the paired list during signed-out cleanup, after the vault has been read.
    // Publishing a fake computer before then can leave it on disk for the next page.
    runBlocking { withTimeout(5_000) { connect.account.first { it != AccountState.Loading } } }
    environments.set("_connections", if (append) environments.connections.value.orEmpty() + computers else computers)
}

/** A computer called Tower Mac with two agents and their limits. */
internal fun Graph.studioMac(link: Link = Link.Online, codexUsed: Double = 28.0, weekGone: Double = 0.36, seen: Boolean = true): EnvironmentConnection {
    val now = System.currentTimeMillis()
    fun at(ms: Long) = Instant.ofEpochMilli(ms).toString()
    val week = 7 * 24 * Hour
    val reset = now + (week * (1 - weekGone)).toLong()
    val config = WireJson.parseToJsonElement(
        """{"providers":[
        {"instanceId":"codex","driver":"codex","enabled":true,"installed":true,"auth":{"status":"authenticated","email":"sam@example.com","label":"Pro"},"usageLimits":{"checkedAt":"${at(now)}","windows":[
          {"id":"secondary","kind":"weekly","label":"Weekly","usedPercent":$codexUsed,"resetsAt":"${at(reset)}","windowDurationMins":10080}]}},
        {"instanceId":"claudeAgent","driver":"claudeAgent","enabled":true,"installed":true,"auth":{"status":"authenticated","email":"sam@example.com","label":"Max"},"usageLimits":{"checkedAt":"${at(now)}","windows":[
          {"id":"five_hour","kind":"session","label":"5 hours","usedPercent":22,"resetsAt":"${at(now + 3 * Hour)}","windowDurationMins":300},
          {"id":"seven_day","kind":"weekly","label":"Weekly","usedPercent":12,"resetsAt":"${at(now + week / 2)}","windowDurationMins":10080}]}}]}""",
    ).obj()!!.let { dev.mako.vita.protocol.ServerConfig.of(it) }
    val routes = listOf(
        SavedRoute("paired:lan", "http://192.168.1.20:3773/", Credential.Bearer("x")), SavedRoute("tail", "http://100.64.0.7:3773/", borrows = "paired:lan", tailscale = true, learned = true), SavedRoute.Relay,
    )
    val make = environments.javaClass.declaredMethods.first { it.name == "connection" && it.parameterCount == 1 }.apply { isAccessible = true }
    val connection = make.invoke(environments, SavedEnvironment("mac", "Tower Mac", routes, enabled = false)) as EnvironmentConnection
    connection.set("_link", link)
    connection.set("_config", config)
    connection.set("_scopes", Scope.entries.mapTo(HashSet()) { it.wire })
    connection.set("_route", if (link == Link.Online) routes[0] else null)
    installTestComputers(listOf(connection))
    if (seen) {
        val from = reset - week
        val shape = listOf(0.12 to 0.02, 0.2 to 0.07, 0.31 to 0.075, 0.42 to 0.24, 0.55 to 0.46, 0.68 to 0.5, 0.8 to 0.82, 0.92 to 0.95)
        val account = dev.mako.vita.protocol.collectLimitAccounts(listOf(dev.mako.vita.protocol.LimitSource("mac", "Tower Mac", config.limits))).first { it.driver == "codex" }
        val note = limits.javaClass.declaredMethods.first { it.name.startsWith("note") && it.parameterTypes.contentEquals(arrayOf(List::class.java, Long::class.javaPrimitiveType)) }.apply { isAccessible = true }
        for ((time, used) in shape) {
            val limits = account.limits.copy(checkedAt = at(from + ((now - from) * time).toLong()), windows = account.limits.windows.map { it.copy(usedPercent = codexUsed * used) })
            note.invoke(this.limits, listOf(account.copy(limits = limits)), now)
        }
    }
    return connection
}

internal val away = Link.Retrying(3, LinkProblem({ "Tower Mac doesn’t answer" }, LinkPart.Machine, LinkTrouble.Network))

@Composable
internal fun Usage(view: UsageView = UsageView.Limits) = Box(Modifier.padding(top = 60.dp)) { UsageContent(PaddingValues(bottom = 96.dp), view) }

internal val laptop = ComputerShape.Laptop

package dev.mako.vita.code.settings

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.mako.vita.code.connect.LocalAccessState
import dev.mako.vita.code.connect.NearbyChoice
import dev.mako.vita.code.connect.NearbyList
import dev.mako.vita.code.connect.NearbySheet
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Nearby
import dev.mako.vita.code.data.NearbyMachine
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.PairingTarget
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

private object Still : Navigator {
    override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
    override fun back() = Unit
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
    override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
}

/** Draws the page that adds a computer into VITA_PICTURES, with made-up computers around it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    @Before fun wanted() = assumeTrue(folder != null)

    private fun shoot(name: String, font: Float = 1f, content: @Composable () -> Unit) {
        // By default a frame lasts a millisecond, and the wave never rests.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.actionBar?.hide()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }))
        activity.setTestContent {
            CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Still, LocalDensity provides Density(LocalDensity.current.density, font)) {
                VitaTheme(true) { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { content() } }
            }
        }
        repeat(70) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(8)
        }
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        folder!!.mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        controller.pause().stop().destroy()
    }

    private fun computer(id: String, name: String, host: String, os: String, kind: String?, version: Int = 2) =
        NearbyMachine(EnvironmentDescriptor(id, name, EnvironmentDescriptor.Platform(os, "arm64", kind), "2.6.2", version), listOf("http://$host:3773/".toHttpUrl()))

    private val around = listOf(
        computer("a", "Studio Mac", "192.168.1.20", "darwin", "mac-studio"), computer("b", "Workstation in the back office", "192.168.1.34", "windows", "desktop", 1),
        computer("c", "Laptop", "192.168.1.7", "darwin", "laptop"),
    )

    @Composable
    private fun Page(nearby: Nearby, access: LocalAccessState = LocalAccessState.Allowed, first: Boolean = true) =
        Scanner("Connect your computer", null, false, false, null, true, if (first) null else ({}), {}, {}, {}, {}, {}, {}, if (first) ({}) else null) { onSearch ->
            LaunchedEffect(Unit) { onSearch(access == LocalAccessState.Allowed && !nearby.complete) }
            NearbyList(nearby, access, emptyList())
        }

    @Test
    fun pages() {
        shoot("near-found") { Page(Nearby(around, complete = true)) }
        shoot("near-one") { Page(Nearby(around.take(1), complete = true)) }
        shoot("near-looking") { Page(Nearby()) }
        shoot("near-none", font = 1.3f) { Page(Nearby(complete = true), first = false) }
        shoot("near-ask") { Page(Nearby(), LocalAccessState.Ask) }
        shoot("near-large", font = 2f) { Page(Nearby(around, complete = true)) }
        shoot("near-sheet") {
            Page(Nearby(around, complete = true))
            NearbySheet(NearbyChoice(around[0], Rect(63f, 1700f, 1017f, 1868f)), false, "That code has expired or was already used. Make a new one.", {}, {}) {}
        }
    }

    @Composable
    private fun Asked(problem: Refusal? = null, busy: Boolean = false) =
        Scanner("Connect your computer", PairingTarget("http://192.168.1.20:3773/".toHttpUrl(), "X"), false, busy, problem, true, {}, {}, {}, {}, {}, {}, {}, null) { }

    /** What a followed link shows, step by step, and the page to type on. */
    @Test @Config(sdk = [34], qualifiers = "w448dp-h997dp-480dpi")
    fun steps() {
        val app = RuntimeEnvironment.getApplication()
        shoot("step-asked") { Asked() }
        shoot("step-busy") { Asked(busy = true) }
        shoot("step-spent") { Asked(Refusal(app.getString(R.string.settings_pair_spent), spent = true)) }
        shoot("step-unreachable") { Asked(Refusal(app.getString(R.string.settings_pair_unreachable), listOf(R.string.settings_pair_try_network, R.string.settings_pair_try_access, R.string.settings_pair_try_tailnet))) }
        shoot("step-unreachable-large", font = 2f) { Asked(Refusal(app.getString(R.string.settings_pair_unreachable), listOf(R.string.settings_pair_try_network, R.string.settings_pair_try_access, R.string.settings_pair_try_tailnet))) }
        shoot("form") { PairScreen(Route.Pair(address = "http://192.168.1.20:3773/")) { } }
        shoot("form-large", font = 2f) { PairScreen(Route.Pair(address = "http://workstation-in-the-back-office.example.com:3773/")) { } }
    }

    @Test @Config(sdk = [32], qualifiers = "de-w320dp-h640dp-xhdpi")
    fun narrow() {
        val app = RuntimeEnvironment.getApplication()
        shoot("step-de-narrow", font = 1.3f) { Asked(Refusal(app.getString(R.string.settings_pair_unreachable), listOf(R.string.settings_pair_try_network, R.string.settings_pair_try_access, R.string.settings_pair_try_tailnet))) }
        shoot("form-de-narrow") { PairScreen(Route.Pair(address = "http://192.168.1.20:3773/")) { } }
    }

    /** Another Android for each, because frames run for the first test on each only. */
    @Test @Config(sdk = [31], qualifiers = "de-w360dp-h640dp-xhdpi")
    fun small() = shoot("near-small-de") { Page(Nearby(around, complete = true)) }

    @Test @Config(sdk = [33], qualifiers = "w800dp-h1100dp-port-mdpi")
    fun tablet() = shoot("near-tablet") { Page(Nearby(around, complete = true)) }
}

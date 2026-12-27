package dev.mako.vita.code

import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.dock.PlaceNow
import dev.mako.vita.code.ui.dock.NowTone
import dev.mako.vita.code.ui.dock.DockHost
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.SemanticsActions
import android.app.Application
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Home
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Room
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.Tab
import dev.mako.vita.code.ui.ToastState
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.inBar
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.widget.Usage
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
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

/** Draws the wide layouts into VITA_PICTURES, to look at them without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    private val began = System.nanoTime()
    private val shown = ArrayList<ComponentActivity>()

    @Before fun wanted() {
        assumeTrue(folder != null)
        // By default a frame lasts a millisecond and the wave never rests, so every picture would draw a thousand of them.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    /** The wave always asks for one more frame. Compose has one clock for the whole process, and a frame that never comes stops it for the next test. */
    @After fun still() {
        shown.forEach { it.setContent { } }
        settle()
    }

    private fun lay(view: View) {
        // Nothing draws here, so nobody else asks for the layout.
        (view as? RootForTest)?.measureAndLayoutForTest()
        if (view is ViewGroup) for (index in 0 until view.childCount) lay(view.getChildAt(index))
    }

    private fun settle(root: View? = null) = repeat(60) {
        check(System.nanoTime() - began < 30_000_000_000) { "Pictures take 30 seconds at most, or they hold up everyone's builds" }
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        root?.let(::lay)
        Thread.sleep(8)
    }

    private fun save(name: String, view: View) {
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        folder!!.mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun activity(): ComponentActivity {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        return Robolectric.buildActivity(ComponentActivity::class.java).setup().get().also { it.actionBar?.hide(); shown += it }
    }

    /** What a screen reader is told does [what]. A screen after others in the same process takes a while to be complete. */
    private fun button(activity: ComponentActivity, what: String): () -> Boolean {
        fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()
        fun find() = roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.mapNotNull { it.config.getOrNull(SemanticsActions.OnClick) }.find { it.label == what }?.action
        repeat(8) { find()?.let { return it } ?: settle(activity.window.decorView) }
        error("nothing does \"$what\"")
    }

    private fun open(activity: ComponentActivity, what: String) {
        button(activity, what)()
        settle(activity.window.decorView)
    }

    private fun home(name: String, room: Room, dark: Boolean = true, font: Float = 1f, side: Boolean = false, tab: Place = Place.Home, grown: Boolean = false, over: Boolean = false, hinge: Dp? = null, places: Boolean = false) {
        val activity = activity()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }))
        activity.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalGraph provides graph, LocalDensity provides Density(density.density, font)) {
                VitaTheme(dark) {
                    val main = rememberStage<Route>({ it.inBar })
                    val sideStage = rememberStage<Route>()
                    val above = rememberStage<Route>()
                    val workspace = androidx.compose.runtime.remember {
                        Workspace(main, sideStage, above, SheetStack(), ToastState()).also {
                            it.room = room
                            it.place = tab
                            if (over) {
                                main.show(Route.Thread("e", "t", "A thread"))
                                it.toggleList()
                            }
                            if (side) {
                                main.show(Route.Thread("e", "t", "A thread"))
                                sideStage.show(Route.Review("e", "t"))
                                if (grown) it.paneOf(sideStage).toggle()
                            }
                        }
                    }
                    CompositionLocalProvider(LocalNavigator provides workspace.fromOutside) { MenuHost { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { Home(workspace, hinge) } } }
                }
            }
        }
        settle(activity.window.decorView)
        // A second screen in the same process may still wait for its first frame.
        if (Recomposer.runningRecomposers.value.any { it.hasPendingWork }) settle(activity.window.decorView)
        val shows = activity.getString(dev.mako.vita.code.core.R.string.core_show_places)
        if (places) open(activity, shows) else if (!room.rail && !over && !side) button(activity, shows)
        save(name, activity.window.decorView)
    }

    @Test @Config(sdk = [32], qualifiers = "w1280dp-h800dp-land-mdpi")
    fun wide() {
        home("three", Room.Three)
        home("three-side-light", Room.Three, dark = false, side = true)
        home("three-grown", Room.Three, side = true, grown = true)
    }

    @Test @Config(sdk = [32], qualifiers = "w800dp-h1100dp-port-mdpi")
    fun two() {
        home("two", Room.Two)
        home("two-large", Room.Two, dark = false, font = 2f)
    }

    /** English with accents and 40 % more length, which is what a translation can do to a layout. */
    @Test @Config(sdk = [32], qualifiers = "en-rXA-w800dp-h1100dp-port-mdpi")
    fun longerWords() = home("long-two", Room.Two)

    @Test @Config(sdk = [32], qualifiers = "en-rXA-w411dp-h891dp-420dpi")
    fun longerPhone() = home("long-phone", Room.Phone)

    @Test @Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
    fun phone() {
        home("phone", Room.Phone)
        home("phone-light", Room.Phone, dark = false, font = 1.3f, tab = Place.Issues)
    }

    /** The places where they have the least room: a small phone, the longest languages and the largest text. */
    @Test @Config(sdk = [32], qualifiers = "w360dp-h640dp-xhdpi")
    fun places() {
        home("places-small", Room.Phone, tab = Place.Usage, places = true)
        home("places-small-large", Room.Phone, dark = false, font = 2f, tab = Place.PullRequests, places = true)
    }

    /** All rows of the bar in every language, with the longest value each may have. */
    @Test @Config(sdk = [32], qualifiers = "w360dp-h640dp-xhdpi")
    fun placesEverywhere() {
        for (tag in listOf("en", "de", "es", "fr", "ja", "ko", "pl", "pt-BR", "ru", "sv", "zh-Hans")) {
            val activity = activity()
            val here = activity.createConfigurationContext(android.content.res.Configuration(activity.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) })
            val words = here.resources
            activity.setContent {
                CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides words.configuration, androidx.compose.ui.platform.LocalContext provides here) {
                    VitaTheme(true) {
                        val stage = rememberStage<String>()
                        DockHost(stage) {
                            StageHost(stage, root = {
                                val now = PlacesNow(
                                    listOf(R.plurals.app_now_waiting to 3, dev.mako.vita.code.review.R.plurals.review_now_to_review to 2, dev.mako.vita.code.review.R.plurals.review_issues_open to 128).map { (id, count) -> PlaceNow(words.getQuantityString(id, count, count.toString())) } +
                                        PlaceNow(words.getString(dev.mako.vita.code.settings.R.string.settings_percent_left, "61%")) + PlaceNow(words.getString(R.string.app_now_offline, "Tower Mac"), NowTone.Wrong),
                                )
                                PageDock(DockForm.Places(Place.entries.map { Tab(words.getString(it.title), it.icon, it == Place.Settings) }, 1, { now }, {}) {})
                            }) { }
                        }
                    }
                }
            }
            settle(activity.window.decorView)
            open(activity, words.getString(dev.mako.vita.code.core.R.string.core_show_places))
            save("places-$tag", activity.window.decorView)
        }
    }

    @Test @Config(sdk = [32], qualifiers = "de-w360dp-h640dp-xhdpi")
    fun placesGerman() {
        home("places-de", Room.Phone, dark = false)
        home("places-de-large", Room.Phone, font = 2f, places = true)
    }

    @Test @Config(sdk = [32], qualifiers = "ru-w320dp-h600dp-xhdpi")
    fun placesRussian() {
        home("places-ru-320", Room.Phone, tab = Place.Usage, places = true)
    }

    @Test @Config(sdk = [32], qualifiers = "fr-w610dp-h960dp-port-mdpi")
    fun railFrench() = home("rail-fr", Room.Rail, font = 2f)

    @Test @Config(sdk = [32], qualifiers = "w610dp-h960dp-port-mdpi")
    fun medium() {
        home("medium", Room.Rail)
        home("medium-over", Room.Rail, over = true)
        home("medium-over-light", Room.Rail, over = true, dark = false)
    }

    @Test @Config(sdk = [32], qualifiers = "w673dp-h841dp-port-mdpi")
    fun unfolded() {
        home("unfolded", Room.Two)
        home("unfolded-book", Room.Two, dark = false, hinge = 350.dp)
    }
}

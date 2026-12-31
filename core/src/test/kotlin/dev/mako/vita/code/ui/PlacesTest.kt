package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.RestingDock
import dev.mako.vita.code.ui.dock.pagePadding
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.NowTone
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.PlaceNow
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.dock.Trouble
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The capsule and the places it grows into, touched the way a hand does it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacesTest {
    private lateinit var stage: Stage<String>
    private lateinit var room: Showroom
    private var here by mutableIntStateOf(0)
    private var places by mutableStateOf(All)
    private var now by mutableStateOf(Day)
    private val chosen = ArrayList<Int>()
    private var composed = 0
    private var measured = 0
    private var held = 0L
    private var looked = 0
    private var saves by mutableStateOf(false)

    private val view get() = room.root as View
    private val density get() = view.resources.displayMetrics.density
    private val card: Rect get() = stage.dockPlace!!.card()
    private val tall get() = card.height / density
    private val wide get() = card.width / density

    @After fun end() { if (::room.isInitialized) room.end() }

    private fun start(still: Boolean = false, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, rows: Int = 60) {
        // One after the other: a room that is left behind goes on listening to every change.
        end()
        room = Showroom(still) {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, font), LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                VitaTheme(dark) {
                    stage = rememberStage({ it == "new" })
                    DockHost(stage) {
                        StageHost(stage, root = {
                            val at = here
                            PageDock(remember(at, places) { form(at) })
                            SideEffect { composed++ }
                            LazyColumn(Modifier.fillMaxSize().layout { measurable, constraints -> measured++; measurable.measure(constraints).let { layout(it.width, it.height) { it.place(0, 0) } } }, contentPadding = dockPadding()) {
                                items(rows) { Text("Row $it, something to read", Vita.type.row, Modifier.height(64.dp).padding(horizontal = 24.dp, vertical = 20.dp)) }
                            }
                        }) { screen ->
                            if (screen == "new") PageDock { Box(Modifier.height(300.dp)) { Text("What should happen?", Vita.type.body, Modifier.padding(20.dp)) } }
                            else {
                                RestingDock(remember(places) { form(places.lastIndex) })
                                if (saves) PageDock(remember { DockForm.Actions(null, null, DockAct("Save") {}) })
                                LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) { items(40) { Text("Setting $it", Vita.type.row, Modifier.height(64.dp).padding(horizontal = 24.dp, vertical = 20.dp)) } }
                            }
                        }
                    }
                }
            }
        }
        room.millis(1_000)
    }

    private fun form(at: Int) = DockForm.Places(places, at, { now }, { stage.push("new") }, { looked++ }, { now = now.copy(trouble = now.trouble?.copy(fresh = false)) }) { chosen += it; here = it; while (stage.top != null) stage.pop() }

    private fun nodes(): List<SemanticsNode> = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
    private fun names(): List<String> = nodes().flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    private fun node(name: String) = nodes().last { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    private fun middle(name: String) = node(name).boundsInRoot.center
    private fun touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(held, SystemClock.uptimeMillis(), action, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle(); room.frames() }
    private fun down(x: Float, y: Float) { held = SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN, x, y) }
    private fun tap(x: Float, y: Float) { down(x, y); room.frames(3); touch(MotionEvent.ACTION_UP, x, y) }
    private fun tap(name: String) = middle(name).let { tap(it.x, it.y) }
    private fun drag(x: Float, y: Float, toX: Float, toY: Float, steps: Int = 12) = repeat(steps) { val t = (it + 1f) / steps; touch(MotionEvent.ACTION_MOVE, x + (toX - x) * t, y + (toY - y) * t) }
    private fun swipe(name: String, by: Float) = middle(name).let { down(it.x, it.y); drag(it.x, it.y, it.x + by * density, it.y); touch(MotionEvent.ACTION_UP, it.x + by * density, it.y); room.millis(900) }
    private val open get() = "Usage" in names()
    private val sign get() = card.let { it.left + 30 * density to it.bottom - 24 * density }

    /** Reads on by dragging the page. */
    private fun read(by: Float) { val x = view.width / 2f; val y = view.height / 2f; down(x, y); drag(x, y, x, y - by * density); repeat(10) { touch(MotionEvent.ACTION_MOVE, x, y - by * density) }; touch(MotionEvent.ACTION_UP, x, y - by * density) }

    private fun near(what: String, wanted: Float, is_: Float) = assertTrue("$what: wanted about $wanted, is $is_", abs(wanted - is_) < 1.5f)

    @Test
    fun `a touch opens the places, and all ways back lead to the capsule`() {
        start()
        near("the capsule", 52f, tall)
        val small = wide
        room.shot("places-rest")
        composed = 0; measured = 0
        tap("Home")
        val way = (0 until 100).map { room.frames(); if (it == 14) room.shot("places-opening"); tall }
        assertTrue("it grows without a jump: ${way.map { it.toInt() }}", way.zipWithNext().all { (a, b) -> b - a < 40f })
        room.shot("places-open")
        assertTrue("six rows over the foot: $tall", tall in 350f..400f)
        near("as wide as drawn", 286f, wide)
        assertEquals("the page is not composed again", 0, composed)
        assertEquals("nor measured", 0, measured)
        assertTrue("${names()}", names().containsAll(listOf("Threads", "Pull requests", "Issues", "Usage", "Settings", "New thread", "Close")))

        // Beside it, by the capsule itself, and by Back.
        val ways = listOf<Pair<String, () -> Unit>>("beside" to { tap(20 * density, 200 * density) }, "the foot" to { val (x, y) = card.center.x - 20 * density to sign.second; tap(x, y) }, "Back" to { room.back() })
        for ((how, close) in ways) {
            if (!open) tap("Home")
            room.millis(700); assertTrue("open for $how", open)
            close(); room.millis(700)
            assertFalse("$how closes it", open)
            near("the capsule after $how", 52f, tall); near("as wide as before after $how", small, wide)
        }
        assertEquals("and leads nowhere", emptyList<Int>(), chosen)

        // Choosing goes there. The page under it was not touched by any of it.
        tap("Home"); room.millis(700); tap("Issues"); room.millis(900)
        assertEquals(listOf(3), chosen); assertFalse(open)
        assertTrue("Issues" in names() && "Home" !in names())
        room.shot("places-issues")
    }

    @Test
    fun `a computer in trouble is a point on the capsule, and a line above the places`() {
        start()
        val plain = room.picture()
        tap("Home"); room.millis(800)
        val before = listOf("Home", "Usage", "Settings").map { middle(it).y }
        val low = tall
        room.back(); room.millis(700)

        now = Day.copy(trouble = Trouble(Overloaded, fresh = true)); room.millis(700); room.shot("places-trouble-rest")
        near("the capsule is no larger", 52f, tall)
        // The point is the only thing on the capsule that has a color.
        fun point(picture: Bitmap): Int { val card = card; val seen = picture.points(card.left.toInt(), card.top.toInt(), card.right.toInt(), card.bottom.toInt()); return (card.top.toInt() until card.bottom.toInt()).sumOf { y -> (card.left.toInt() until card.right.toInt()).count { x -> seen[x, y].let { android.graphics.Color.red(it) - android.graphics.Color.blue(it) > 60 } } } }
        assertEquals("nothing to tell", 0, point(plain)); assertTrue("a point", point(room.picture()) > 40)

        tap("Home"); room.millis(800); room.shot("places-trouble")
        assertEquals("no place has moved", before, listOf("Home", "Usage", "Settings").map { middle(it).y })
        assertTrue("one line more: $low, $tall", tall - low in 50f..66f)
        assertTrue("the line is on top", middle(Overloaded).y < middle("Home").y)
        room.back(); room.millis(700)
        assertEquals("seen, so no point", 0, point(room.picture()))

        tap("Home"); room.millis(800); tap(Overloaded); room.millis(700)
        assertEquals(1, looked); assertFalse("and closed", open); assertEquals("nowhere else", emptyList<Int>(), chosen)
        // Sliding reaches it as well.
        val (x, y) = sign
        down(x, y); room.millis(700); val line = middle(Overloaded); drag(x, y, line.x, line.y); touch(MotionEvent.ACTION_UP, line.x, line.y); room.millis(700)
        assertEquals(2, looked); assertFalse(open)

        now = Day.copy(trouble = Trouble(Overloaded, fresh = true), waits = "1 waiting"); room.millis(700)
        assertEquals("who waits for the user goes first", 0, point(room.picture()))
    }

    @Test
    fun `a finger that stays down slides to a place`() {
        start()
        val (x, y) = sign
        down(x, y); drag(x, y, x, y - 30 * density, 4); room.millis(500)
        assertTrue("it opens as soon as the finger goes up", open)
        val pulls = middle("Pull requests")
        drag(x, y - 30 * density, pulls.x, pulls.y); room.millis(300); room.shot("places-slide")
        touch(MotionEvent.ACTION_UP, pulls.x, pulls.y); room.millis(900)
        assertEquals(listOf(2), chosen); assertFalse(open)

        // A short hold opens it, too. Let go beside the places nothing happens.
        val (a, b) = sign
        down(a, b); room.millis(700)
        assertTrue("held", open)
        val issues = middle("Issues"); drag(a, b, issues.x, issues.y); room.millis(100)
        drag(issues.x, issues.y, 20 * density, 200 * density); touch(MotionEvent.ACTION_UP, 20 * density, 200 * density); room.millis(900)
        assertEquals("nowhere else", listOf(2), chosen); assertFalse("and it is closed", open)

        // Held and let go where it is, it stays open to be read.
        val (c, d) = sign
        down(c, d); room.millis(700); touch(MotionEvent.ACTION_UP, c, d); room.millis(500)
        assertTrue("open to be read", open)
        room.back(); room.millis(700)

        // Down to the settings, below a line of their own.
        val (e, f) = sign
        down(e, f); drag(e, f, e, f - 30 * density, 4); room.millis(500)
        val settings = middle("Settings"); drag(e, f - 30 * density, settings.x, settings.y); touch(MotionEvent.ACTION_UP, settings.x, settings.y)
        room.millis(1_200); room.shot("places-settings")
        assertEquals(listOf(2, 5), chosen); assertTrue("they are a place like the others", "Settings" in names() && !open)
        near("in the capsule", 52f, tall)
    }

    @Test
    fun `a page of the settings keeps the capsule, until it has something of its own for the bar`() {
        here = 5
        start()
        // What there is of the capsule's name while a page comes in over it: never less than on the way before.
        fun ink(): Int { val card = card; val picture = room.points(card.left.toInt(), card.top.toInt(), card.right.toInt(), card.bottom.toInt()); return (card.top.toInt() until card.bottom.toInt()).sumOf { y -> (card.left.toInt() until card.right.toInt()).count { x -> android.graphics.Color.green(picture[x, y]) > 200 } } }
        val whole = ink(); val small = wide
        stage.push("page")
        val way = (0 until 60).map { room.frames(); Triple(ink(), tall, wide) }
        assertTrue("it stays as it is: $whole, ${way.map { it.first }}", way.all { it.first > whole * 0.9f && abs(it.second - 52f) < 1.5f && abs(it.third - small) < 1.5f })
        assertEquals("page", stage.top); assertTrue("Settings" in names())

        tap("Settings"); room.millis(800); room.shot("places-over-page"); assertTrue(open)
        room.back(); room.millis(700); assertFalse(open); assertEquals("Back closes the places before the page", "page", stage.top)
        tap("Settings"); room.millis(800); tap(20 * density, 200 * density); room.millis(700); assertFalse("beside", open); assertEquals("page", stage.top)
        read(200f); room.millis(700); near("read on, it folds", 48f, tall)

        saves = true; room.millis(800); room.shot("places-page-saves")
        assertTrue("the page's own button: ${names()}", "Settings" !in names()); assertTrue("over the whole width", wide > 380f)
        saves = false; room.millis(800)
        assertTrue("and the places are back", "Settings" in names())

        val (x, y) = sign; tap(x, y); room.millis(800); tap("Threads"); room.millis(1_200)
        assertEquals(listOf(1), chosen); assertEquals(null, stage.top); assertTrue("Threads" in names())
    }

    @Test
    fun `no swipe changes the page`() {
        start()
        for (by in listOf(-60f, 60f, -160f, 160f)) { swipe("Home", by); if (open) { room.back(); room.millis(700) } }
        // However slowly it goes.
        val at = middle("Home"); down(at.x, at.y); drag(at.x, at.y, at.x - 120 * density, at.y, 60); room.shot("places-swiping")
        assertFalse("nothing opens on the way: ${names()}", open)
        touch(MotionEvent.ACTION_UP, at.x - 120 * density, at.y); room.millis(900)
        assertFalse("and nothing after it", open)
        assertEquals(emptyList<Int>(), chosen); assertEquals(0, here)
        // A touch that slips a little is still a touch.
        swipe("Home", -22f); assertTrue("it opens", open); room.back(); room.millis(700)
        down(at.x, at.y); room.frames(3); touch(MotionEvent.ACTION_CANCEL, at.x, at.y); room.millis(500)
        assertFalse("a finger that was taken away opens nothing", open)
    }

    @Test
    fun `a quick pull upwards opens the places and chooses none of them`() {
        start()
        val (x, y) = sign
        for (far in listOf(40f, 150f, 330f)) {
            down(x, y); drag(x, y, x, y - far * density, 7); touch(MotionEvent.ACTION_UP, x, y - far * density); room.millis(900)
            assertTrue("open after $far", open); assertEquals("nothing chosen after $far", emptyList<Int>(), chosen)
            if (far == 330f) room.shot("places-pulled")
            // And down again.
            val a = card.center.x - 20 * density; val b = sign.second; down(a, b); drag(a, b, a, b + 20 * density, 5); touch(MotionEvent.ACTION_UP, a, b + 20 * density); room.millis(900)
            assertFalse("closed after $far", open)
        }
        // They are there to be touched.
        down(x, y); drag(x, y, x, y - 200 * density, 7); touch(MotionEvent.ACTION_UP, x, y - 200 * density); room.millis(900)
        tap("Issues"); room.millis(900); assertEquals(listOf(3), chosen); assertFalse(open)
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-420dpi")
    fun `a swipe on a place scrolls a short window without choosing a destination`() {
        start(font = 1.5f)
        tap("Home"); room.millis(800)
        assertTrue(open)
        val before = middle("Threads")
        val to = before.y - 100 * density
        down(before.x, before.y)
        drag(before.x, before.y, before.x, to, steps = 3)
        touch(MotionEvent.ACTION_UP, before.x, to)
        room.millis(900)
        assertTrue("still open", open)
        assertTrue("no place selected", chosen.isEmpty())
        assertTrue("scrolled to the bottom", node("Settings").boundsInRoot.height > 32f * density)
        assertTrue("the first rows moved away", middle("Threads").y < before.y - 24 * density)
        tap("Settings"); room.millis(900)
        assertEquals(listOf(5), chosen)
        assertFalse(open)
    }

    @Test
    fun `the places are mirrored where words run from right to left`() {
        start(rtl = true)
        swipe("Home", 160f); assertEquals("no swipe here either", 0, here)
        tap("Home"); room.millis(700); room.shot("places-rtl"); assertTrue(open)
    }

    @Test
    fun `the name goes while somebody reads on`() {
        start()
        val named = wide
        read(18f); room.millis(500); near("a little does nothing", named, wide)
        read(200f)
        val way = (0 until 80).map { room.frames(); wide }
        assertTrue("one movement: ${way.map { it.toInt() }}", way.zipWithNext().all { (a, b) -> b - a < 0.8f })
        near("small", 105f, wide); near("and lower", 48f, tall); room.shot("places-reading")
        assertTrue("its name is still spoken", "Home" in names())
        read(-18f); room.millis(500); near("a little back does nothing", 105f, wide)
        read(-120f); room.millis(700); near("it comes back", named, wide); near("as high as before", 52f, tall)
        // Folded, it opens as well, and wherever one goes the name is there.
        read(200f); room.millis(700)
        val (x, y) = sign; tap(x, y); room.millis(700); assertTrue(open); tap("Usage"); room.millis(900)
        assertTrue("with its name: $wide", wide > 130f)
    }

    @Test
    fun `without animations everything is there at once`() {
        start(still = true)
        tap("Home"); room.frames(4); assertTrue(open); assertTrue("open: $tall", tall > 350f)
        room.back(); room.frames(4); assertFalse(open); near("closed", 52f, tall)
        read(200f); room.frames(4); near("folded", 48f, tall)
        val (x, y) = sign; tap(x, y); room.frames(4); tap("Settings"); room.frames(4)
        assertEquals(5, here); assertFalse(open); near("and closed", 52f, tall)
    }

    @Test
    fun `hidden places and what waits elsewhere`() {
        places = All.take(1) + All.drop(3)
        start()
        tap("Home"); room.millis(700)
        assertEquals(listOf("Home", "Issues", "Usage", "Settings"), names().filter { name -> name in All.map { it.name } }.distinct())
        tap("Issues"); room.millis(900); assertEquals(1, here)
        assertEquals(null, node("Issues").config.getOrNull(SemanticsProperties.StateDescription))
        now = Day.copy(places = listOf(PlaceNow("1 waiting", NowTone.Waits)) + Day.places.drop(1), waits = "1 waiting"); room.millis(500); room.shot("places-waits")
        assertEquals("1 waiting", node("Issues").config.getOrNull(SemanticsProperties.StateDescription))
    }

    private fun key(code: Int) { for (action in 0..1) view.dispatchKeyEvent(KeyEvent(action, code)); room.frames(3) }
    private fun focused() = nodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    @Test
    fun `a keyboard opens the places, goes through them and out again`() {
        start(rows = 2)
        repeat(6) { if ("Home" !in focused()) key(KeyEvent.KEYCODE_TAB) }
        assertEquals("the capsule can be reached", listOf("Home"), focused())
        key(KeyEvent.KEYCODE_ENTER); room.millis(700)
        assertTrue(open); assertEquals("it begins at the place one is in", listOf("Home"), focused())
        key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN); room.millis(200)
        assertEquals(listOf("Pull requests"), focused()); room.shot("places-keyboard")
        repeat(9) { key(KeyEvent.KEYCODE_DPAD_UP) }
        assertTrue("it does not leave for the page: ${focused()}", focused().isNotEmpty())
        key(KeyEvent.KEYCODE_ESCAPE); room.millis(700)
        assertFalse(open); assertEquals("nothing was chosen", emptyList<Int>(), chosen); assertEquals("back on the capsule", listOf("Home"), focused())
        key(KeyEvent.KEYCODE_ENTER); room.millis(700); key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf(1), chosen); assertFalse(open)
    }

    private fun heard(): List<AccessibilityNodeInfo> {
        fun owners(view: View): List<View> = (if (view.accessibilityNodeProvider != null) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { owners(view.getChildAt(it)) } else emptyList()
        return owners(view.rootView).flatMap { owner ->
            val from = owner.accessibilityNodeProvider
            val all = ArrayList<AccessibilityNodeInfo>()
            fun walk(id: Int) {
                val node = from.createAccessibilityNodeInfo(id) ?: return
                all += node
                val children = AccessibilityNodeInfo::class.java.getDeclaredMethod("getChildId", Int::class.java)
                for (index in 0 until node.childCount) walk((children.invoke(node, index) as Long shr 32).toInt())
            }
            walk(-1)
            all
        }
    }

    @Test
    fun `Android's own tree says what the capsule and the rows are`() {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java)).run { setEnabled(true); setTouchExplorationEnabled(true) }
        start()
        fun one(name: String) = heard().last { it.contentDescription?.toString() == name }
        fun says(node: AccessibilityNodeInfo) = node.actionList.find { it.id == AccessibilityNodeInfo.ACTION_CLICK }?.label?.toString()
        one("Home").let { assertEquals("android.widget.Button", it.className); assertEquals("Show all places", says(it)) }
        one("New thread").let { assertEquals("android.widget.Button", it.className); assertTrue(it.isClickable) }
        assertTrue("only the capsule is there", heard().none { it.contentDescription?.toString() == "Threads" })
        node("Home").config[SemanticsActions.OnClick].action!!(); room.millis(800)
        val rows = heard().filter { it.contentDescription?.toString() in All.map { tab -> tab.name } && says(it) != "Close" }
        println("rows: ${rows.map { listOf(it.contentDescription, it.stateDescription, it.isSelected, it.isClickable, it.className, it.extras.getCharSequence("AccessibilityNodeInfo.roleDescription")) }}")
        assertEquals(listOf("3 working", "10 open", "2 to review", "None open", "61% left", null), rows.map { it.stateDescription?.toString() })
        assertEquals("the one in front is selected", listOf(true, false, false, false, false, false), rows.map { it.isSelected })
        assertEquals("the others can be chosen", listOf(false, true, true, true, true, true), rows.map { it.isClickable })
        assertTrue("the page is out of reach", heard().none { it.text?.toString().orEmpty().startsWith("Row") })
        assertEquals("Close", says(one("Home").let { heard().first { node -> node.contentDescription?.toString() == "Home" && says(node) == "Close" } }))
    }

    @Test
    fun pictures() {
        val broken = Day.copy(places = listOf(PlaceNow("1 waiting", NowTone.Waits)) + Day.places.drop(1) + PlaceNow("Tower Mac offline", NowTone.Wrong))
        fun shot(name: String, dark: Boolean = true, font: Float = 1f, now: PlacesNow = broken) { start(dark = dark, font = font); this.now = now; room.shot("$name-rest"); tap("Home"); room.millis(800); room.shot("$name-open"); room.back(); room.millis(500) }
        shot("places-dark"); shot("places-light", dark = false); shot("places-large", font = 2f)
        shot("places-trouble-light", dark = false, now = Day.copy(trouble = Trouble(Overloaded, true))); shot("places-trouble-large", font = 2f, now = Day.copy(trouble = Trouble(Overloaded, true)))
    }

    private companion object {
        const val Overloaded = "laptop-pro-007 is overloaded"
        val All = listOf(Tab("Home", Icons.Home), Tab("Threads", Icons.Threads), Tab("Pull requests", Icons.PullRequest), Tab("Issues", Icons.Issue), Tab("Usage", Icons.Gauge), Tab("Settings", Icons.Gear, apart = true))
        val Day = PlacesNow(listOf("3 working", "10 open", "2 to review", "None open", "61% left").map { PlaceNow(it) })
    }
}

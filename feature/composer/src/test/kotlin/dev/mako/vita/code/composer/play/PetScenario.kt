package dev.mako.vita.code.composer.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.ChatDock
import dev.mako.vita.code.composer.NowState
import dev.mako.vita.code.composer.Stage
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.beside
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.care.saw
import dev.mako.vita.code.ui.play.care.Treats
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.get
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Grown
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.Today
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.WishId
import dev.mako.vita.protocol.play.experienceOf
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.channels.Channel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real fingers on the real message box, over a page that scrolls. */
internal abstract class PetStage(look: String? = null) : PlayStage(look) {
    protected val scroll get() = scrolled()
    private var scrolled: () -> Int = { 0 }
    protected val felt = ArrayList<Feel>()
    protected val density get() = stage.window().resources.displayMetrics.density

    @After fun mute() { Haptics.listener = null }

    protected fun Stage.page(pet: Pet?, gap: Float = 60f) {
        Haptics.listener = { feel, _ -> felt += feel }
        graph.prefs[PlayPrefs.pet] = pet
        show {
            val at = LocalDockHeight.current
            val list = rememberScrollState(1_500)
            scrolled = { list.value }
            SideEffect { dock = at; beside = at.beside }
            MenuHost(menus) {
                Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                    Column(Modifier.fillMaxSize().verticalScroll(list).padding(24.dp)) { repeat(60) { Text("Line $it of what the agent says", Vita.type.body, Modifier.padding(vertical = 8.dp)) } }
                    Box(Modifier.align(Alignment.BottomCenter)) { ChatDock(host.id, "t", host.thread("t"), remember { NowState() }) }
                }
            }
        }
        until("the box") { sees("Reply") }
        beside!!.gap = gap * density
        turn(2_600)
        println("pet ${pet?.let { runCatching { place(it.title) }.getOrNull() }} density $density edge $edge seat $seat scroll $scroll max ${window().height} actions ${actions()}")
    }

    /** In dp of the window: the edge of the box and the middle of the pet. */
    protected val edge get() = window().height / density - dock!!.px(androidx.compose.ui.unit.Density(density)) / density
    protected val seat get() = (beside!!.bar + beside!!.wide) / density - 86f
    private fun window() = stage.window()

    /** A finger that goes through [way], in dp, 16 ms from one to the next. */
    protected fun finger(vararg way: Pair<Float, Float>, rests: Int = 0, lets: Boolean = true, each: (Int) -> Unit = {}) {
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, at: Pair<Float, Float>) { window().dispatchTouchEvent(MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, at.first * density, at.second * density, 0)); stage.turn(1) }
        send(MotionEvent.ACTION_DOWN, way.first())
        if (rests > 0) stage.turn(rests * 16L)
        repeat(2) { stage.turn(1) }
        way.drop(1).forEachIndexed { index, at -> send(MotionEvent.ACTION_MOVE, at); each(index) }
        if (lets) send(MotionEvent.ACTION_UP, way.last())
    }

    protected fun picture(share: Float = 0.24f): Bitmap {
        val high = (window().height * share).toInt()
        return Bitmap.createBitmap(window().width, high, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { translate(0f, (high - window().height).toFloat()) }.let(window()::draw) }
    }

    protected fun save(name: String, all: List<Bitmap>, columns: Int = 3) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        val (w, h) = all.first().let { it.width to it.height }
        val sheet = Bitmap.createBitmap((w + 12) * columns, (h + 12) * ((all.size + columns - 1) / columns), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF000000.toInt()) }
        all.forEachIndexed { i, one -> canvas.drawBitmap(one, (i % columns * (w + 12)).toFloat(), (i / columns * (h + 12)).toFloat(), null) }
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    protected fun finds(find: String) = grown(Growth(finds = mapOf(FindId(find) to LocalDate.now().toEpochDay())))

    /** What the phone has saved of its pets. It goes the way of every change, or a file that is read late would put it away again. */
    protected fun grown(growth: Growth) {
        val store = stage.graph.growth
        store.growth
        @Suppress("UNCHECKED_CAST")
        val changes = store.javaClass.getDeclaredField("changes").apply { isAccessible = true }.get(store) as Channel<(Growth) -> Grown>
        changes.trySend { Grown(growth, 0, emptyList()) }
        stage.until("it has grown") { store.growth.value.pets == growth.pets && store.growth.value.finds == growth.finds }
    }

    /** One at [level], in its best clothes. */
    protected fun raised(level: Int, vararg wear: String) = Kept(total = experienceOf(level), wear = wear.map(::WearId))

    /** One treat, and none comes for a wish that this very treat fulfils. */
    protected val one get() = Treats(LocalDate.now().toEpochDay(), counted = 9, left = 1)

}

internal class PetHandsTest : PetStage() {
    @Test
    fun `the page scrolls under a pet, a hand to the side strokes it, and the box is never hit`() = with(stage) {
        page(Pet.Soot)
        val y = edge - 14f
        // Scrolls, slow and quick, that begin right on the pet.
        for (by in listOf(-9f, -3f, 6f)) {
            val before = scroll
            felt.clear()
            finger(*Array(16) { seat + it * 0.8f to y + by * it })
            assertTrue("the page scrolls by $by", scroll != before)
            assertEquals("and the pet says nothing", emptyList<Feel>(), felt)
            assertEquals(emptyList<Route>(), opened)
            // It still runs on. A touch on the pet now stops it.
            finger(seat to y)
            assertEquals("a touch that stops the page opens nothing", emptyList<Route>(), opened)
            turn(900)
        }
        // Strokes, which end anywhere, on the buttons of the box too.
        val before = scroll
        val pictures = ArrayList<Bitmap>()
        finger(*Array(50) { seat + 18f * kotlin.math.sin(it * 0.3f) to y + minOf(it, 40) * 0.8f }) { if (it % 6 == 0) pictures += picture() }
        assertEquals("the page stays", before, scroll)
        assertTrue("it is felt, $felt", felt.count { it == Feel.Stroke } in 5..60 && felt.all { it == Feel.Stroke })
        assertEquals(emptyList<Route>(), opened)
        assertFalse(menus.isOpen)
        assertFalse("no keyboard", asksForKeyboard)
        assertTrue("nothing was sent", mac.calls.none { "send" in it.method || "dispatch" in it.method.lowercase() })
        save("box-stroke", pictures)
        turn(1_200)
        // Everything on and below the edge is the box.
        for (below in listOf(1f, 6f, 20f)) finger(seat to edge + below)
        turn(300)
        assertEquals("a touch on the box is not one on the pet", emptyList<Route>(), opened)
        closeKeyboard()
        turn(3_000)
        finger(seat to y, rests = 3)
        turn(300)
        assertTrue(opened.isEmpty())
        assertFalse(menus.isOpen)
        assertTrue("Pet" in actions() && "Tap" in actions())
    }
}

internal class PetHomeTest : PetStage() {
    @Test
    fun `it comes home with what it found, once, and eats the treat a wish has brought`() = with(stage) {
        page(Pet.Husk, gap = 70f)
        assertFalse("no treat without a wish", "Throw a treat" in actions())
        finds("whelk")
        val pictures = ArrayList<Bitmap>()
        repeat(15) { turn(330); pictures += picture() }
        save("box-home", pictures)
        assertEquals(LocalDate.now().toEpochDay(), graph.prefs[CarePrefs.walked])
        graph.prefs[CarePrefs.treats] = one
        turn(1_500)
        tapAction("Throw a treat")
        val toss = ArrayList<Bitmap>()
        repeat(12) { turn(110); toss += picture() }
        save("box-treat", toss)
        assertEquals(0, graph.prefs[CarePrefs.treats].left)
        assertTrue("it was caught", Feel.Tick in felt)
    }
}

internal class PetWishTest : PetStage() {
    @Test
    fun `a stroke and a treat grant their wishes and the wish for both`() = with(stage) {
        page(Pet.Dunlin)
        val now = System.currentTimeMillis()
        grown(Growth(pets = mapOf("dunlin" to raised(50, "scarf", "beanie")), today = Today(LocalDate.now().toEpochDay(), now, wishes = listOf(WishId("stroke"), WishId("treat"), WishId("allcare")))))
        graph.prefs[CarePrefs.forms] = mapOf("dunlin" to 3)
        graph.prefs[CarePrefs.told] = mapOf("dunlin" to 50, "dunlin/stage" to 3)
        turn(3_000)
        fun granted() = graph.growth.growth.value.today!!.granted.map { it.key }
        val y = edge - 14f
        // A touch is no stroke.
        finger(seat to y, seat + 14f to y, seat - 2f to y)
        turn(400)
        assertEquals(emptyList<String>(), granted())
        finger(*Array(70) { seat + 18f * kotlin.math.sin(it * 0.3f) to y })
        until("the wish for a stroke") { granted() == listOf("stroke") }
        until("the treat it brings") { graph.prefs[CarePrefs.treats].left == 1 }
        turn(1_500)
        tapAction("Throw a treat")
        until("the wish for a treat") { granted() == listOf("stroke", "treat", "allcare") }
    }
}

internal class PetGrowsTest : PetStage() {
    @Test
    fun `it takes its next form on the edge, but not while somebody writes`() = with(stage) {
        grown(Growth(pets = mapOf("burr" to raised(9))))
        graph.prefs[CarePrefs.told] = mapOf("burr" to 9)
        page(Pet.Burr, gap = 24f)
        type("Half a thought")
        grown(Growth(pets = mapOf("burr" to raised(10, "strawhat"))))
        turn(1_400)
        assertTrue("nobody is held up by it", graph.prefs[CarePrefs.forms].isEmpty() && !sees("Level 10"))
        val writes = picture()
        until("it grows", 9_000) { graph.prefs[CarePrefs.forms] == mapOf("burr" to 1) }
        val pictures = arrayListOf(writes)
        until("what it has reached") { sees("Level 10") }
        repeat(14) { turn(170); pictures += picture() }
        save("box-grows", pictures)
        turn(2_000)
        assertFalse("told once", sees("Level 10"))
        assertEquals(mapOf("burr" to 10, "burr/stage" to 1), graph.prefs[CarePrefs.told])
    }
}

internal class PetSeenTest : PetStage() {
    @Test
    fun `what was seen in its room is neither said nor grown here again`() = with(stage) {
        grown(Growth(pets = mapOf("burr" to raised(9))))
        graph.prefs[CarePrefs.told] = mapOf("burr" to 9)
        page(Pet.Burr, gap = 24f)
        turn(1_500)
        // Its room lies over the chat, as somebody who writes keeps it from saying anything.
        type("Half a thought")
        grown(Growth(pets = mapOf("burr" to raised(10, "strawhat"))))
        turn(600)
        val before = picture()
        graph.prefs.saw(listOf(News.Level("burr", 10), News.Form("burr", 1)))
        graph.prefs[CarePrefs.forms] = mapOf("burr" to 1)
        turn(100)
        assertFalse("it has its new form at once", before.sameAs(picture()))
        type("")
        repeat(50) { turn(100); assertFalse("${words()}", sees("Level 10")) }
        assertEquals(mapOf("burr" to 10, "burr/stage" to 1), graph.prefs[CarePrefs.told])
    }
}

/** Large words, light, and read from the right. What is said has its place beside the pet and none of it is lost. */
internal class PetLooksTest : PetStage("light,rtl,2.0") {

    @Test
    fun `a level waits for the room it needs and is told once`() = with(stage) {
        page(Pet.Tod, gap = 24f)
        repeat(3) { graph.growth.did(dev.mako.vita.protocol.play.Deed.Merge, "m$it") }
        repeat(3) { graph.growth.did(dev.mako.vita.protocol.play.Deed.Review, "r$it") }
        turn(2_500)
        assertTrue("no room, nothing said and nothing forgotten", graph.prefs[CarePrefs.told].isEmpty())
        beside!!.gap = 90f * density
        until("it is told", 6_000) { graph.prefs[CarePrefs.told].isNotEmpty() }
        turn(500)
        save("box-level-light-rtl-large", listOf(picture(0.4f)), 1)
        val told = graph.prefs[CarePrefs.told]
        turn(4_500)
        assertEquals(told, graph.prefs[CarePrefs.told])
        finger(beside!!.bar / density + 86f to edge - 12f, rests = 3)
        turn(300)
        assertTrue(opened.isEmpty())
        tapAction("Open its place")
        assertEquals(listOf<Route>(Route.Settings("play")), opened.toList())
    }
}

internal class PetFieldTest : PetStage() {
    @Test
    fun `a touch below the pet belongs to the field even when only its eyes peek out`() = with(stage) {
        page(Pet.Soot, gap = 24f)
        // The transparent corner is within the layout node and outside the cat.
        finger(seat + 26f to edge - 19f, rests = 105)
        assertTrue(felt.none { it == Feel.Tick || it == Feel.Stroke })
        val field = place("Reply")
        finger(seat to field.center.y / density, rests = 4)
        until("the field gets the tap") { writesIn() != null }
        type("Half a thought")
        assertTrue(opened.isEmpty())
        assertFalse(menus.isOpen)
        assertEquals("Half a thought", draft().string)
        assertFalse(felt.contains(Feel.Stroke))
    }
}

internal class PetHoldTest : PetStage() {
    @Test
    fun `tapping reacts and holding pets without scrolling or touching the draft`() = with(stage) {
        page(Pet.Soot)
        val before = scroll
        val y = edge - 17f
        val still = picture()
        finger(seat to y, rests = 4)
        turn(330)
        assertFalse("it answers", still.sameAs(picture()))
        assertEquals(0, graph.growth.growth.value[Count.Strokes])
        assertTrue(opened.isEmpty() && !menus.isOpen && !asksForKeyboard && writesIn() == null)
        felt.clear()
        finger(seat to y, rests = 110)
        until("the resting hand pets once") { graph.growth.growth.value[Count.Strokes] == 1 }
        assertTrue("a soft tick and a purr, $felt", Feel.Tick in felt && Feel.Stroke in felt)
        assertEquals(before, scroll)
        assertTrue(opened.isEmpty() && !menus.isOpen && !asksForKeyboard && writesIn() == null)
        assertEquals("", draft().string)
        tapAction("Tap")
        tapAction("Pet")
        until("the screen reader can pet it") { graph.growth.growth.value[Count.Strokes] == 2 }
    }
}

package dev.mako.vita.code.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.get
import java.io.File
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A real finger on the pet in its room, which sits large in the middle of a page that scrolls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h700dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetHandTest {
    private val felt = ArrayList<Feel>()
    private lateinit var page: StrandPage
    private val density get() = page.root.resources.displayMetrics.density

    @After fun mute() { Haptics.listener = null; page.end() }

    private fun room(pet: Pet = Pet.Soot, rtl: Boolean = false, route: String = SettingsPages.Play) {
        Nowhere.opened.clear()
        page = StrandPage(rtl = rtl, prepare = { prefs[PlayPrefs.pet] = pet }) { Settings(route) }
        Haptics.listener = { feel, _ -> felt += feel }
        page.ready(); page.turn(60)
    }

    private fun nodes(): List<SemanticsNode> = page.semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
    private fun pet(name: String = "Soot"): SemanticsNode = nodes().first { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    private val place: Rect get() = pet().boundsInRoot
    private val scrolled: Float get() = nodes().firstNotNullOf { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }.value()
    private fun count(what: Count) = page.graph.growth.growth.value[what]
    private fun strokes(): Int { page.ready(); return count(Count.Strokes) }

    /** A finger that goes through [way], a picture of the screen from one to the next. */
    private fun finger(way: List<Offset>, each: (Int) -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, at: Offset) { MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x, at.y, 0).let { page.root.dispatchTouchEvent(it); it.recycle() }; page.turn(1) }
        send(MotionEvent.ACTION_DOWN, way.first())
        page.turn(2)
        way.drop(1).forEachIndexed { index, at -> send(MotionEvent.ACTION_MOVE, at); each(index) }
        send(MotionEvent.ACTION_UP, way.last())
    }

    /** To and fro over its head, for so many pictures. */
    private fun strokes(pictures: Int, each: (Int) -> Unit = {}) = place.let { at ->
        finger(List(pictures) { Offset(at.center.x + at.width * 0.35f * sin(it * 0.25f), at.top + at.height * 0.35f) }, each = each)
    }

    /** Only the pet, without the page around it. */
    private fun seen(): Bitmap = place.let { at -> Bitmap.createBitmap(page.picture(), at.left.toInt(), at.top.toInt(), at.width.toInt(), at.height.toInt()) }
    private fun differs(a: Bitmap, b: Bitmap): Int {
        check(b.width >= a.width && b.height >= a.height)
        val one = a.pixels(); val other = b.pixels()
        var many = 0
        for (y in 0 until a.height step 3) for (x in 0 until a.width step 3) if (one[y * a.width + x] != other[y * b.width + x]) many++
        return many * 1000 / ((a.width / 3) * (a.height / 3))
    }

    /** All at once, for each question to a bitmap goes a long way here. */
    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    private fun save(name: String, all: List<Bitmap>) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        val sheet = Bitmap.createBitmap(all.sumOf { it.width }, all[0].height, Bitmap.Config.ARGB_8888)
        var x = 0f
        for (one in all) { Canvas(sheet).drawBitmap(one, x, 0f, null); x += one.width }
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun `a stroke is felt on both sides, and counts as care`() {
        room()
        val before = seen()
        val pictures = ArrayList<Bitmap>()
        strokes(60) { if (it % 12 == 6) pictures += seen() }
        save("room-stroke", listOf(before) + pictures)
        assertTrue("the finger feels its fur: $felt", felt.count { it == Feel.Stroke } in 5..60 && felt.all { it == Feel.Stroke })
        for ((at, one) in pictures.withIndex()) assertTrue("it gives way under the hand, $at: ${differs(before, one)}", differs(before, one) > 60)
        assertTrue("and leans along with it", differs(pictures[0], pictures[1]) > 20)
        assertEquals("the page stays", 0f, scrolled)
        assertEquals("it is home already", emptyList<Any>(), Nowhere.opened.toList())
        assertEquals(1, strokes())
        assertEquals(1, count(Count.Cares))
    }

    @Test
    fun `three short strokes over the head make one together, and one that slips over it makes none`() {
        room()
        strokes(12)
        assertEquals(0, strokes())
        page.turn(80)
        repeat(3) { strokes(25); page.turn(12) }
        assertEquals("0.4 seconds each", 1, strokes())
        page.turn(80)
        strokes(60); page.turn(12); strokes(6)
        assertEquals("a slip right after a stroke is not another one", 2, strokes())
    }

    @Test
    fun `a scroll that begins on it scrolls the page, and a touch that stops the page is not for the pet`() {
        room()
        val from = place.center
        // It rests before it goes, so that the page does not run on and take the next finger for itself.
        finger(List(20) { minOf(it, 8).let { at -> from + Offset(at * 1.5f, -9f * density * at) } })
        assertTrue("it scrolls: $scrolled", scrolled > 40f)
        strokes(20)
        assertEquals("and the pet says nothing", emptyList<Feel>(), felt)
        assertEquals(0, strokes())
        page.turn(60)
        strokes(20)
        assertTrue("once the page rests it is there again", Feel.Stroke in felt)
    }

    @Test
    fun `it answers a short touch and goes back to what it did`() {
        room()
        val before = seen()
        finger(List(3) { place.center })
        page.turn(20)
        assertTrue("it has noticed: ${differs(before, seen())}", differs(before, seen()) > 40)
        assertEquals("a touch is no stroke", 0, strokes())
        assertEquals(emptyList<Any>(), Nowhere.opened.toList())
        // Idle blinks start at random. Look for the return to rest before the next blink.
        page.turn(100)
        page.await("the pet rests again") { differs(before, seen()) < 120 }
    }

    @Test
    fun `a hand that lies on it strokes it as well`() {
        room()
        val at = place.center
        finger(List(90) { at })
        assertEquals(1, strokes())
    }

    @Test
    fun `it can be stroked where it is dressed, by a screen reader, and as often a day as on the message box`() {
        room(route = SettingsPages.Outfits)
        strokes(60)
        assertEquals(1, strokes())
        val actions = pet().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Tap", "Pet"), actions.map { it.label })
        actions.first().action()
        assertEquals(1, strokes())
        repeat(2) { actions.last().action(); strokes() }
        assertEquals(3, strokes())
        val brought = page.graph.growth.growth.value.pets.getValue("soot").total
        // A wish of today may come true with the first stroke or with the third, so only what comes after that is compared.
        repeat(2) { page.turn(80); strokes(60) }
        assertEquals("all are counted", 5, strokes())
        assertEquals("and the day has its measure", brought, page.graph.growth.growth.value.pets.getValue("soot").total)
    }

    @Test
    fun `without animations a stroke counts too`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        room()
        strokes(60)
        assertTrue(Feel.Stroke in felt)
        assertEquals(1, strokes())
    }

    @Test
    fun `read from the right it leans to the side of the hand as well`() {
        room(rtl = true)
        val at = place
        fun held(share: Float): Bitmap {
            lateinit var picture: Bitmap
            finger(List(60) { Offset(at.center.x + at.width * share * (it / 12f).coerceAtMost(1f), at.top + at.height * 0.35f) }) { if (it == 50) picture = seen() }
            page.turn(120)
            return picture
        }
        /** Where the middle of what the pet covers in its upper half is, as a share of the width. */
        fun middle(picture: Bitmap): Float {
            val all = picture.pixels()
            val ground = all[0]
            var sum = 0L; var many = 0
            for (y in 0 until picture.height / 2 step 2) for (x in 0 until picture.width step 2) if (all[y * picture.width + x] != ground) { sum += x; many++ }
            return sum.toFloat() / many / picture.width
        }
        val left = held(-0.35f); val right = held(0.35f)
        save("room-rtl", listOf(left, right))
        assertTrue("${middle(left)} and ${middle(right)}", middle(right) > middle(left) + 0.01f)
        assertFalse("both are more than one picture", differs(left, right) == 0)
    }
}

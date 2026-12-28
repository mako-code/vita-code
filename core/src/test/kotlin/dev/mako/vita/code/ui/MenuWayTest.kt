package dev.mako.vita.code.ui

import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.signSeed
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveSet
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A list with one card that reflects the wave and a plain one, whose rows can be held. */
internal class WayScene(private val lit: Int, private val plain: Int, private val dark: Boolean = true, private val rtl: Boolean = false, still: Boolean = false) {
    private val face = Face.Wave(Sign(WaveSet.Aurora, signSeed("Pocket")))
    val menus = Menus()
    val places = HashMap<String, Rect>()
    lateinit var list: LazyListState
        private set
    lateinit var cards: ListCards
        private set
    val room = Showroom(still) {
        Stand(dark) {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) { MenuHost(menus) { Rows() } }
        }
    }

    @Composable
    private fun Rows() {
        val keys = List(lit) { "Lit $it" } + "gap" + List(plain) { "Plain $it" }
        val list = rememberLazyListState()
        val cards = rememberListCards(keys, List(lit) { CardPlace(it == 0, it == lit - 1) } + null + List(plain) { CardPlace(it == 0, it == plain - 1) }, 26.dp)
        SideEffect {
            this.list = list
            this.cards = cards
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().cardGround(cards), list, contentPadding = PaddingValues(top = 180.dp)) {
                items(keys, key = { it }) { if (it == "gap") Box(Modifier.padding(top = 30.dp)) else Held(it, cards) }
            }
            CardSurface(cards, list, "Lit 0", shine = true)
        }
    }

    @Composable
    private fun Held(key: String, cards: ListCards) {
        val works = key.startsWith("Lit")
        val origin = rememberOrigin(26.dp)
        val menus = LocalMenus.current
        val tile = @Composable { modifier: Modifier -> FaceTile(face, 36.dp, modifier, if (works) Going.Works else Going.Rests, key) }
        val time = @Composable { modifier: Modifier -> Figures(if (works) "13m 2s" else "2h", Vita.type.value, modifier, color = if (works) Vita.light.body else Vita.colors.muted) }
        val menu = Menu(
            MenuHead(key, "Pocket", aside = { time(Modifier) }, tile = { tile(Modifier) }), listOf("Settle", "Snooze", "Pin", "Rename").map { Act(it, icon = Icons.Check) { } },
            listOf(listOf(Act("Select") { }, Act("Copy link") { }), listOf(Act("Archive") { }, Act("Delete") { })),
        )
        CompositionLocalProvider(LocalOrigin provides origin) {
            Column(Modifier.cardPart(cards, key, 80.dp, 32.dp, clear = works).fillMaxWidth().seen { places[key] = it }.menuOrigin(origin)) {
                Row(Modifier.fillMaxWidth().touchRow(onLongPress = { menus.open(menu, origin) }) { }.padding(horizontal = 32.dp, vertical = 16.dp)) {
                    Box(Modifier.width(48.dp)) { tile(Modifier.menuPart(OriginPart.Tile)) }
                    Column(Modifier.weight(1f)) {
                        Text(key, Vita.type.row, Modifier.menuPart(OriginPart.Title, Vita.colors.ink))
                        Text("Running the tests of the settings", Vita.type.small, color = Vita.colors.muted)
                    }
                    time(Modifier.menuPart(OriginPart.Aside))
                }
            }
        }
    }

    private fun Modifier.seen(at: (Rect) -> Unit) = onGloballyPositioned { at(it.boundsInRoot()) }

    /** The middle light of all points of a row, from 0 to 255. */
    fun light(of: Rect, picture: Points): Float {
        val side = 12 * density
        val left = (of.left + side).toInt()
        val wide = (of.width - 2 * side).toInt()
        val top = of.top.toInt()
        val high = of.height.toInt()
        var sum = 0.0
        for (y in top until top + high) for (x in left until left + wide) sum += picture[x, y].let { (it shr 16 and 0xff) * 0.2126 + (it shr 8 and 0xff) * 0.7152 + (it and 0xff) * 0.0722 }
        return sum.toFloat() / (wide * high)
    }

    /** The same for a strip above its words, where only the ground is. */
    fun ground(of: Rect, picture: Points): Float = light(Rect(of.left + 40 * density, of.top + 4 * density, of.right - 40 * density, of.top + 9 * density), picture)
    val density get() = (room.root as android.view.View).resources.displayMetrics.density

    private var down = 0L
    fun finger(action: Int, at: androidx.compose.ui.geometry.Offset) {
        if (action == MotionEvent.ACTION_DOWN) down = android.os.SystemClock.uptimeMillis()
        MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, at.x, at.y, 0).let { (room.root as android.view.View).dispatchTouchEvent(it); it.recycle() }
    }
}

/** How the menu of a row comes out of it and goes back: no frame of it flickers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuWayTest {
    private var scene: WayScene? = null

    @After fun end() { scene?.room?.end() }

    private fun way(key: String, lit: Int, dark: Boolean = true, rtl: Boolean = false, still: Boolean = false) {
        val name = "$key of $lit${if (dark) "" else ", light"}${if (rtl) ", rtl" else ""}${if (still) ", still" else ""}"
        val scene = WayScene(lit, 3, dark, rtl, still).also { this.scene = it }
        val room = scene.room
        room.millis(1_500)
        val row = scene.places.getValue(key)
        scene.finger(MotionEvent.ACTION_DOWN, row.center)
        fun look() = room.points(row.left.toInt(), row.top.toInt(), row.right.toInt(), row.bottom.toInt()).let { scene.light(row, it) to scene.ground(row, it) }
        var held = look()
        var waited = 0
        while (true) { room.frames(); if (scene.menus.isOpen) break; held = look(); check(waited++ < 400) }
        val opens = listOf(held) + List(if (still) 5 else 60) { look().also { room.frames() } }
        scene.finger(MotionEvent.ACTION_UP, row.center)
        room.millis(700)
        val open = look()
        scene.menus.close()
        val closes = listOf(open) + List(if (still) 5 else 70) { room.frames(); look() }
        val wrong = ArrayList<String>()
        for ((what, both) in listOf("opens" to opens, "closes" to closes)) for ((part, way, tremble) in listOf(Triple("", both.map { it.first }, if (what == "closes") Words else Ground), Triple(" ground", both.map { it.second }, Ground))) {
            val steps = way.zipWithNext { a, b -> b - a }
            println("$name $what$part: ${way.first()} to ${way.last()}, longest step ${steps.maxOf { abs(it) }}, back ${turned(way)}: ${way.filterIndexed { index, _ -> index % 4 == 0 }.joinToString { "%.1f".format(it) }}")
            if (!still && steps.any { abs(it) > 2.5f }) wrong += "$name $what$part in a leap of ${steps.maxOf { abs(it) }}"
            if (turned(way) > tremble) wrong += "$name $what$part and turns round by ${turned(way)}"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** How far it goes against the way it goes as a whole. */
    private fun turned(way: List<Float>): Float {
        val sign = if (way.last() >= way.first()) 1f else -1f
        var far = Float.NEGATIVE_INFINITY
        return way.maxOf { val at = it * sign; far = maxOf(far, at); far - at }
    }

    @Test
    fun `a long card only reflects within the viewport and clears its layer when out of sight`() {
        val scene = WayScene(lit = 36, plain = 24).also { this.scene = it }
        val room = scene.room
        room.frames(4)
        val height = scene.list.layoutInfo.viewportSize.height
        val limit = height + 4 * scene.cards.corner.value * scene.density + 1
        val surface = checkNotNull(scene.cards.surface)
        val start = surface.height
        assertTrue("the first card is visible", start > 0f)
        fun scroll(direction: Int) {
            repeat(28) {
                scene.list.dispatchRawDelta(direction * height / 4f)
                room.frames(2)
                assertTrue("layer grew to ${surface.height}px for a ${height}px screen", surface.height <= limit)
            }
        }
        scroll(1)
        assertEquals(0f, surface.height, 0f)
        scroll(-1)
        assertEquals(start, surface.height, 1f)
    }

    @Test fun `alone in the lit card`() = way("Lit 0", 1)
    @Test fun `first of several`() = way("Lit 0", 3)
    @Test fun `in the middle`() = way("Lit 1", 3)
    @Test fun `last of several`() = way("Lit 2", 3)
    @Test fun `in a plain card`() = way("Plain 1", 1)
    @Test fun `alone, light`() = way("Lit 0", 1, dark = false)
    @Test fun `in the middle, light`() = way("Lit 1", 3, dark = false)
    @Test fun `in a plain card, light`() = way("Plain 1", 1, dark = false)
    @Test fun `right to left`() = way("Lit 1", 3, rtl = true)
    @Test fun `without animations`() = way("Lit 0", 1, still = true)

    private companion object {
        /** Nothing goes back. */
        const val Ground = 0.15f

        /** Closing into a row that is as bright as the menu, the words of the menu are gone before those of the row come, and take their light with them for a moment. */
        const val Words = 2.7f
    }
}

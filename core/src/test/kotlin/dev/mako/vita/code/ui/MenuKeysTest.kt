package dev.mako.vita.code.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A menu with a real keyboard, and with a back gesture that comes while it closes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class MenuKeysTest {
    private val scene = MenuScene()
    private val room = scene.room
    private var other: Showroom? = null

    @After fun end() {
        room.keyboard(false)
        room.end()
        other?.end()
    }

    private val title = "Terminal colors"
    private fun focused() = scene.nodes.filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.flatMap { scene.words(it) }
    private fun under() = scene.menus.shown?.let { open -> (open.levels[open.aim].glide.under as Entry?)?.name }

    /** Goes to the second row with keys and opens its menu as a long press of Enter does. */
    private fun open() {
        room.keyboard(true)
        repeat(8) { if (title !in focused()) room.key(KeyEvent.KEYCODE_TAB) }
        assertTrue("the row has the focus: ${focused()}", title in focused())
        scene.find(title)!!.config[SemanticsActions.OnLongClick].action!!()
        room.millis(900)
    }

    private fun go(name: String) {
        repeat(20) { if (under() != name) room.key(KeyEvent.KEYCODE_TAB) }
        assertEquals(name, under())
    }

    @Test fun `keys go through a menu, take a choice and are back where they were`() {
        open()
        assertEquals("the first choice is there at once", "Settle", under())
        room.key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("Pull request 27", under())
        go("Copy link")
        scene.refreshOpenMenu = true
        room.millis(600)
        assertEquals("focus after changing without closing", "Copy link", under())
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf("copy"), scene.done)
        assertFalse(scene.menus.isOpen)
        assertTrue("the row has the focus again: ${focused()}", title in focused())
        room.key(KeyEvent.KEYCODE_ENTER)
        assertEquals("opened 1", scene.done.last())
    }

    @Test fun `Enter that is held to open a menu chooses nothing in it when it is let go`() {
        room.keyboard(true)
        repeat(8) { if (title !in focused()) room.key(KeyEvent.KEYCODE_TAB) }
        val view = room.root as android.view.View
        val from = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, repeats: Int) { view.dispatchKeyEvent(KeyEvent(from, android.os.SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_ENTER, repeats)); room.frames(6) }
        repeat(40) { send(KeyEvent.ACTION_DOWN, it) }
        assertTrue("it has opened", scene.menus.isOpen)
        send(KeyEvent.ACTION_UP, 0); room.millis(900)
        assertTrue("and stays, with nothing done: ${scene.done}", scene.menus.isOpen && scene.done.isEmpty())
        assertEquals("Settle", under())
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf("settle"), scene.done)
    }

    @Test fun `keys go into a page of a menu and out of it`() {
        open()
        go("Move")
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals("Move", scene.page)
        assertEquals("Pocket", under())
        room.key(KeyEvent.KEYCODE_ESCAPE); room.millis(900)
        assertEquals(title, scene.page)
        assertEquals("back on what led there", "Move", under())
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        go("Ember")
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf("ember"), scene.done)
        assertTrue("${focused()}", title in focused())
    }

    @Test fun `keys answer a question, and Escape takes it away`() {
        open()
        go("Delete")
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals("the harmless answer comes first", listOf("Cancel"), focused())
        room.key(KeyEvent.KEYCODE_ESCAPE); room.millis(900)
        assertTrue(scene.menus.isOpen)
        assertEquals("Delete", under())
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        room.key(KeyEvent.KEYCODE_TAB)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf("delete"), scene.done)
        assertFalse(scene.menus.isOpen)
    }

    @Test fun `keys stay in the menu, and Escape leaves it`() {
        open()
        val seen = List(30) { room.key(KeyEvent.KEYCODE_TAB); focused() }.flatten()
        assertFalse("nothing beneath is reached: $seen", "Release notes" in seen)
        room.key(KeyEvent.KEYCODE_ESCAPE); room.millis(900)
        assertFalse(scene.menus.isOpen)
        assertTrue("${focused()}", title in focused())
    }

    @Test fun `keys go from a sheet into its menu and back`() {
        val sheets = SheetStack()
        val done = ArrayList<String>()
        val room = Showroom { Stand(true) { SheetHost(sheets) { Box(Modifier.fillMaxSize()) } } }.also { other = it }
        sheets.show {
            val menus = LocalMenus.current
            Box(Modifier.fillMaxWidth().height(80.dp).touchRow { menus.open(Menu(MenuHead("Machine"), groups = listOf(listOf(Act("One") { done += "one" }, Act("Two") { done += "two" })))) }) { Text("Choose", dev.mako.vita.code.ui.theme.Vita.type.row) }
        }
        room.keyboard(true)
        room.millis(900)
        room.key(KeyEvent.KEYCODE_TAB)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertTrue(sheets.menus.isOpen)
        room.key(KeyEvent.KEYCODE_TAB)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf("two"), done)
        assertTrue(sheets.open && !sheets.menus.isOpen)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertTrue("the row in the sheet has the focus again", sheets.menus.isOpen)
    }

    @Test fun `keys go from a fact into its menu and back`() {
        val sheets = SheetStack()
        val done = ArrayList<String>()
        val room = Showroom {
            Stand(true) {
                SheetHost(sheets) {
                    val menus = LocalMenus.current
                    Facts(listOf(Fact("3 of 5", "Checks") { menus.open(Menu(MenuHead("Checks"), groups = listOf(listOf(Act("One") { done += "one" }, Act("Two") { done += "two" })))) }))
                }
            }
        }.also { other = it }
        room.keyboard(true)
        room.key(KeyEvent.KEYCODE_TAB)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertTrue(sheets.menus.isOpen)
        room.key(KeyEvent.KEYCODE_TAB)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertEquals(listOf("two"), done)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertTrue("the fact has the focus again", sheets.menus.isOpen)
    }

    @Test fun `keys go on in a sheet that a menu opens`() {
        val sheets = SheetStack()
        val done = ArrayList<String>()
        val room = Showroom {
            Stand(true) {
                SheetHost(sheets) {
                    val menus = LocalMenus.current
                    Box(Modifier.fillMaxWidth().height(80.dp).touchRow { menus.open(Menu(MenuHead("Machine"), groups = listOf(listOf(Act("Rename") { sheets.show { close -> Button("Yes") { done += "yes"; close() } } }, Act("Two") { })))) })
                }
            }
        }.also { other = it }
        room.keyboard(true)
        room.key(KeyEvent.KEYCODE_TAB)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(1_200)
        assertTrue(sheets.open && !sheets.menus.isOpen)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(1_200)
        assertEquals(listOf("yes"), done)
        room.key(KeyEvent.KEYCODE_ENTER); room.millis(900)
        assertTrue("and the row has the focus again", sheets.menus.isOpen)
    }

    /** Pin says that it is done for a moment, and the menu closes by itself while a finger is on its way from the edge. */
    private fun backWhileItCloses(goes: Boolean) {
        scene.hold(title); scene.lift(); room.millis(200)
        scene.find("Pin")!!.config[SemanticsActions.OnClick].action!!()
        room.millis(300)
        for (step in 1..20) room.holdBack(step / 20f)
        room.letBack(goes)
        room.millis(2_000)
        assertEquals(listOf("pin"), scene.done)
        assertFalse("the menu is gone", scene.menus.isOpen)
    }

    @Test fun `a back gesture does not hold up a menu that closes by itself`() = backWhileItCloses(goes = true)
    @Test fun `one that is taken back doesn't either`() = backWhileItCloses(goes = false)
}

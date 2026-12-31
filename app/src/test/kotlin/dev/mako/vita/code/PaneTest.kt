package dev.mako.vita.code

import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Room
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.ToastState
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.motion.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTest {
    // Without Android there is no log.
    init { PageTrail.out = {} }

    private val idle = CoroutineScope(Job().apply { cancel() })
    private val thread = Route.Thread("e", "t")
    private fun workspace(room: Room) = Workspace(Stage(idle), Stage(idle), Stage(idle), SheetStack(), ToastState()).also { it.room = room }

    @Test
    fun `a bookmark opens the exact message and Back leads to the list on every screen size`() {
        val target = thread.copy(itemId = "m:2")
        for (room in Room.entries) {
            val space = workspace(room)
            space.fromList.open(Route.Bookmarks)
            val pages = if (room.panes) space.over else space.main
            assertEquals(Route.Bookmarks, pages.top)
            (if (room.panes) space.fromOver else space.fromMain).open(target)
            assertEquals(target, pages.top)
            assertTrue(space.back())
            assertEquals(Route.Bookmarks, pages.top)
        }
    }

    @Test
    fun `opening the parent from its agent returns to the same conversation`() {
        val child = Route.Thread("e", "agent")
        val parent = thread.copy(title = "Before", itemId = "m2")
        for (room in Room.entries) {
            val space = workspace(room)
            space.main.show(parent)
            val agent = space.ofPage(space.main, child, space.fromMain)
            repeat(3) {
                space.fromMain.open(child)
                agent.openParent(thread.copy(title = "Renamed"))
                assertEquals("Return in $room", parent, space.main.top)
                assertEquals(1, space.main.layers.count { !it.leaving })
            }
            space.fromMain.open(child)
            val other = thread.copy(environmentId = "other")
            agent.openParent(other)
            assertEquals(other, space.main.top)
            assertTrue(space.back())
            assertEquals(child, space.main.top)
        }
    }

    @Test
    fun `a screen beside a conversation can fill the window and go back`() {
        val space = workspace(Room.Three)
        space.main.show(thread)
        space.fromMain.open(Route.Browser("e", "t"))
        val pane = space.paneOf(space.side)
        assertEquals(listOf(true, false, false), listOf(pane.canGrow, pane.grown, pane.fillsWindow))
        pane.toggle()
        assertTrue(pane.grown && pane.fillsWindow)
        assertFalse("the conversation behind it does not", space.paneOf(space.main).fillsWindow)
        assertTrue(space.back())
        assertFalse(pane.grown)
        assertEquals("Back only put it back", Route.Browser("e", "t"), space.side.top)
    }

    @Test
    fun `a conversation never grows, and a phone has nothing to grow`() {
        val space = workspace(Room.Two)
        space.main.show(thread)
        assertFalse(space.paneOf(space.main).canGrow)
        val phone = workspace(Room.Phone)
        phone.main.show(Route.Device("e", "t"))
        val pane = phone.paneOf(phone.main)
        assertTrue(pane.fillsWindow)
        assertFalse(pane.canGrow)
    }

    @Test
    fun `closing or folding ends it`() {
        val space = workspace(Room.Two)
        space.main.show(thread)
        space.main.layers.clear()
        space.main.show(Route.Device("e", "t"))
        val pane = space.paneOf(space.main)
        pane.toggle()
        assertTrue(pane.grown)
        space.resize(Room.Phone)
        assertFalse(pane.grown)
        assertTrue(pane.fillsWindow)
    }

    @Test
    fun `without room for both, the list lies over the page and goes when a page opens`() {
        val space = workspace(Room.Rail)
        space.toggleList()
        assertFalse("with nothing open the list is there anyway", space.listOver)
        assertTrue(space.listShown)
        space.main.show(thread)
        space.toggleList()
        assertTrue(space.listOver && space.listAfloat)
        space.fromList.open(Route.Thread("e", "other"))
        assertFalse(space.listOver)
        assertEquals("it takes the place of the page before", listOf<Route>(Route.Thread("e", "other")), space.main.layers.map { it.screen })
        space.toggleList()
        assertTrue("Back closes the list first", space.back())
        assertFalse(space.listOver)
        assertEquals(Route.Thread("e", "other"), space.main.top)
        space.toggleList()
        space.resize(Room.Two)
        assertFalse("wide enough again", space.listOver)
    }

    @Test
    fun `settings take the window, also from the list over a page`() {
        val space = workspace(Room.Rail)
        space.main.set(listOf(thread))
        space.toggleList()
        space.fromList.open(Route.Settings())
        assertFalse(space.listOver)
        assertEquals("the page stays beneath", listOf(thread, Route.Settings()), space.main.layers.map { it.screen })
    }

    @Test
    fun `each tab gets back what was open beside its list`() {
        val space = workspace(Room.Three)
        val pull = Route.PullRequest("e", "p", "o/r", 7)
        space.main.show(thread)
        space.side.show(Route.Review("e", "t"))
        space.choose(Place.PullRequests)
        assertEquals(listOf(null, null), listOf(space.main.top, space.side.top))
        space.main.show(pull)
        space.choose(Place.Home)
        assertEquals(listOf(thread, Route.Review("e", "t")), listOf(space.main.top, space.side.top))
        space.choose(Place.PullRequests)
        assertEquals(listOf(pull, null), listOf(space.main.top, space.side.top))
        val narrow = workspace(Room.Rail)
        narrow.main.show(thread)
        narrow.choose(Place.Issues)
        assertEquals("on one pane the list comes to the front", null, narrow.main.top)
    }

    @Test
    fun `Home has the window to itself until something is opened from it`() {
        val space = workspace(Room.Two)
        assertTrue(space.listAlone)
        space.toggleList()
        assertTrue("there is nothing to put it away for", space.listShown)
        space.fromList.open(thread)
        assertFalse(space.listAlone)
        space.listVisible = true
        assertTrue("Home stands beside it, and a touch on its place leads back to all of it", space.besideList(thread))
        space.chooseAgain()
        assertTrue(space.listAlone)
        space.choose(Place.Issues)
        space.main.show(thread)
        assertTrue(space.besideList(thread))
        space.chooseAgain()
        assertFalse("for the other lists it puts the list away", space.listShown)
    }

    @Test
    fun `what is opened from outside is never behind Usage`() {
        val space = workspace(Room.Two)
        space.choose(Place.Usage)
        space.fromOutside.open(thread)
        assertEquals(Place.Home to thread, space.place to space.main.top)
        space.choose(Place.Usage)
        space.fromOutside.open(Route.Issue("e", "p", "github", "o/r", "3"))
        assertEquals(Place.Issues, space.place)
        space.choose(Place.Usage)
        space.fromOutside.open(Route.Settings())
        assertEquals("settings lie over it", Place.Usage to Route.Settings(), space.place to space.over.top)
    }

    @Test
    fun `a chat that is open is not opened again, whatever name it got since`() {
        val renamed = thread.copy(title = "Round prices")
        for (room in Room.entries) {
            val space = workspace(room)
            space.main.show(thread.copy(title = "round the", itemId = "m1"))
            val page = space.main.layers.single()
            space.over.put(Route.Workflows())
            space.fromOutside.open(renamed)
            assertTrue("$room: the same page", space.main.layers.single() === page && space.over.top == null)
            space.fromOutside.open(renamed.copy(itemId = "m2"))
            assertEquals("$room: a message in it is gone to", renamed.copy(itemId = "m2"), space.main.top)
            space.fromOutside.open(Route.Thread("other", "t"))
            assertEquals("$room: the same number on another computer is another chat", Route.Thread("other", "t"), space.main.top)
        }
    }

    @Test
    fun `settings are a place on a phone, and lie over the lists beside a rail`() {
        val space = workspace(Room.Phone)
        space.main.show(thread)
        space.fromOutside.open(Route.Settings())
        assertEquals("nothing is left over them", Place.Settings to null, space.place to space.main.top)
        space.fromList.open(Route.Settings("appearance"))
        assertEquals(Place.Settings to Route.Settings("appearance"), space.place to space.main.top)
        space.resize(Room.Three)
        assertEquals("unfolded, the same page is open", Place.Home to Route.Settings("appearance"), space.place to space.over.top)
        space.over.pop()
        assertEquals(Route.Settings(), space.over.top)
    }

    @Test
    fun `a link to a list closes what lies over it, and the keys go round`() {
        val phone = workspace(Room.Phone)
        phone.places = listOf(Place.Home, Place.Issues, Place.Usage)
        phone.main.show(thread)
        phone.goTo(Place.Home)
        assertEquals(null, phone.main.top)
        phone.step(1)
        assertEquals(Place.Issues, phone.place)
        phone.step(1); phone.step(1)
        assertEquals(Place.Home, phone.place)
        phone.step(-1)
        assertEquals(Place.Usage, phone.place)
        val before = phone.frame.toTop
        phone.chooseAgain()
        assertEquals("touching the tab again goes to the top", before + 1, phone.frame.toTop)
    }

    @Test
    fun `without a third pane, what belongs to a thread opens over it`() {
        val space = workspace(Room.Two)
        space.main.show(thread)
        space.fromMain.open(Route.Review("e", "t"))
        assertEquals(listOf(thread, Route.Review("e", "t")), space.main.layers.map { it.screen })
        assertEquals(null, space.side.top)
    }
}

package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.home.R as HomeR
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Keys
import dev.mako.vita.code.ui.OpenPages
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Room
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.ToastState
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.motion.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class GalleryNavigationTest {
    private val idle = CoroutineScope(Job().apply { cancel() })
    private fun workspace(room: Room) = Workspace(Stage(idle), Stage(idle), Stage(idle), SheetStack(), ToastState()).also { it.room = room }
    private val chat = Route.Thread("e", "t")
    private val pictures = Route.Pictures("e", "t")

    @Test fun `a chat opened through Gallery stays visible with its history after widening or restoration`() {
        val settings = Route.Settings("appearance")
        for (small in listOf(Room.Phone, Room.Rail)) for (wide in listOf(Room.Two, Room.Three)) {
            val space = workspace(small)
            space.goTo(Place.Gallery)
            space.fromList.open(pictures)
            space.fromMain.open(chat)
            val layer = space.main.layers.last()
            space.fromMain.open(settings)
            val saved = space.open().returning()
            space.resize(wide)
            assertSame(layer, space.main.layers.last())

            val restored = workspace(Room.Phone)
            restored.place = Place.Gallery
            restored.reopen(saved, wide)
            restored.resize(wide)
            for (window in listOf(space, restored)) {
                assertEquals(Place.Home, window.place)
                assertFalse(window.listAlone)
                assertEquals(OpenPages.Kept(listOf(pictures, chat), over = listOf(settings)), window.open())
                assertTrue(window.back())
                assertEquals(chat, window.front)
                assertTrue(window.back())
                assertEquals(pictures, window.front)
            }
        }
    }

    @Test fun `only a detail needs an owning list when Gallery widens`() {
        val space = workspace(Room.Phone)
        space.goTo(Place.Gallery)
        space.fromList.open(Route.Settings("appearance"))
        space.resize(Room.Three)
        assertEquals(Place.Gallery, space.place)
        assertTrue(space.listAlone)
        assertTrue(space.back())
        space.resize(Room.Phone)
        space.fromList.open(Route.PullRequest("e", "p", "owner/repo", 1))
        space.fromMain.open(Route.File("e", "/repo", "readme"))
        space.resize(Room.Two)
        assertEquals(Place.PullRequests, space.place)
        assertFalse(space.listAlone)
    }

    @Test fun `Home opens the Gallery tab and Back restores its panes including chat pictures`() {
        for (room in Room.entries) {
            val space = workspace(room)
            if (room.panes) {
                space.fromList.open(chat)
                space.fromMain.open(pictures)
            }
            val before = space.open()
            space.fromList.open(Route.Pictures())
            assertEquals(Place.Gallery, space.place)
            assertEquals(OpenPages.Kept(), space.open())
            assertTrue(space.back())
            assertEquals(Place.Home, space.place)
            assertEquals(before, space.open())
        }
    }

    @Test fun `a narrow rail keeps the chat behind a floating list and reselects an uncovered Gallery`() {
        for (width in listOf(600f, 669f)) {
            val space = workspace(Room.of(width, 960f))
            space.fromList.open(chat)
            space.toggleList()
            assertTrue(space.listOver)
            space.fromList.open(Route.Pictures())
            assertEquals(listOf(chat, Route.Pictures()), space.open().main)
            assertTrue(space.back())
            assertEquals(chat, space.front)
            space.goTo(Place.Gallery)
            val before = space.frame.toTop
            space.chooseAgain()
            assertEquals(before + 1, space.frame.toTop)
            space.fromList.open(pictures)
            space.chooseAgain()
            assertTrue(space.listOver)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryNavigationKeysTest {
    @Test fun `the Home menu and search use one tab and Alt Left returns to the same search`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"A quiet chat"}""")
        withTestPhone {
            join(mac)
            until("Home") { on("Home") && hears("A quiet chat") }
            tap(word(HomeR.string.home_filter))
            tap("Gallery")
            until("Gallery from the menu") { on("Gallery") && workspace.front == null }
            back()
            tap("Search threads")
            type(">gallery")
            tap("Gallery")
            until("Gallery from search") { on("Gallery") && workspace.front == null }
            val meta = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                assertTrue(activity.dispatchKeyEvent(KeyEvent(0, 0, action, KeyEvent.KEYCODE_DPAD_LEFT, 0, meta)))
            }
            until("the original query") { workspace.place == Place.Home && hears("Cancel") && ">gallery" in spoken() }
        }
    }

    @Test fun `setup and the sample cannot open the paired workspace palette or jump to its chats`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"A private chat"}""")
        withTestPhone {
            join(mac)
            until("Home") { on("Home") && hears("A private chat") }
            follow("vitacode://settings/about", wait = 900)
            val outer = workspace
            fun guarded() {
                val before = outer.open()
                for (key in listOf(KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_TAB)) {
                    assertFalse(Keys.handle(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, key, 0, KeyEvent.META_CTRL_ON)))
                }
                assertFalse(outer.sheets.open)
                assertEquals(before, outer.open())
            }
            tap(word(SettingsR.string.settings_onboarding), wait = 700)
            assertEquals(Route.Onboarding, outer.front)
            guarded()
            Hand(this).tap(Offset(500f, 740f)) // Skip the film.
            // The unmerged tree contains the buttons throughout the opening animation.
            until("the welcome actions are available") { hears(word(R.string.first_look)) }
            tap(word(R.string.first_look), wait = 900)
            until("the sample") { hears(word(R.string.first_leave)) && hears(word(R.string.first_examples)) }
            assertTrue(outer.front is Route.Examples)
            guarded()
            samplePlaces()
            tap("Gallery")
            until("Gallery stays in the sample") { hears(word(R.string.first_needs)) && hears(word(R.string.first_leave)) }
            ctrl(KeyEvent.KEYCODE_K)
            assertFalse(outer.sheets.open)
            assertFalse(sees("Find anything"))
            tap(word(R.string.first_leave), wait = 900)
            assertTrue(outer.front is Route.Settings)
            assertTrue(ctrl(KeyEvent.KEYCODE_K))
            until("palette is available again") { sees("Find anything") }
        }
    }
}

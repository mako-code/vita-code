package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.newTask
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.TaskPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Every test that starts the app needs a process of its own, and so a class.

private fun Phone.key(code: Int) { for (action in 0..1) activity.dispatchKeyEvent(KeyEvent(action, code)); turn(200) }
private fun Phone.ask(words: String, held: Boolean = false) {
    workspace.fromOutside.sheet { close ->
        if (held) dev.mako.vita.code.ui.HoldSheet(true)
        dev.mako.vita.code.ui.SheetBody(words) { dev.mako.vita.code.ui.Button("Yes", onClick = close) }
    }
    until("the sheet", 8_000) { sees(words) }; turn(600)
}

/** What a sheet covers, and what makes it go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameSheetTest {
    @Test
    fun `a sheet is all there is, and gives way to what is opened from outside`() = workday().use { mac ->
        with(Phone()) {
            val host = join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            ask("Sure?")
            assertEquals("only the sheet, and a way out of it", listOf("Close", "Sure?", "Yes"), spoken().sorted())
            assertTrue("it says that it has come", stops().any { it.config.getOrNull(SemanticsProperties.PaneTitle) != null })
            tap("Close", wait = 700)
            assertFalse("the way out works", workspace.sheets.open)

            ask("First"); ask("Second")
            assertFalse("the lower one waits: ${spoken()}", hears("First"))
            follow("vitacode://threads/${host.id}/done"); until("the chat", 8_000) { app.watch.openThread == host.id to "done" }; turn(600)
            until("a followed link is not hidden behind a sheet", 8_000) { !workspace.sheets.open }
            until("the chat can be used", 8_000) { hears("Ask anything") }

            ask("Working", held = true)
            follow("vitacode://settings"); turn(600)
            assertTrue("one that would lose its work stays", workspace.sheets.open)
            end()
        }
    }
}

/** A sheet on a tablet with a keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameKeysTest {
    @Test
    fun `a keyboard goes into the sheet and not behind it`() = workday().use { mac ->
        // Android leaves it with the first key, which no window here does by itself.
        android.app.Instrumentation().setInTouchMode(false)
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            key(KeyEvent.KEYCODE_TAB)
            ask("Sure?")
            assertTrue("a shortcut does nothing behind it", ctrl(KeyEvent.KEYCODE_N).let { workspace.front == null })
            key(KeyEvent.KEYCODE_TAB)
            val focused = stops().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.map { it.says() }
            assertEquals(listOf("Yes"), focused)
            key(KeyEvent.KEYCODE_ENTER); turn(500)
            assertFalse("Enter does it", workspace.sheets.open)
            end()
        }
    }
}

/** Where the open page goes when the window changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameFoldTest {
    @Test
    fun `settings keep their page and their bar when the phone is folded`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            fold("w673dp-h841dp-port-420dpi"); turn(600)
            assertTrue("${workspace.room}", workspace.room.panes)
            workspace.fromOutside.open(Route.Settings()); turn(700)
            workspace.fromOver.open(Route.Settings("appearance")); turn(900); shot("fold-1-open")
            fold("w411dp-h891dp-420dpi"); turn(900); shot("fold-2-closed")
            assertEquals("the same page, in the place that settings are on a phone", Triple(Place.Settings, Route.Settings("appearance"), null), Triple(workspace.place, workspace.main.top, workspace.over.top))
            assertTrue("with the bar: ${spoken()}", on("Settings"))
            back(); assertTrue(on("Settings") && hears("Notifications"))
            fold("w610dp-h960dp-port-420dpi"); turn(900); shot("fold-3-rail")
            fun marked() = stops().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map { it.says() }
            assertEquals("the rail says where one is", listOf("Settings"), marked().filter { it in listOf("Home", "Issues", "Settings") })
            fold("w411dp-h891dp-420dpi"); turn(900); shot("fold-4-again")
            assertEquals(Place.Settings to null, workspace.place to workspace.front)
            back(); assertTrue("one Back leads home", on("Home"))
            end()
        }
    }
}

/** What lies under a page stays out of reach. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameTouchTest {
    @Test
    fun `a page takes every touch that lands on it`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            go("Settings"); tap("Notifications"); turn(900)
            val through = wrongs()
            assertEquals(emptyList<String>(), through)
            assertTrue(stops().any { it.config.getOrNull(SemanticsActions.OnClick) != null })
            end()
        }
    }
}

/** From one place to the next, for the first time and again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FramePlacesTest {
    @Test
    fun `the old place is gone before the new one comes`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            val heads = mapOf("Home" to "One agent working", "Usage" to "Couldn’t read usage", "Settings" to "Computers")
            for ((from, to) in listOf("Home" to "Usage", "Usage" to "Settings", "Settings" to "Home", "Home" to "Usage")) {
                places(); tap(to, wait = 0)
                var came = false
                repeat(60) {
                    frame()
                    val both = draws(heads.getValue(from)) && draws(heads.getValue(to))
                    assertFalse("frame $it from $from to $to", both)
                    came = came || draws(heads.getValue(to))
                }
                assertTrue("$to came", came)
                turn(300)
            }
            end()
        }
    }
}

/** What stands beside a chat when the window gets too narrow for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w900dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameSideTest {
    @Test
    fun `the changes beside a chat lie over it once the phone is folded`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            val chat = Route.Thread(mac.id, "done2", "Round prices the same way everywhere")
            val changes = Route.Review(mac.id, "done2")
            for (narrow in listOf("w411dp-h891dp-port-420dpi", "w320dp-h568dp-port-xhdpi", "w610dp-h960dp-port-mdpi")) {
                workspace.fromList.open(chat); until("the chat", 8_000) { hears("Ask anything") }
                workspace.fromMain.open(changes); turn(900)
                assertEquals("they stand beside it", chat to changes, workspace.main.top to workspace.side.top)
                runCatching { fold(narrow) }.onFailure { throw AssertionError("$narrow made the app start its screen again: ${CrashLog.read(app).map { "${it.message} at ${it.frames.take(4)}" }}", it) }
                turn(900)
                assertEquals(narrow, listOf(chat, changes) to null, workspace.main.layers.map { it.screen } to workspace.side.top)
                back(700)
                assertTrue("$narrow: and Back leads to the chat", workspace.main.top == chat && hears("Ask anything"))
                fold("w900dp-h800dp-land-mdpi"); turn(900)
            }
            end()
        }
    }
}

/** The card that stands on the bar, in a window that is shared with a list, and with a message over it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w673dp-h841dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameCardTest {
    @Test
    fun `a card stays inside its page, and a message above the card`() = workday().use { mac ->
        // Home expands the first request. Put the question first to exercise its inline editor.
        mac.remove("allow")
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("Move payments to the new API") }; turn(500)
            follow("vitacode://threads"); follow("vitacode://threads/${mac.id}/done"); until("the chat", 8_000) { hears("Ask anything") }; turn(700)
            // The neighboring list is at its narrowest here. The attachment button used to leave 22 dp to type in.
            val send = stops().first { it.says() == "Send answer" }.boundsInRoot
            val field = stops().first {
                it.config.getOrNull(SemanticsActions.SetText) != null && it.boundsInRoot.center.x < workspace.mainAt.x
            }.boundsInRoot
            shot("frame-answer")
            val density = activity.resources.displayMetrics.density
            assertTrue("a readable field to the left of the attachment button: $field", field.width >= 76 * density)
            assertTrue("the full send action belongs below the field: $send, $field", send.top >= field.bottom && send.width >= 148 * density)

            stops().first { "Model: Model One" in it.says() }.boundsInRoot.center.let { Hand(this).tap(it) }; turn(900)
            fun card() = stops().last { it.config.getOrNull(SemanticsProperties.PaneTitle) != null }
            assertTrue("it begins in the page beside the list: ${card().positionInRoot.x}, page ${workspace.mainAt.x}", card().positionInRoot.x >= workspace.mainAt.x)
            assertTrue("and ends in the window", card().positionInRoot.x + card().size.width <= activity.window.decorView.width)
            workspace.toasts.show("Studio Mac isn’t connected.", null) {}; turn(900); shot("frame-card")
            val message = stops().first { "isn’t connected" in it.says() }.boundsInRoot
            assertTrue("message $message, card ${card().positionInRoot}", message.bottom <= card().positionInRoot.y)
            end()
        }
    }
}

/** Beside a rail there is one page, and a new thread is written over it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w610dp-h960dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameRailTest {
    @Test
    fun `touching the place one is in puts the new thread away, and no list over the list`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            tap("New thread"); until("the box", 8_000) { hears("What should happen?") }; turn(700)
            assertFalse("the list is there already", workspace.listCrowded)
            tap("Home"); turn(700)
            assertEquals(null to false, workspace.front to workspace.listOver)
            end()
        }
    }
}

/** After the last computer is gone the app begins anew. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w448dp-h997dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameLastComputerTest {
    @Test
    fun `without a computer the way leads to the start, and with the next one to Home`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            go("Settings"); tap(StandInMac.Label); until("its page", 8_000) { workspace.front != null }; turn(600)
            wait { graph.environments.remove(mac.id) }
            until("the first page", 8_000) { sees("Connect your computer") }; turn(900); shot("last-1-gone")
            assertEquals("nothing is left open", Triple(Place.Home, null, null), Triple(workspace.place, workspace.main.top, workspace.over.top))
            assertFalse("no bar before there is a computer: ${spoken()}", "New thread" in spoken())
            join(mac)
            until("the capsule", 10_000) { on("Home") && "New thread" in spoken() }; turn(600); shot("last-2-again")
            places(); assertTrue("${spoken()}", spoken().containsAll(listOf("Issues", "Usage", "Settings")))
            end()
        }
    }
}

/** On a tablet a list that has nothing beside it is all there is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameListTest {
    @Test
    fun `a list stays while nothing is open beside it, and Back leads Home`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(500)
            tap("Issues"); until("the list", 8_000) { hears("Search issues") }
            tap("Issues"); turn(600)
            assertTrue("the only thing there is does not go: ${spoken()}", hears("Search issues"))
            workspace.fromList.open(Route.Thread(mac.id, "done2", "Round prices the same way everywhere")); until("the chat", 8_000) { hears("Ask anything") }
            val previous = workspace.frame.newThread
            workspace.frame.newThread = Route.NewThread(mac.id, "q")
            val chosen = Route.NewThread(mac.id, "p")
            val draft = graph.drafts.open(Drafts.task())
            assertEquals(chosen.copy(draftId = draft.key), workspace.newTask(graph, useHome = true))
            draft.setText("Only for Website")
            draft.place = TaskPlace(mac.id, "q")
            assertEquals("a different project keeps its own draft", chosen, workspace.newTask(graph, useHome = true))
            draft.place = TaskPlace("elsewhere", "p")
            assertEquals("project IDs can repeat on other computers", chosen, workspace.newTask(graph, useHome = true))
            assertEquals("Only for Website", draft.string)
            graph.drafts.discard(draft.key)
            workspace.frame.newThread = previous
            assertFalse("the list is beside it, so nothing leads back: ${spoken()}", "Back" in spoken())
            tap("Issues"); turn(600); assertFalse("beside a chat it does", hears("Search issues"))
            assertTrue("and then there is a way back", "Back" in spoken())
            back(); turn(600); assertTrue("and comes back with the end of the chat", hears("Search issues"))
            back(); assertTrue(on("Home"))
            end()
        }
    }
}

/** What reaches from one side of the screen to the other does so all the time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameEdgeTest {
    private var seen = 0

    /** In how many rows of the upper part each column shows some of the wave. */
    private fun Phone.wave(columns: List<Int>): List<Int> {
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        // Count the teal wave, excluding neutral surfaces and text passing through the same rows.
        fun far(pixel: Int) = minOf(Color.green(pixel), Color.blue(pixel)) - Color.red(pixel)
        return columns.map { x -> (0 until root.height / 6).count { y -> far(picture.getPixel(if (x < 0) root.width + x else x, y)) > 5 } }
    }

    /** The wave grows fainter towards the sides. Where the page ends before them there is nothing at all. */
    private fun Phone.reaches(what: String) {
        val (left, inLeft, inRight, right) = wave(listOf(0, 40, -41, -1))
        if (inLeft > 20) { seen++; assertTrue("$what: $left rows at the left edge, $inLeft beside it", left > 0) }
        if (inRight > 20) { seen++; assertTrue("$what: $right rows at the right edge, $inRight beside it", right > 0) }
    }

    @Test
    fun `the wave reaches both edges while places and pages come and go`() = workday().use { mac ->
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(800)
            fun all(what: String, frames: Int) { seen = 0; repeat(frames) { frame(); reaches("$what $it") }; assertTrue("$what: the wave was seen", seen > 4) }
            all("at rest", 3)
            places(0); all("places open", 40); shot("edge-places")
            back(0); all("places close", 30); turn(400)
            tap("Clean up the build folder", wait = 0); all("a page comes", 24); turn(900)
            holdBack(0.9f); shot("edge-held"); cancelBack()
            back(0); all("a page goes", 40)
            end()
        }
    }
}

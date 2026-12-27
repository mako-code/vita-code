package dev.mako.vita.code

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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class HomeReturnTest {
    @Test
    fun `a notification or a link leaves a destination for Home on phones and beside a chat`() {
        PageTrail.out = {}
        val scope = CoroutineScope(Job().apply { cancel() })
        for (room in Room.entries) {
            val space = Workspace(Stage(scope), Stage(scope), Stage(scope), SheetStack(), ToastState()).also { it.room = room }
            space.fromOutside.open(Route.Thread("a", "1"))
            assertEquals("a:1", space.frame.returnTo)
            space.fromOutside.open(Route.Thread("b", "1", itemId = "answer"))
            space.back()
            assertEquals("b:1", space.frame.returnTo)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeReturnWideTest {
    @Test
    fun `beside a conversation a closed section keeps its one row and all its news`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("two requests") { sees("rm -rf build dist") && sees("Move payments to the new API") }
            tap("Clean up the build folder")
            until("beside it") { workspace.frame.openThread == "${mac.id}:allow" }
            tap("Working", wait = 850)
            assertTrue("the heading still counts both requests", sees("2 waiting"))
            assertFalse(sees("Move payments to the new API"))
            assertFalse(sees("Write tests for refunds"))
            assertTrue(sees("Clean up the build folder"))
            tap("Working", wait = 850)
            assertTrue(sees("Move payments to the new API"))
            assertEquals("${mac.id}:allow", workspace.frame.openThread)
            end()
        }
    }
}

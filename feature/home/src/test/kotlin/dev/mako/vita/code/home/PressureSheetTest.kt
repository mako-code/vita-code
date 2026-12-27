package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.pressureTitle
import dev.mako.vita.protocol.PressureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PressureSheetTest {
    @Test
    fun `what weighs on a computer can be two shared processes of the same agent`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Fix the cart"}""")
        val sheets = SheetStack()
        val navigator = object : Navigator {
            override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
            override fun back() = Unit
            override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
            override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
        }
        HomeStage(mac) { CompositionLocalProvider(LocalNavigator provides navigator) { SheetHost(sheets) { HomePane(it) } } }.use { stage ->
            stage.until("the thread") { stage.sees("Fix the cart") }
            fun strained(vararg agents: String) = mac.push("subscribeServerConfig", json("""{"type":"hostPressureUpdated","payload":{"memory":"severe","heaviestAgents":[${agents.joinToString()}]}}"""))
            strained("""{"threadId":null,"agent":"codex","memoryBytes":3000000000}""", """{"threadId":"t","agent":"claude","memoryBytes":2000000000}""", """{"threadId":null,"agent":"codex","memoryBytes":1000000000}""")
            stage.press(pressureTitle(PressureKind.Memory, StandInMac.Label))
            stage.watch(800)
            assertEquals("both of them: ${stage.words()}", 2, stage.words().count { it == "codex (shared)" })
            stage.shot("pressure-shared")
        }
    }

    @Test
    fun `the computer in trouble is named above the threads and stays quiet once it was put away`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Fix the cart"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the thread") { stage.sees("Fix the cart") }
            fun strained(memory: String) = mac.push("subscribeServerConfig", json("""{"type":"hostPressureUpdated","payload":{"memory":"$memory","heaviestAgents":[]}}"""))
            val title = pressureTitle(PressureKind.Memory, StandInMac.Label)
            fun top(words: String) = stage.places(Regex("^" + Regex.escape(words))).values.first()
            strained("severe")
            stage.until("the warning") { stage.sees(title) }
            stage.watch(600)
            assertTrue("where the page begins", top(title) < top("Fix the cart"))
            stage.shot("pressure-row")
            assertTrue("the bar can leave it to Home", stage.frame.warns)
            stage.press("View computer health")
            assertEquals("straight to the computer that is meant", listOf(Route.Environment(mac.id).toString()), stage.opened)
            stage.press("Hide until it clears")
            stage.until("quiet") { !stage.sees(title) && !stage.frame.warns }
            strained("severe")
            stage.watch(800)
            assertFalse("the same trouble is no news", stage.sees(title))
        }
    }
}

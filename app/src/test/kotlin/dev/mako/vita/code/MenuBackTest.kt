package dev.mako.vita.code

import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.window.OnBackInvokedCallback
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Back belongs to the menu of a long press first, then to the page beneath. These tests send it the way
 * Android does, by the key and by the gesture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
open class MenuBackTest {
    /** Before Android 13 the gesture is a key press too. */
    private val gestures = Build.VERSION.SDK_INT >= 33

    @Suppress("UNCHECKED_CAST")
    private fun windows(): List<View> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        return (type.getDeclaredField("mViews").apply { isAccessible = true }.get(type.getMethod("getInstance").invoke(null)) as List<View>).toList()
    }

    /** Only the front page of a menu exposes a pane title. */
    private fun Phone.pane() = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
        .mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }.lastOrNull()

    private fun key() = windows().last().let { top -> for (action in 0..1) top.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_BACK)) }

    /** What Android calls when the gesture ends: the newest callback of the window in front. */
    private fun gesture() {
        val dispatcher = windows().last().findOnBackInvokedDispatcher() ?: error("The window in front hears no gesture")
        val top = generateSequence<Class<*>>(dispatcher.javaClass) { it.superclass }.firstNotNullOf { type -> type.declaredMethods.find { it.name == "getTopCallback" } }
        (top.apply { isAccessible = true }.invoke(dispatcher) as OnBackInvokedCallback? ?: error("Nobody answers the gesture")).onBackInvoked()
    }

    private fun Phone.checkMenu(where: String, title: String, vararg pages: String, open: () -> Unit = { hold(title) }, stays: () -> Boolean) {
        for ((how, sendBack) in listOfNotNull<Pair<String, () -> Unit>>("key" to { key() }, ("gesture" to { gesture() }).takeIf { gestures })) {
            val before = pane()
            open()
            turn(500)
            assertEquals("the $where menu opened", title, pane())
            if (!gestures) shot("$where-menu")
            for (page in pages) {
                tap(page, 700)
                assertEquals("$where opened $page", page, pane())
                if (!gestures) shot("$where-menu-${page.lowercase()}")
                sendBack()
                turn(700)
                assertEquals("the $how returns from $page to the $where menu", title, pane())
            }
            sendBack()
            until("the $how closes the menu ($where)", 5_000) { pane() == before }
            turn(300)
            assertTrue("the $how does nothing else ($where)", stays())
        }
    }

    @Test
    fun `Back closes the menu first, on Home, in the list and in search`() = workday().use { mac ->
        mac.thread("over", """{"title":"Tidy up the settings","status":"completed","settledOverride":"settled","settledAt":"2026-12-02T09:00:00.000Z"}""")
        with(Phone()) {
            // The wave is a shader from Android 13 on, which nothing here can draw.
            if (gestures) activity.findViewById<View>(android.R.id.content).visibility = View.INVISIBLE
            join(mac)
            until("Home") { sees("rm -rf build dist") }
            turn(1_000)
            checkMenu("home", "Clean up the build folder", "More", "Alerts") { on("Home") }

            mac.remove("allow"); mac.remove("ask"); mac.remove("done")
            turn(3_000)
            if (!gestures) shot("back-settled")

            until("the list") { on("Home") && sees("Search threads") }
            turn(500)
            checkMenu("threads", "Round prices the same way everywhere") { on("Home") }
            StandInMac(id = "other", label = "Studio").use { other ->
                join(other)
                turn(700)
                checkMenu("filters", "Threads", "Project", "Computer", "Status", open = { tap("Filter and more") }) { on("Home") }
                tap("Search threads")
                turn(500)
                type("Round")
                turn(1_500)
                checkMenu("search", "Round prices the same way everywhere") { words().any { it == "Round" } }
                end()
            }
        }
    }
}

/** The same on Android 12, with a picture of the page. */
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
class MenuBackOldTest : MenuBackTest()

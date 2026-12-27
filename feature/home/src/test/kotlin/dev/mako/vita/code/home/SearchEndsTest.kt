package dev.mako.vita.code.home

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.HomeWish
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The words of a search go with it, or the list behind them would still take itself for one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchEndsTest {
    @Test
    fun `nothing is searched anymore, whichever way the search was left`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Errand one"}""")
        var there by mutableStateOf(true)
        HomeStage(mac) { if (there) HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            fun search() {
                stage.press("Search threads")
                stage.type("errand")
                stage.until("what was found") { store.search.value.items.any { it is HomeItem.Row } }
                stage.watch(300)
            }
            stage.until("the list") { stage.sees("Errand one") }

            search()
            stage.frame.wish = HomeWish.Threads
            stage.until("the list a link led to") { stage.frame.wish == null && !stage.sees("Cancel") }
            assertEquals("", store.query.value)

            search()
            stage.root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
            stage.until("the list after Escape") { !stage.sees("Cancel") }
            assertEquals("", store.query.value)

            search()
            there = false
            stage.watch(300)
            there = true
            stage.until("the list on a page made anew") { stage.sees("Errand one") && !stage.sees("Cancel") }
            assertEquals("", store.query.value)
        }
    }
}

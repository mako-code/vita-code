package dev.mako.vita.code.composer.play

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.ChatDock
import dev.mako.vita.code.composer.NowState
import dev.mako.vita.code.composer.Stage
import dev.mako.vita.code.composer.StandInTest
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.Beside
import dev.mako.vita.code.ui.dock.DockHeight
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.beside
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.play.Celebrations
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message box below a conversation, with a pet or without one. */
internal abstract class PlayStage(look: String? = null) : StandInTest(look = look) {
    protected var beside: Beside? = null
    protected var dock: DockHeight? = null
    protected val menus = Menus()

    /** A conversation whose last words are [words], with [gap] dp free below them. */
    protected fun Stage.box(gap: Float = 90f, words: String = "I change it to round once.", running: Boolean = false) {
        show {
            val at = LocalDockHeight.current
            SideEffect { dock = at; beside = at.beside }
            MenuHost(menus) { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                Text(words, Vita.type.body, Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = (106 + gap).dp))
                Box(Modifier.align(Alignment.BottomCenter)) { ChatDock(host.id, "t", host.thread("t"), remember { NowState() }) }
            } }
        }
        until("editable box, running=$running") { hasMessageField() && ("Stop" in words()) == running }
        beside!!.gap = gap * window().resources.displayMetrics.density
        turn(1_600)
    }
}

/** The pets on the real message box. The stage opens once in a process, so each of these has a class. */
internal class PlayTakesNothingTest : PlayStage() {
    private fun high() = dock!!.px(androidx.compose.ui.unit.Density(window))
    private val window get() = stage.window().resources.displayMetrics.density

    @Test
    fun `nothing asks for a place until somebody chooses a pet, and then it takes no room and says only its name`() = with(stage) {
        box()
        assertFalse("nobody asks what is free", beside!!.wants)
        val before = high()
        val words = spoken()
        for (pet in listOf(Pet.Kelp, Pet.Nook, Pet.Cirrus)) {
            graph.prefs[PlayPrefs.pet] = pet
            turn(1_200)
            assertTrue(beside!!.wants)
            assertEquals("the box is as high as before", before, high())
            assertEquals("a screen reader hears its name and nothing else", words + pet.title, words + (spoken() - words.toSet()))
        }
        graph.prefs[PlayPrefs.pet] = null
        turn(300)
        assertFalse(beside!!.wants)
    }
}

internal class PlayOpensTest : PlayStage() {
    @Test
    fun `the pet stays over the same buttons when a message fills its side of the box`() = with(stage) {
        graph.prefs[PlayPrefs.pet] = Pet.Soot
        graph.prefs[PlayPrefs.snow] = true
        graph.prefs[PlayPrefs.celebrations] = Celebrations.Full
        box()
        assertTrue("the page is still there", sees("I change it to round once."))
        val bar = requireNotNull(beside)
        val density = window().resources.displayMetrics.density
        val home = place(Pet.Soot.title)
        assertTrue(home.left > bar.bar + bar.wide / 2)
        // A right-aligned bubble leaves a large gap to its left.
        bar.from = bar.bar
        bar.to = bar.bar + bar.wide * 0.55f
        bar.line = 48f * density
        bar.gap = 24f * density
        turn(1_200)
        val peek = place(Pet.Soot.title)
        assertEquals("the tap target follows the pet down, never across", home.center.x, peek.center.x, 1f)
        assertTrue("there is only room to peek", peek.height in 1f..<home.height)
        bar.gap = 90f * density
        turn(1_200)
        assertEquals(home, place(Pet.Soot.title))
    }
}

internal class PlaySignTest : PlayStage() {
    @Test
    fun `it holds up the project of another thread that waits, and a touch goes there`() = with(stage) {
        graph.prefs[PlayPrefs.pet] = Pet.Kelp
        box()
        mac.thread("other", """{"title":"Clean up","pendingRuntimeRequest":{"id":"a","kind":"command","createdAt":"${StandInMac.Then}"}}""", "{}")
        turn(900)
        assertFalse("not until that is chosen", sees("Shop needs you"))
        graph.prefs[PlayPrefs.othersWait] = true
        until("the sign") { sees("Shop needs you") }
        tap("Shop needs you")
        assertEquals("other", (opened.last() as Route.Thread).threadId)
        mac.thread("other", """{"title":"Clean up"}""", "{}")
        until("it is gone") { !sees("Shop needs you") }
    }
}

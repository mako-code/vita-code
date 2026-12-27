package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The one bar over the whole app, as somebody goes through it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OneBarTest {
    @Test
    fun `the bar holds what the page needs, and Back undoes it`() = workday().use { mac ->
        with(Phone()) {
            val host = join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            turn(600); shot("bar-1-home")
            assertTrue("${spoken()}", on("Home") && "New thread" in spoken() && "Pull requests" !in spoken())
            places(); shot("bar-1-places")
            assertTrue("${spoken()}", spoken().containsAll(listOf("Home", "Pull requests", "Issues", "Usage", "Settings", "New thread")))
            assertTrue("what is there now: ${valueOf("Home")}", valueOf("Home") == "2 waiting")
            assertEquals("nobody has read these yet", null, valueOf("Pull requests"))
            back(); assertTrue("Back closes them and stays", on("Home") && "Usage" !in spoken())
            go("Issues"); until("the list", 8_000) { on("Issues") }; shot("bar-2-issues")
            assertEquals("somebody waits on Home", "2 waiting", valueOf("Issues"))

            // A chat turns the places into its message box.
            follow("vitacode://threads/${host.id}/done")
            until("the message box", 8_000) { hears("Ask anything") }
            turn(700); shot("bar-3-chat")
            assertFalse("no places in a chat: ${spoken()}", "New thread" in spoken())
            holdBack(0.8f); shot("bar-4-held")
            assertTrue("still in the chat", hears("Ask anything"))
            cancelBack()
            assertTrue(hears("Ask anything")); assertFalse("New thread" in spoken())
            back()
            until("the capsule again", 8_000) { "New thread" in spoken() }
            assertTrue("one Back is one step", on("Issues"))

            // The plus is the bar itself, and what was written stays.
            tap("New thread")
            until("the box", 8_000) { hears("What should happen?") && hears("Project: ") }
            turn(700); shot("bar-5-new")
            assertFalse("the page beneath is out of reach: ${spoken()}", "Issues" in spoken())
            type("Make the settings page faster")
            holdBack(0.9f); cancelBack()
            assertTrue("a cancelled gesture changes nothing", hears("Make the settings page faster") && hears("Start: Now"))
            back()
            until("folded into the capsule", 8_000) { on("Issues") && !hears("What should happen?") }
            shot("bar-6-folded")
            tap("New thread")
            until("the words are still there", 8_000) { hears("Make the settings page faster") }
            tap("Close")
            until("touching the page closes it", 8_000) { on("Issues") }
            assertEquals("Make the settings page faster", graph.drafts.open(Drafts.task()).string)

            // Settings are a place like the others, and their pages keep the bar.
            go("Settings"); turn(700); shot("bar-7-settings")
            assertTrue("${spoken()}", on("Settings") && "New thread" in spoken())
            tap("Appearance and language"); until("a page of theirs", 8_000) { "New thread" in spoken() && "Back" in spoken() }; turn(700); shot("bar-8-page")
            assertTrue(on("Settings"))
            go("Issues"); until("from there to any other place", 8_000) { on("Issues") }
            assertFalse("with nothing left over it", "Back" in spoken())
            end()
        }
    }
}

/** A phone that has never known a computer, up to its first one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w448dp-h997dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstComputerTest {
    @Test
    fun `the capsule is there as soon as the first computer is`() = workday().use { mac ->
        with(Phone()) {
            // Long enough for the page before Home to be complete, which has no bar.
            turn(1_500); assertFalse("${spoken()}", "New thread" in spoken())
            join(mac)
            until("the capsule", 10_000) { on("Home") && "New thread" in spoken() }
            turn(600); shot("first-home")
            places(); assertTrue("${spoken()}", spoken().containsAll(listOf("Issues", "Usage", "Settings")))
            end()
        }
    }
}

/** The same where the places stand in a rail at the side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OneBarWideTest {
    @Test
    fun `beside the rail the bar only writes`() = workday().use { mac ->
        with(Phone()) {
            val host = join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }; turn(700)
            assertEquals("the places are in the rail alone", 1, spoken().count { it == "Pull requests" })
            tap("New thread")
            until("the box", 8_000) { hears("What should happen?") && hears("Start: Now") }; turn(700); shot("wide-1-new")
            type("Make the settings page faster"); back()
            until("folded away", 8_000) { !hears("What should happen?") }; turn(500)
            follow("vitacode://threads/${host.id}/done")
            until("the chat's own box", 8_000) { hears("Ask anything") }; turn(700); shot("wide-2-chat")
            assertTrue("the rail stays: ${spoken()}", "New thread" in spoken() && spoken().any { it == "Pull requests" })
            tap("New thread")
            until("the words are kept", 8_000) { hears("Make the settings page faster") }; turn(700); shot("wide-3-both")
            assertEquals(Drafts.task(), graph.drafts.onScreen)
            assertTrue("the current project is visible before sending", hears("Project: Shop"))
            assertFalse("the chat is out of reach meanwhile", hears("Ask anything"))
            back(); until("the chat is still there", 8_000) { hears("Ask anything") }
            assertEquals(host.id to "done", app.watch.openThread)
            end()
        }
    }
}

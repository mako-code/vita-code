package dev.mako.vita.code

import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Live progress follows its own chat through navigation, even when computers reuse local IDs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatProgressTest {
    @Test fun anOlderPinIsReachableEvenWithNothingWorking() = writer().use { mac ->
        val old = Instant.now().minusSeconds(8 * 86_400L)
        mac.thread("first", """{"title":"Today","status":"completed"}""", """{${StandInMac.Finished}}""")
        mac.thread("later", """{"title":"Older pin","status":"completed","pinnedAt":"$old","latestRunCompletedAt":"$old"}""", """{${StandInMac.Finished}}""")
        withTestPhone {
            join(mac)
            tap("Today", wait = 850)
            until("switcher for the old pin") { sees("Switch chat") }
            tap("Switch chat")
            until("old pin in the switcher") { sees("Older pin") }
            tap("Older pin")
            until("new conversation") { hears("Older pin") && hears("Back") && !hears("Switch chat") }
            back()
            until("back goes straight home") { hears("Home") && hears("Today") && !hears("Chat gallery") }
        }
    }

    @Test fun homeKeepsTheSamePreviewUnderTheBackGesture() = writer().use { mac ->
        val started = Instant.now().minusSeconds(90)
        fun active(id: String, title: String, message: String, pinned: Boolean) {
            val pin = if (pinned) ""","pinnedAt":"$started"""" else ""
            mac.thread(
                id,
                """{"title":"$title","status":"running","activityRunStatus":"running","activeRunId":"r1","latestRunId":"r1","activityRunStartedAt":"$started","updatedAt":"$started"$pin}""",
                """{"runs":[{"id":"r1","ordinal":1,"status":"running","requestedAt":"$started","startedAt":"$started"}],
                    "turnItems":[{"id":"i1","threadId":"$id","type":"assistant_message","runId":"r1","ordinal":1,"status":"completed","text":"$message","updatedAt":"$started"}]}""",
            )
        }
        val icons = "I will check every icon against the grid"
        val themes = "I will compare the light and dark screenshots"
        val alignment = "Checking icon alignment"
        val colors = "Comparing themes"
        active("icons", "Navigation icons", icons, pinned = true)
        active("themes", "New color palette", themes, pinned = false)
        Talk(mac, "notes", "Release notes").apply {
            turn("What changed?", "Added a dark theme.")
            tell()
        }
        mac.texts.writes = { if (icons in it.material) "Currently: $alignment" else "Currently: $colors" }
        withTestPhone {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            join(mac)
            until("both live previews") { sees(alignment) && sees(colors) && sees("Pinned") && sees("Working") }
            turn(700)
            shot("home-preview-before")
            tap("Release notes", wait = 850)
            until("the other chat") { hears("Added a dark theme.") }
            holdBack(0.9f)
            cancelBack()
            holdBack(0.9f)
            back(wait = 0)
            // Check every returning frame, including the delay before Home follows the rows again.
            repeat(48) { index ->
                frame(16, pause = false)
                val labels = words()
                if (index == 12) shot("home-preview-return")
                assertFalse("raw message at frame $index", icons in labels || themes in labels)
                if ("Navigation icons" in labels) assertTrue("pinned preview at frame $index", alignment in labels)
                if ("New color palette" in labels) assertTrue("working preview at frame $index", colors in labels)
            }
            shot("home-preview-after")
            assertTrue(hears(alignment) && hears(colors))
            assertEquals("one request per chat", 2, mac.texts.asked.size)
        }
    }

    private fun StandInMac.working(title: String, request: String, command: String) {
        Talk(this, "same", title).apply {
            starts()
            said(request)
            ran(command, "running")
            tell("""{"turnItems":[
                {"id":"i1","threadId":"same","type":"user_message","runId":"r1","ordinal":1,"status":"completed","text":"$request","updatedAt":"${StandInMac.Then}"},
                {"id":"i2","threadId":"same","type":"command_execution","runId":"r1","ordinal":2,"status":"running","input":"$command","updatedAt":"${StandInMac.Then}"}
            ]}""")
        }
    }

    @Test fun aLateLineGoesOnlyToTheComputerAndChatThatRequestedIt() = writer().use { art ->
        StandInMac(id = "music", label = "Studio").use { music ->
            music.config = art.config
            art.working("Navigation icons", "Check the icons", "check-icons")
            music.working("Song library", "Sort the albums", "sort-albums")
            val icons = "Drawing navigation icons"
            val albums = "Sorting the albums"
            val answer = CountDownLatch(1)
            art.texts.writes = {
                check(answer.await(20, TimeUnit.SECONDS))
                "Currently: $icons"
            }
            music.texts.writes = { "Currently: $albums" }
            withTestPhone {
                val prefs = graph.prefs
                prefs[AppearancePrefs.mode] = ThemeMode.Dark
                val help = prefs[DevicePrefs.writingHelp]
                prefs[DevicePrefs.writingHelp] = help.copy(on = false)
                val first = ThreadKey(join(art).id, "same")
                val other = ThreadKey(join(music).id, "same")
                fun open(chat: ThreadKey) = follow("vitacode://threads/${chat.environmentId}/${chat.threadId}", wait = 850)
                open(first)
                until("drawing") { hears("Check the icons") }
                prefs[DevicePrefs.writingHelp] = help.copy(on = true)
                // Keep the first chat followed like an ongoing notification while the other chat is open.
                val stop = graph.smart.follow(first, background = true)
                try {
                    until("first request") { art.texts.asked.isNotEmpty() }
                    open(other)
                    until("the other chat") { hears("Sort the albums") && hears(albums) }
                    answer.countDown()
                    until("the late reply reached its owner") { graph.smart.progress(first, "r1")?.current == icons }
                    turn(700)
                    assertTrue(hears(albums))
                    assertFalse(hears(icons))
                    assertTrue(graph.smart.earlierProgress(other, "r1").isEmpty())
                    shot("progress-second-computer")
                    open(first)
                    until("back in the first chat") { hears(icons) && !hears(albums) }
                    shot("progress-first-computer")
                    assertEquals(1, art.texts.asked.size)
                    assertFalse(art.texts.asked.single().material.contains("sort-albums"))
                    assertFalse(music.texts.asked.single().material.contains("check-icons"))
                } finally {
                    answer.countDown()
                    stop()
                }
            }
        }
    }
}

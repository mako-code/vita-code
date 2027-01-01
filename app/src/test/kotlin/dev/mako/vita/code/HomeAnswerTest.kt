package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Use the app's answer controls here. Home's isolated touch tests use a single stand-in button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeAnswerTest {
    @Test
    fun `the command and both answers stay together when opened, drafted and filtered`() = workday().use { mac ->
        mac.remove("ask")
        mac.remove("work")
        mac.remove("done2")
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            val host = join(mac)
            fun controls() = listOf("Decline", "Allow once").map { label ->
                stops().single { it.says() == label && it.clicks }.boundsInRoot
            }
            fun settled() {
                until("the command and both answers") { sees("rm -rf build dist") && sees("Decline") && sees("Allow once") }
                turn(900)
                val buttons = controls()
                val command = places("rm -rf build dist").single()
                assertTrue("command above answers", buttons.all { it.top >= command.bottom })
                assertTrue("separate answers", !buttons.first().overlaps(buttons.last()))
                val next = stops().first { it.says().startsWith("Finished recently") || it.says() == "Search threads" }
                val gap = (next.boundsInRoot.top - buttons.maxOf { it.bottom }) / activity.resources.displayMetrics.density
                assertTrue("space below the answers was $gap dp", gap in 0f..52f)
                repeat(6) { frame(); assertEquals(buttons, controls()) }
            }
            fun pictures(name: String) {
                for (dark in listOf(true, false)) {
                    graph.prefs[AppearancePrefs.mode] = if (dark) ThemeMode.Dark else ThemeMode.Light
                    settled()
                    shot("$name-${if (dark) "dark" else "light"}")
                }
            }

            settled()
            shot("approval")
            val before = controls()
            tap("Needs you", 900)
            assertTrue(places("Allow once").isEmpty())
            val film = Film(this, "opening", columns = 4, scale = 0.50f, from = 0.19f, to = 0.69f)
            film.shot("0 ms")
            tap("Needs you", 0)
            repeat(60) { i ->
                frame()
                if (i + 1 in listOf(5, 8, 11, 15, 21, 32)) film.shot("${(i + 1) * 8} ms")
            }
            settled()
            assertEquals(before, controls())
            film.shot("Open")
            film.save()

            val draft = graph.drafts.open(Drafts.thread(host.id, "allow"))
            draft.setText("Keep the cache folder\nSecond line")
            until("first line in Not sent and beside the approval") { sees("Not sent") && places("Keep the cache folder").size == 2 }
            pictures("drafts")
            // The approval can precede Not sent. Check the preview inside this card specifically.
            val inline = words().single { it.startsWith("Draft") && it.endsWith("Keep the cache folder") }
            assertTrue(places(inline).single().bottom <= places("rm -rf build dist").single().top)
            draft.setText("")
            until("draft cleared") { !sees("Keep the cache folder") }
            tap("Filter and more", 700)
            tap("Status", 600)
            tap("Needs you", 700)
            until("filtered") { sees("Show all") && sees("Search in Needs you") }
            pictures("needs-you")
            assertEquals(1, words().count { it == "Needs you" })
            tap("Allow once")
            until("one answer") { mac.asked("runtime-request.respond").size == 1 }
            end()
        }
    }
}

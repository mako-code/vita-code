package dev.mako.vita.code.home

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A search on a phone whose computer is not there yet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LateSearchTest {
    private val found = "The refund goes out on Friday"
    private fun matches() = json("""{"matches":[{"threadId":"t","messageId":"m1","snippet":"$found","source":"assistant","quality":1,"hits":1,"messageCreatedAt":"2026-11-20T09:00:00.000Z"}]}""")

    @Test
    fun `partial results name the missing computer and retry only that one`() = StandInMac().use { one ->
        StandInMac(id = "two", label = "Laptop").use { two ->
            StandInMac(id = "three", label = "Desktop").use { three ->
                val method = "orchestration.searchThreads"
                one.thread("t", """{"title":"Purchase"}""")
                one.answers[method] = { matches() }
                two.answers[method] = { json("""{"matches":[]}""") }
                three.answers[method] = { throw Refusal("Unavailable", "Later") }
                HomeStage(one, two, three) { HomePane(it) }.use { stage ->
                    stage.until("three computers") { stage.online && stage.sees("Purchase") }
                    stage.press("Search threads")
                    stage.type("refund")
                    stage.until("one missing") { stage.sees(found) && stage.sees("Searched 2 of 3 computers") && stage.sees("Desktop") }
                    stage.triage("search-missing")
                    three.answers[method] = { json("""{"matches":[]}""") }
                    stage.press("Retry")
                    stage.until("all answered") { three.asked(method).size == 2 && !stage.sees("Retry") && stage.sees(found) }
                    assertEquals(1, one.asked(method).size)
                    assertEquals(1, two.asked(method).size)
                }
            }
        }
    }

    @Test
    fun `messages are found once the computer is there, with the words left as they are`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Errand one"}""")
        mac.answers["orchestration.searchThreads"] = { matches() }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the list") { stage.sees("Errand one") }
            mac.away = true
            stage.until("the computer is gone") { !stage.online }
            stage.press("Search threads")
            stage.type("refund")
            stage.watch(1_000)
            assertFalse(stage.sees(found))
            mac.away = false
            stage.until("the message", 60_000) { stage.sees(found) }
            stage.watch(1_000)
            assertEquals("asked once", 1, mac.asked("orchestration.searchThreads").size)
        }
    }

    @Test
    fun `a search whose line dropped is asked again, and what was found stays when it drops later`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Errand one"}""")
        val asked = AtomicInteger()
        mac.answers["orchestration.searchThreads"] = { if (asked.incrementAndGet() == 1) mac.away = true; matches() }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the list") { stage.sees("Errand one") }
            stage.press("Search threads")
            stage.type("refund")
            stage.until("that it failed") { stage.sees("Retry") && stage.sees(StandInMac.Label) }
            mac.away = false
            stage.until("the message", 60_000) { stage.sees(found) }
            mac.away = true
            stage.until("the computer is gone") { !stage.online }
            stage.watch(500) { check(stage.sees(found)) }
            mac.away = false
            stage.until("it is back", 60_000) { stage.online }
            stage.watch(500) { check(stage.sees(found)) }
            assertEquals("nothing is asked twice", 2, asked.get())
        }
    }
}

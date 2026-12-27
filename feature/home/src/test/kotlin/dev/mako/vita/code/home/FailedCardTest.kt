package dev.mako.vita.code.home

import dev.mako.vita.code.testing.StandInMac
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class FailedCardTest {
    @Test
    fun `a card whose line is an error says that the thread failed, once`() = StandInMac().use { mac ->
        val at = Instant.now().minusSeconds(60)
        fun failed(id: String, title: String, more: String = "") = mac.thread(id, """{"title":"$title","status":"failed","latestRunId":"r","latestRunCompletedAt":"$at","latestUserMessageAt":"$at","updatedAt":"$at"$more}""")
        failed("a", "Build the shop", ""","lastError":"npm ERR! code 1"""")
        failed("b", "Move the search")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("both cards") { stage.sees("npm ERR! code 1") && stage.sees("Failed") }
            stage.watch(500)
            assertEquals("one says it in its line", 1, stage.words().count { it == "Failed" })
            assertEquals("and the other beside it", 1, stage.states().count { it == "Failed" })
            // Android says one state of a thing, and here that has to be whether it is chosen.
            stage.menu("Build the shop")
            stage.press("Select")
            stage.until("choosing") { stage.sees("1 selected") }
            stage.watch(300)
            assertEquals("while threads are chosen", 0, stage.states().count { it == "Failed" })
        }
    }
}

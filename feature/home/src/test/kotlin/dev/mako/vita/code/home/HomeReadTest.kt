package dev.mako.vita.code.home

import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.SwipeAction
import dev.mako.vita.code.data.SwipeActions
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.str
import java.time.Instant
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1050dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeReadTest {
    @Test
    fun `a snoozed conversation can settle without waking or opening it`() =
        StandInMac("""{"threadSettlement":true,"threadSnooze":true}""").use { mac ->
            val now = Instant.now()
            mac.thread("later", """{"title":"Postponed work","status":"completed","snoozedAt":"${now.minusSeconds(30)}","snoozedUntil":"${now.plusSeconds(3600)}"}""")
            HomeStage(mac) { HomePane(it) }.use { stage ->
                stage.until("snoozed section") { stage.sees("Snoozed") }
                if (!stage.sees("Postponed work")) stage.press("Snoozed")
                stage.until("wake and settle swipe actions") {
                    stage.offers("Postponed work").containsAll(listOf("Wake", "Settle"))
                }
                stage.menu("Postponed work")
                stage.press("Settle")
                stage.until("direct settle") { mac.asked("thread.settle").singleOrNull()?.get("threadId").str() == "later" }
                assertTrue(mac.asked("thread.unsnooze").isEmpty())
                assertTrue(stage.opened.isEmpty())
            }
        }

    @Test
    fun `a visit from a row, a selection and a swipe never counts as opening`() = StandInMac().use { mac ->
        val now = Instant.now()
        for (id in listOf("Baskets", "Shipping", "Accounts", "Products")) {
            mac.thread(id, """{"title":"$id","status":"completed","latestRunId":"r","latestRunCompletedAt":"$now","lastVisitedAt":"${now.minusSeconds(600)}"}""")
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.graph.prefs[DevicePrefs.swipeActions] = SwipeActions(full = SwipeAction.MarkRead)
            fun visited(vararg ids: String) = stage.until("visited ${ids.toList()}") {
                val calls = mac.asked("thread.visit")
                calls.all { it["opened"] == null && it["visitedAt"] != null } && calls.map { it["threadId"].str() }.containsAll(ids.toList())
            }
            stage.until("rows") { stage.sees("Products") }
            stage.rest(600)
            stage.menu("Baskets")
            stage.triage("mark-read")
            stage.press("Mark as read")
            visited("Baskets")
            stage.rest(650)
            stage.menu("Shipping")
            stage.press("Select")
            stage.rest(550)
            stage.press("Accounts")
            stage.press("More actions")
            stage.rest(500)
            stage.press("Mark as read")
            visited("Shipping", "Accounts")
            stage.rest(750)
            assertTrue("Mark as read" in stage.offers("Products"))
            stage.pull("Products", 385f, 20f)
            visited("Products")
            assertTrue(stage.opened.isEmpty())
        }
    }
}

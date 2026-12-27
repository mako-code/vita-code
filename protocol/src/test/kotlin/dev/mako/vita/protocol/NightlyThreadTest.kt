package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What newer servers say about a thread, and what older ones leave out. */
class NightlyThreadTest {
    @Test
    fun `finds a dotted capital I however it is stored`() {
        fun at(text: String, query: String) = findOccurrences(text, query).map { it.first to it.last - it.first + 1 }
        assertEquals(listOf(0 to 2, 3 to 1), at("I\u0307 \u0130", "\u0130"))
        assertEquals(listOf(0 to 9, 10 to 8), at("I\u0307stanbul \u0130stanbul", "istanbul"))
        assertEquals(listOf(0 to 12), at("I\u0307zmir şehri", "izmir şehri"))
        assertEquals(listOf(0 to 3, 4 to 2), at("I\u0307z iz", "I\u0307z"))
        assertEquals(listOf(4 to 5), at("see a.b(c) and", "A.B(C"))
        assertEquals(emptyList<Pair<Int, Int>>(), at("anything", "  "))
    }

    @Test
    fun `a footnote mark in the words of a picture is no footnote`() {
        fun spans(source: String) = (parseMarkdown("$source\n\n[^1]: one\n[^2]: two").first() as? MdBlock.Paragraph)?.text.orEmpty()
        val both = spans("Look ![a [^2]](i.png) there [^1]")
        assertEquals(listOf("1"), both.filter { it.note }.map { it.text })
        assertEquals("a [^2]", both.single { it.image != null }.text)
        assertEquals(2, spans("Look ![a [^1]][missing] there [^2]").count { it.note })
    }

    private fun message(intent: String?, status: String) = FeedEntry.Message(
        "m", 0, "r", "user", "x", emptyList(), streaming = false, updatedAt = 0,
        row = TimelineRow(visibility = "local", sourceThreadId = "t", sourceItemId = "i", item = TurnItem(id = "i", type = "user_message", threadId = "t", ordinal = 1, status = status, updatedAt = 0, inputIntent = intent)),
    )

    @Test
    fun `a message says when it never went out`() {
        assertEquals(MessageDelivery.Failed, messageDelivery(message("queued_turn", "failed")))
        assertEquals(MessageDelivery.Failed, messageDelivery(message("steer", "failed")))
        assertEquals(MessageDelivery.Cancelled, messageDelivery(message("promoted_queued_to_steer", "cancelled")))
        assertEquals("a stopped turn did get its message", MessageDelivery.Delivered, messageDelivery(message("turn_start", "cancelled")))
        assertEquals(MessageDelivery.Unread, messageDelivery(message("steer", "pending")))
        assertEquals(MessageDelivery.Delivered, messageDelivery(message("steer", "completed")))
    }

    private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject
    private val shell = ThreadShell("t", "p", "x", ModelSelection("i", "m"), createdAt = 0)

    @Test
    fun `the closest origin counts, and an older server names none`() {
        val launched = json("""{"launchedFrom":{"threadId":"boss","environmentId":"mini","title":"Plan"}}""")
        assertEquals(ThreadOrigin(ThreadOrigin.Kind.Launched, ThreadReference("boss", "mini", "Plan")), threadOrigin(shell, launched))
        assertEquals(ThreadOrigin.Kind.Fork, threadOrigin(shell.copy(lineage = Lineage("a", "fork")), launched)?.kind)
        assertEquals(ThreadOrigin.Kind.SideChat, threadOrigin(shell.copy(lineage = Lineage("a", "fork", sideChat = true)), launched)?.kind)
        assertEquals(ThreadReference("d", "mini", "Far"), threadOrigin(shell.copy(delegatedFrom = ThreadRef("mini", "d", "Far")), json("{}"))?.thread)
        assertNull(threadOrigin(shell, json("{}")))
        assertNull(threadOrigin(null, json("{}")))
    }

    @Test
    fun `an entry names the thread that stopped, answered or is meant`() {
        fun item(more: String) = WireJson.decodeFromJsonElement(TurnItem.serializer(), json("""{"id":"i","threadId":"t","runId":"r","ordinal":1,"status":"completed","updatedAt":"2026-12-22T10:00:00Z",$more}"""))
        val asked = item(""""type":"run_interrupt_request","stoppedBy":{"threadId":"boss"}""")
        val result = item(""""type":"run_interrupt_result"""")
        assertEquals("boss", stoppedBy(ThreadState(items = listOf(asked, result)), result)?.threadId)
        assertNull(stoppedBy(ThreadState(items = listOf(result)), result))
        assertEquals("boss", item(""""type":"user_input_request","answeredBy":{"threadId":"boss"}""").answeredBy?.threadId)
        assertEquals(listOf("a", "b"), item(""""type":"notification","threads":[{"threadId":"a","title":"One"},{"threadId":"b"}]""").threads.map { it.threadId })
    }

    private fun working(id: String, run: String = "r1") = shell.copy(id = id, status = "running", latestRunId = run, activeRunId = run)
    private fun idle(id: String, run: String = "r1") = shell.copy(id = id, status = "completed", latestRunId = run, latestRunCompletedAt = 1_000)

    @Test
    fun `notices threads that ended, also between two looks`() {
        val finished = FinishedThreads()
        assertEquals("the first list tells nothing", emptyList<String>(), finished.next(listOf(working("a"), idle("b")), 0))
        assertEquals(setOf("a", "new"), finished.next(listOf(idle("a"), idle("b"), idle("new")), 0).toSet())
        assertEquals(emptyList<String>(), finished.next(listOf(idle("a"), idle("b")), 0))
        assertEquals("another run began and ended", listOf("b"), finished.next(listOf(idle("a"), idle("b", "r2")), 0))
        finished.next(listOf(working("a", "r2")), 0)
        finished.next(emptyList(), 0)
        assertEquals("it was off the list", listOf("a"), finished.next(listOf(idle("a", "r2")), 0))
    }

    @Test
    fun `settled, sleeping and paused threads are left alone`() {
        val finished = FinishedThreads()
        finished.next(listOf(working("a"), working("b"), working("c")), 0)
        val asks = working("c").copy(pendingGuestMessageCount = 1)
        assertEquals(emptyList<String>(), finished.next(listOf(idle("a").copy(settledOverride = "settled"), idle("b").copy(snoozedUntil = 9_000, snoozedAt = 2_000), asks), 5_000))
        assertEquals(listOf("c"), finished.next(listOf(idle("c")), 5_000))
        val many = FinishedThreads().apply { next(List(20) { working("t$it") }, 0) }
        assertEquals(8, many.next(List(20) { idle("t$it").copy(latestRunCompletedAt = it.toLong()) }, 0).also { assertEquals("t19", it.first()) }.size)
    }
}

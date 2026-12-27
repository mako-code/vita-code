package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

private const val Row = """{"latestRunId":"r1","latestRunCompletedAt":"${StandInMac.Then}"}"""

private fun item(thread: String, id: String, command: String) =
    """{"id":"i$id","type":"approval_request","threadId":"$thread","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"$id","requestKind":"command","prompt":${JsonPrimitive(command)}}"""

private fun asks(thread: String, id: String, command: String) = """"runtimeRequests":[{"id":"$id","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
    "visibleTurnItems":[{"visibility":"local","sourceThreadId":"$thread","sourceItemId":"i$id","item":${item(thread, id, command)}}]"""

/** What comes under the finger after an answer waits to be read, whoever shows it. */
internal class RequestPlacesTest : StandInTest() {
    private fun Stage.stands() {
        val from = android.os.SystemClock.uptimeMillis()
        until("it has stood there") { android.os.SystemClock.uptimeMillis() - from > 610 }
    }

    private fun answered() = mac.asked("runtime-request.respond").map { it["requestId"].str() to it["decision"].str() }

    @Test fun `a second tap answers nothing that only just came`() = with(stage) {
        // A child's approval stands over the message box, where the thread's own request was a moment ago.
        var child by mutableStateOf<TurnItem?>(null)
        val children = mutableListOf<String>()
        mac.thread("t", Row, "{${StandInMac.Running},${asks("t", "a", "git status")}}")
        show {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                ChatDock(host.id, "t", host.thread("t"), remember { NowState() }, above = {
                    child?.let { item -> RequestCard(item, "Test Mac") { children += "${item.requestId} $it" } }
                })
            }
        }
        until("its own request") { sees("git status") }
        tap("Allow once")
        until("answered") { answered() == listOf("a" to "accept") }
        mac.thread("t", Row, "{${StandInMac.Running}}")
        until("it is gone") { !sees("git status") }
        child = WireJson.decodeFromString(TurnItem.serializer(), item("k", "k1", "rm -rf ~/Documents"))
        until("the child's request") { sees("rm -rf ~/Documents") }
        tap("Allow once")
        turn(200)
        assertEquals("The second tap came before anybody could read", emptyList<String>(), children)
        stands()
        tap("Allow once")
        until("the child's answer") { children == listOf("k1 accept") }

        // The next child takes the place of the first.
        child = WireJson.decodeFromString(TurnItem.serializer(), item("k", "k2", "git push --force"))
        until("the next child") { sees("git push --force") }
        tap("Allow once")
        turn(200)
        assertEquals(1, children.size)
        stands()
        tap("Decline")
        until("its answer") { children == listOf("k1 accept", "k2 decline") }

        // On a page with several cards, the one below moves up when the one above leaves with its answer.
        mac.thread("u", Row, "{${StandInMac.Running},${asks("u", "b", "git fetch")}}")
        mac.thread("v", Row, "{${StandInMac.Running},${asks("v", "c", "sudo rm -rf /")}}")
        var cards by mutableStateOf(listOf("u", "v"))
        show { Column { cards.forEach { id -> key(id) { RequestAnswer(host.id, id) {} } } } }
        until("both cards") { sees("git fetch") && sees("sudo rm -rf /") }
        stands()
        tap("Allow once", first = true)
        until("the first is answered") { answered().last() == "b" to "accept" }
        cards = listOf("v")
        until("it is gone") { !sees("git fetch") }
        tap("Allow once")
        turn(200)
        assertEquals("The second tap was meant for the card that left", "b" to "accept", answered().last())
        stands()
        tap("Allow once")
        until("the second answer") { answered().last() == "c" to "accept" }
    }
}

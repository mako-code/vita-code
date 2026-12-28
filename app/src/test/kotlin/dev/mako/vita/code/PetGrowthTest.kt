package dev.mako.vita.code

import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.grow.GrowthStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.OneMessageMs
import dev.mako.vita.protocol.play.get
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What somebody does in the app reaches the pet, each thing once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetGrowthTest {
    /** As if the last message had been written [ms] earlier. The store goes by the clock on the wall, which no test can move. */
    @Suppress("UNCHECKED_CAST")
    private fun Phone.ages(ms: Long) {
        val kept = GrowthStore::class.java.getDeclaredField("_growth").apply { isAccessible = true }.get(graph.growth) as MutableStateFlow<Growth>
        kept.update { growth -> growth.copy(today = growth.today!!.let { it.copy(lastMessage = it.lastMessage!! - ms) }) }
    }

    @Test
    fun `answering, reading and writing count, each once`() = workday().use { mac ->
        with(Phone()) {
            graph.prefs[PlayPrefs.pet] = Pet.Nook
            fun count(count: Count) = graph.growth.growth.value[count]
            val ended = Instant.now().minusSeconds(600)
            val row = """"title":"Sort the invoices","status":"completed","latestRunId":"r1","latestRunCompletedAt":"$ended","updatedAt":"$ended""""
            val said = """{${StandInMac.Finished},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"sort","sourceItemId":"a","item":{"id":"a","threadId":"sort","runId":"r1","ordinal":2,"status":"completed","updatedAt":"$ended","type":"assistant_message","text":"They are sorted by date now."}}]}"""
            mac.thread("sort", "{$row}", said)
            val host = join(mac)
            until("what is asked") { sees("rm -rf build dist") }
            turn(1_500)
            assertEquals(0, count(Count.Messages))
            tap("Allow once")
            until("the answer counts") { count(Count.Answers) == 1 }

            follow("vitacode://threads/${host.id}/sort")
            until("the answer", 8_000) { sees("sorted by date") }
            // The read delay runs on the main looper. Advance it by exactly one second, even on a busy host.
            idle(1_000)
            assertEquals("not before it was in sight for a while", 0, count(Count.Reads))
            until("the turn counts as read") { turn(500); count(Count.Reads) == 1 }

            type("Now the same for the settings page")
            tap("Send")
            until("the message counts") { count(Count.Messages) == 1 }
            // Within 20 seconds of the last one any message would be one with it, also one that is taken for somebody else's. So that one is made older.
            ages(OneMessageMs)
            // The computer's list says now that somebody wrote there. The store looks at the lists every five seconds and keeps what it has seen.
            fun known() = graph.growth.growth.value.seen[Deed.Message.name].orEmpty().size
            val before = known()
            mac.thread("sort", """{$row,"latestUserMessageAt":"${Instant.now()}","latestUserAuthoredMessageAt":"${Instant.now()}"}""", said)
            until("the list was looked at") { known() > before }
            assertEquals("it is the one from here", 1, count(Count.Messages))
            // Another thread, written in at the computer. The one from here is still as old as it was made.
            mac.thread("done2", """{"title":"Round prices","status":"completed","latestUserMessageAt":"${Instant.now()}","latestUserAuthoredMessageAt":"${Instant.now()}"}""")
            until("what was written at the computer counts") { turn(500); count(Count.Messages) == 2 }
            assertTrue(graph.growth.growth.value.pets.getValue("nook").total > 0)
            end()
        }
    }
}

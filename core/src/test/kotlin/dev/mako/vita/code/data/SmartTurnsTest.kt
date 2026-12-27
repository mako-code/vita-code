package dev.mako.vita.code.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartTurnsTest {
    /** Begins everything given, and lets it end by name. */
    private class Desk(private val scope: kotlinx.coroutines.CoroutineScope) {
        val turns = SmartTurns()
        val begun = ArrayList<String>()
        private val ends = HashMap<String, CompletableDeferred<Unit>>()
        fun want(name: String, feature: SmartFeature) = scope.async(start = CoroutineStart.UNDISPATCHED) { turns.take(feature) { begun += name; CompletableDeferred<Unit>().also { ends[name] = it }.await() } }
        suspend fun end(name: String) { ends.getValue(name).complete(Unit); repeat(5) { yield() } }
    }

    @Test
    fun `what the user asked for goes first`() = runBlocking {
        with(Desk(this)) {
            want("recap 1", SmartFeature.Recap); want("recap 2", SmartFeature.Recap); want("summary", SmartFeature.Summary)
            want("polish", SmartFeature.Polish); want("reply", SmartFeature.Reply)
            assertEquals(listOf("recap 1", "polish"), begun)
            end("recap 1")
            assertEquals("both places are the user's", listOf("recap 1", "polish", "reply"), begun)
            end("polish")
            assertEquals("a notification before a recap", listOf("recap 1", "polish", "reply", "summary"), begun)
            end("reply")
            assertEquals("the app itself takes one place", 4, begun.size)
            end("summary"); end("recap 2")
            assertTrue(turns.free())
        }
    }

    @Test
    fun `a line of progress never waits, and one given up leaves no gap`() = runBlocking {
        with(Desk(this)) {
            want("recap", SmartFeature.Recap)
            assertFalse(turns.free())
            assertTrue(runCatching { turns.take(SmartFeature.Progress) { } }.exceptionOrNull() is SmartBusy)
            val waits = want("another", SmartFeature.Recap)
            waits.cancel(); repeat(5) { yield() }
            end("recap")
            assertTrue(turns.free())
            // One whose turn comes at the very moment it is given up gives it back.
            val first = want("a", SmartFeature.Recap)
            val second = want("b", SmartFeature.Recap)
            first.cancel(); launch { second.cancel() }; repeat(10) { yield() }
            assertTrue(turns.free())
            want("polish", SmartFeature.Polish); assertTrue(turns.free()); want("reply", SmartFeature.Reply); assertFalse(turns.free())
            end("polish"); end("reply")
        }
    }
}

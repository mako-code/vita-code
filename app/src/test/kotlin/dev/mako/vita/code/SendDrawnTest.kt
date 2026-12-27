package dev.mako.vita.code

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A message that is sent while rows fold, come or change their place. What is looked at is what is drawn, see [Drawn]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SendDrawn {
    /** One chat for each of [moments]. In [before] is what happens until Send, in [during] what happens in each picture after it. */
    internal fun scenes(name: String, moments: List<Int>, turns: Int = 5, keys: Boolean = true, before: Phone.(LongTalk, StandInMac, Still, Int) -> Unit, during: Phone.(LongTalk, StandInMac, Int, Int) -> Unit = { _, _, _, _ -> }) = StandInMac().use { mac ->
        val wrong = ArrayList<String>()
        with(Phone()) {
            val host = join(mac)
            for ((round, moment) in moments.withIndex()) {
                val talk = LongTalk(mac, turns = turns, window = 6, page = 1, id = "t$round") { 1 }
                opens(host, "a${turns - 1}x0", talk.id)
                if (keys) { keyboard(1_000); animate(400) }
                val still = Still(this)
                // A turn that worked, so that there is something to fold.
                sendsStill(still, "s1", "drawn-$name-$moment-first")
                talk.runs("rg -n toRow home"); talk.writes("a${turns}x0 One."); still.frames(60)
                still.doing = "$name, $moment"
                type("s2 Reply only with the word two"); animate(300); still.frame()
                still.goes = { true }
                before(talk, mac, still, moment)
                val film = Film(this, "drawn-$name-$moment", columns = 12, scale = 0.22f)
                sendNow(); still.flying = "s2"
                repeat(170) { at -> during(talk, mac, moment, at); still.frame(); if (at in (if (name == "next") 40..111 else 0..71) && at % 2 == 0) film.shot("$at") }
                film.save(); val seen = still.looked; still.flying = null
                println("SENT $name $moment: ${still.jumps.size} wrong in $seen pictures, at ${still.now?.marks}")
                // One in the queue has no bubble.
                if (seen < 60 && !talk.queues) wrong += "$name $moment: only $seen pictures of the bubble"
                still.jumps.forEach { println("JUMP $name $moment: ${it.take(420)}") }
                // When a message goes into the queue the page is at its end again at once. SendQueuedTest looks at that.
                still.jumps.filter { !talk.queues || "drawn wrong" in it }.take(2).forEach { wrong += it.take(900) }
                still.close()
                mac.away = false
                keyboard(0)
                back(0)
                animate(1_100)
            }
            end()
        }
        assertEquals("${wrong.size} wrong\n${wrong.joinToString("\n")}\n", 0, wrong.size)
    }
}

class SendDrawnFoldTest : SendDrawn() {
    @Test fun `from the picture in which a turn ends until it is folded the bubble stays whole`() =
        scenes("fold", listOf(0, 1, 4, 8, 16, 30, 60, 100), before = { talk, _, still, moment -> talk.ends(); still.frames(moment) })
}

class SendDrawnShortTest : SendDrawn() {
    @Test fun `the same in a chat that does not fill the page, without a keyboard`() =
        scenes("short", listOf(0, 4, 16, 40, 60), turns = 1, keys = false, before = { talk, _, still, moment -> talk.ends(); still.frames(moment) })
}

class SendDrawnWorkTest : SendDrawn() {
    @Test fun `a message to somebody who works stays whole, also when the work ends meanwhile`() =
        scenes("work", listOf(0, 6, 14, 30, 60, 200), before = { talk, _, _, moment -> talk.slow = if (moment == 200) 10 else 150; talk.placed = 60 }, during = { talk, _, moment, at -> if (at == moment) talk.ends() })
}

class SendDrawnQueueTest : SendDrawn() {
    @Test fun `a message that waits, and one that does not wait for long`() =
        scenes("queue", listOf(4, 20, 50, 200), before = { talk, _, _, _ -> talk.queues = true }, during = { talk, _, moment, at -> if (at == moment) talk.ends(); if (at == moment + 20) runCatching { talk.begins() } })
}

class SendDrawnNextTest : SendDrawn() {
    /** Tens and ones still vary the gap until the next turn and until the message gets its place.
     * Hold the dispatch reply for a known number of frames. A wall clock delay here made the
     * overlap with the preceding answer depend on the speed and load of the test machine. */
    @Test fun `a message that waited stays whole when its turn begins just after the end of the one before`() {
        val acknowledgeAt = mapOf(12 to 0, 14 to 5, 16 to 10, 19 to 14, 34 to 16, 38 to 17, 88 to 24)
        lateinit var release: CountDownLatch
        lateinit var queued: CountDownLatch
        scenes("next", acknowledgeAt.keys.toList(), turns = 1, keys = false, before = { talk, mac, _, _ ->
            talk.queues = true
            talk.placeless = true
            talk.slow = 0
            val start = CountDownLatch(1).also { release = it }
            val ready = CountDownLatch(1).also { queued = it }
            val dispatch = mac.answers.getValue("message.dispatch")
            mac.answers["message.dispatch"] = { input ->
                check(start.await(10, TimeUnit.SECONDS)) { "Dispatch was never released" }
                dispatch(input).also { ready.countDown() }
            }
        }, during = { talk, _, moment, at ->
            val ends = 40
            if (at == acknowledgeAt.getValue(moment)) release.countDown()
            if (at == ends) {
                check(queued.await(10, TimeUnit.SECONDS)) { "Message never reached the queue" }
                talk.writes(" And that is all.")
                talk.ends()
            }
            if (at == ends + moment / 10) talk.begins(alone = true)
            if (at == ends + moment / 10 + moment % 10) talk.stands()
        })
    }
}

class SendDrawnBackTest : SendDrawn() {
    @Test fun `a message that is sent just as the connection comes back stays whole`() =
        scenes("back", listOf(0, 2, 10, 25, 50), before = { talk, mac, still, _ ->
            mac.away = true; still.until("it is gone") { graph.environments.connections.value!!.first().link.value != Link.Online }
            still.frames(20); talk.ends()
        }, during = { _, mac, moment, at -> if (at == moment) mac.away = false })
}

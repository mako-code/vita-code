package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ReadLine
import dev.mako.vita.code.data.ReadPlace
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.ThreadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnreadAnswerTest : ReturnStage() {
    @Test fun `an answer that nobody has seen opens where it begins, with the way to the latest`() = with(stage) {
        val state = longChat(3); val asked = state.runs.last().requestedAt!!
        show(listOver(state, asked), state); turn(600)
        assertEquals("the beginning is at the top", answerPart(3, 1), top().first); assertTrue("${top()}", top().second < ReturnTop + 60)
        assertTrue(places(answerPart(3, 14)).isEmpty()); assertTrue(Latest in words())
        tap(Latest, wait = 1_800); assertTrue(places(answerPart(3, 14)).isNotEmpty())

        // The saved chat is older, and its list too. What comes is the news.
        val before = longChat(2)
        begin(listOver(before, asked, live = false), ThreadState(), ThreadPhase.Opening)
        phase(ThreadPhase.Saved); state(before.copy(live = false), wait = 700)
        phase(ThreadPhase.Live); state(state, wait = 900)
        assertEquals(answerPart(3, 1), top().first); assertTrue("${top()}", top().second < ReturnTop + 60)

        // One that fits on the page is at its end, and that is followed.
        val short = Script(ReturnBegan).apply { turn("Question 1"); say(answerPart(1, 1)); done(); turn("Question 2"); say(answerPart(2, 1)); done() }
        show(listOver(short.state(), short.state().runs.last().requestedAt!!), short.state()); assertTrue(sees(answerPart(2, 1)))
        short.turn("Question 3"); short.say((1..14).joinToString("\n\n") { answerPart(3, it) }, streaming = true)
        state(short.state(), wait = 1_500); assertTrue("${words()}", places(answerPart(3, 14)).isNotEmpty())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadAnswerTest : ReturnStage() {
    @Test fun `with the setting it opens at the last message, one that was read opens at its end, and one that ends in sight moves nothing`() = with(stage) {
        val state = longChat(3); val asked = state.runs.last().requestedAt!!
        graph.prefs[DevicePrefs.openAtLastMessage] = true
        show(listOver(state, asked), state); turn(600)
        assertTrue("the question is at the top", places("Question 3").any { it.top > ReturnTop && it.top < ReturnTop + 120 })
        again(listOver(state, asked), state, place = ReadPlace(listOf(ReadLine("mi2#3", 0)), entry = "mi2", run = "r1", turn = "r2", over = true)); turn(900)
        assertTrue("also for whoever had read further up", places("Question 3").any { it.top > ReturnTop && it.top < ReturnTop + 120 })
        graph.prefs[DevicePrefs.openAtLastMessage] = false
        show(listOver(state, Long.MAX_VALUE), state); turn(600); assertTrue(places(answerPart(3, 14)).isNotEmpty())

        val works = longChat(3, works = true)
        show(Script.shell(), works); turn(600)
        set(listOver(state, asked)); state(state, wait = 1_500)
        assertTrue("whoever is there stays at the end", places(answerPart(3, 14)).isNotEmpty()); assertFalse(Latest in words())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnreadBeforePlaceTest : ReturnStage() {
    @Test fun `a new answer counts more than the place, and what was read of the turn itself counts more than its beginning`() = with(stage) {
        val state = longChat(4); val asked = state.runs.last().requestedAt!!
        val before = ReadPlace(listOf(ReadLine("mi2#3", 0)), entry = "mi2", run = "r1", turn = "r3", over = true)
        show(listOver(state, asked), state)
        again(listOver(state, asked), state, place = before); turn(900)
        assertEquals("the new answer", answerPart(4, 1), top().first)
        again(listOver(state, asked), state, place = before.copy(turn = "r4", over = false)); turn(900)
        assertEquals("somebody read while it was written", answerPart(1, 4), top().first)
    }
}

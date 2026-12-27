package dev.mako.vita.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AloudControllerTest {
    private class Sound(val text: String, val from: Int?, val speed: Float, private val fluid: Boolean, private val seekable: Boolean) : AloudPlayback {
        val log = ArrayList<String>()
        val start = CompletableDeferred<Unit>()
        val end = CompletableDeferred<Unit>()
        override val word = MutableStateFlow<IntRange?>(null)
        override val level = flowOf(0.5f)
        override fun play() { log += "play"; start.complete(Unit) }
        override fun pause() { log += "pause" }
        override fun stop() { log += "stop" }
        override suspend fun started() = start.await()
        override suspend fun finished() = end.await()
        override fun seek(at: Int) = seekable.also { if (it) log += "seek $at" }
        override fun setSpeed(speed: Float) = fluid.also { if (it) log += "speed $speed" }
        fun say(word: String) { this.word.value = text.indexOf(word).let { it until it + word.length } }
    }

    private class Maker(limit: Int = 32_000, leadsIn: Boolean = true, private val fluid: Boolean = false, private val seekable: Boolean = false) {
        val sounds = ArrayList<Sound>()
        var gate: CompletableDeferred<Unit>? = null
        val asked = ArrayList<Triple<String, Int?, Float>>()
        val voice = AloudVoice(limit, leadsIn) { text, from, speed ->
            asked += Triple(text, from, speed)
            gate?.await()
            Sound(text, from, speed, fluid, seekable).also { sounds += it }
        }
        val last get() = sounds.last()
    }

    private fun speech(markdown: String) = aloudSpeech(parseMarkdown(markdown), true)

    private fun TestScope.controller() = AloudController(backgroundScope) { it.message.orEmpty() }

    private fun TestScope.read(controller: AloudController, id: String, markdown: String, maker: Maker, from: (AloudSpeech) -> Int? = { 0 }) {
        controller.start(id, maker.voice, 1f, from) { speech(markdown) }
        runCurrent()
    }

    @Test
    fun `a new reading replaces one that was still being made`() = runTest {
        val controller = controller()
        val slow = Maker().apply { gate = CompletableDeferred() }
        val quick = Maker()
        read(controller, "1", "first", slow)
        read(controller, "2", "second", quick)
        slow.gate!!.complete(Unit)
        runCurrent()
        assertTrue(slow.sounds.isEmpty())
        assertEquals(AloudState("2", AloudStatus.Playing), controller.state.value)
        quick.last.end.complete(Unit)
        runCurrent()
        assertEquals(AloudState(), controller.state.value)
        assertEquals("stop", quick.last.log.last())
    }

    @Test
    fun `the button reads, cancels, stops and resumes`() = runTest {
        val controller = controller()
        val maker = Maker().apply { gate = CompletableDeferred() }
        assertEquals(AloudAction.Read, controller.state.value.action("1"))
        read(controller, "1", "reply", maker)
        assertEquals(AloudAction.Cancel to AloudAction.Read, controller.state.value.let { it.action("1") to it.action("2") })
        maker.gate!!.complete(Unit)
        runCurrent()
        assertEquals(AloudAction.Stop, controller.state.value.action("1"))
        controller.pause()
        assertEquals(AloudAction.Resume, controller.state.value.action("1"))
        controller.resume()
        assertEquals(AloudAction.Stop, controller.state.value.action("1"))
        controller.stop()
        runCurrent()
        assertEquals(listOf("play", "pause", "play", "stop"), maker.last.log.distinctRuns())
    }

    /** Stopping twice is harmless. */
    private fun List<String>.distinctRuns() = filterIndexed { index, word -> index == 0 || this[index - 1] != word }

    @Test
    fun `a pause holds while speech is made and across pieces`() = runTest {
        val controller = controller()
        val maker = Maker(limit = 12).apply { gate = CompletableDeferred() }
        read(controller, "1", "One two. Three four.", maker)
        controller.pause()
        maker.gate!!.complete(Unit)
        runCurrent()
        assertEquals(emptyList<String>(), maker.last.log)
        assertEquals(AloudStatus.Paused, controller.state.value.status)
        controller.resume()
        runCurrent()
        assertEquals(AloudStatus.Playing, controller.state.value.status)
        controller.pause()
        maker.last.end.complete(Unit)
        runCurrent()
        assertEquals(listOf("One two.", "Three four."), maker.sounds.map { it.text })
        assertEquals(AloudStatus.Paused to emptyList<String>(), controller.state.value.status to maker.last.log)
    }

    @Test
    fun `marks the spoken word in its block, across pieces`() = runTest {
        val controller = controller()
        val maker = Maker(limit = 12)
        val markdown = "One **two**.\n\nThree four."
        read(controller, "1", markdown, maker)
        maker.last.say("two")
        runCurrent()
        assertEquals(AloudPlace(0, 4, 7), controller.place.value)
        maker.last.end.complete(Unit)
        runCurrent()
        maker.last.say("four")
        runCurrent()
        assertEquals(AloudPlace(1, 6, 10), controller.place.value)
        controller.stop()
        assertNull(controller.place.value)
    }

    @Test
    fun `begins at a picked word with its sentence for context, where the voice can`() = runTest {
        val text = "Read the plan. Then ship the build."
        val controller = controller()
        val streams = Maker()
        read(controller, "1", text, streams) { it.text.indexOf("ship") }
        assertEquals("Then ship the build." to 5, streams.last.text to streams.last.from)
        val phone = Maker(leadsIn = false)
        read(controller, "1", text, phone) { it.text.indexOf("ship") }
        assertEquals("ship the build." to null, phone.last.text to phone.last.from)
        // With nothing left to read, nothing is.
        read(controller, "1", text, phone) { null }
        assertEquals(AloudState(), controller.state.value)
    }

    @Test
    fun `seeks in the sound when the time is known, else reads again`() = runTest {
        val text = "Read the plan. Then ship the build."
        val controller = controller()
        val known = Maker(seekable = true)
        read(controller, "1", text, known)
        controller.seek(text.indexOf("ship"))
        assertEquals("seek 20", known.last.log.last())
        // The sound begins after its lead-in, so what is before that has to be made.
        read(controller, "1", text, known) { it.text.indexOf("ship") }
        controller.seek(text.indexOf("Then"))
        runCurrent()
        assertEquals(listOf(null, 5, null), known.asked.map { it.second })
        val unknown = Maker()
        read(controller, "1", text, unknown)
        controller.seek(text.indexOf("ship"))
        runCurrent()
        assertEquals(listOf("Read the plan. Then ship the build.", "Then ship the build."), unknown.sounds.map { it.text })
    }

    @Test
    fun `a tapped word is read at once, also after a pause`() = runTest {
        val text = "Read the plan. Then ship the build."
        for (seekable in listOf(true, false)) {
            val controller = controller()
            val maker = Maker(seekable = seekable)
            read(controller, "1", text, maker)
            controller.pause()
            controller.seek(text.indexOf("ship"))
            runCurrent()
            assertEquals("time known: $seekable", AloudStatus.Playing to "play", controller.state.value.status to maker.last.log.last())
        }
    }

    @Test
    fun `a new speed goes on from the current word and keeps a pause`() = runTest {
        val controller = controller()
        val fluid = Maker(fluid = true)
        read(controller, "1", "One two three.", fluid)
        controller.setSpeed(1.5f)
        assertEquals("speed 1.5", fluid.last.log.last())

        val fixed = Maker(leadsIn = false)
        read(controller, "2", "One two three.", fixed)
        fixed.last.say("two")
        runCurrent()
        controller.pause()
        controller.setSpeed(1.25f)
        runCurrent()
        assertEquals(Triple("two three.", null, 1.25f), fixed.asked.last())
        assertEquals(AloudStatus.Paused to emptyList<String>(), controller.state.value.status to fixed.last.log)
        controller.resume()
        runCurrent()
        assertEquals(AloudStatus.Playing, controller.state.value.status)
    }

    @Test
    fun `a speed picked while speech is made applies to it`() = runTest {
        val controller = controller()
        val maker = Maker().apply { gate = CompletableDeferred() }
        read(controller, "1", "Short one.\n\nSecond part.", maker) { it.text.indexOf("Second") }
        controller.setSpeed(1.5f)
        runCurrent()
        assertEquals(Triple("Second part.", null, 1.5f), maker.asked.last())
    }

    @Test
    fun `says why it could not be read`() = runTest {
        val controller = controller()
        controller.start("1", AloudVoice(100, true) { _, _, _ -> throw IllegalStateException("No voice") }, 1f) { speech("reply") }
        runCurrent()
        assertEquals(AloudState("1", AloudStatus.Failed, "No voice"), controller.state.value)
        val maker = Maker()
        read(controller, "1", "reply", maker)
        maker.last.end.completeExceptionally(IllegalStateException("Broke off"))
        runCurrent()
        assertEquals("Broke off", controller.state.value.error)
        assertEquals("stop", maker.last.log.last())
    }

    @Test
    fun `follows what is read without pulling the reader back`() {
        val line = { top: Int -> AloudSpan(top.toFloat(), 20f) }
        assertEquals(0f, aloudFollow(line(500), 1_000f, null)!!, 0f)
        assertEquals(500f, aloudFollow(line(900), 1_000f, null)!!, 0f)
        assertEquals(-600f, aloudFollow(line(-200), 1_000f, null)!!, 0f)
        assertNull(aloudFollow(line(900), 1_000f, 1_000))
        assertNull(aloudFollow(line(1_200), 1_000f, 9_000))
        assertEquals(500f, aloudFollow(line(900), 1_000f, 9_000)!!, 0f)
        assertEquals(listOf(AloudAway.Above, null, AloudAway.Below), listOf(-30, -10, 1_001).map { aloudAway(line(it), 1_000f) })
    }
}

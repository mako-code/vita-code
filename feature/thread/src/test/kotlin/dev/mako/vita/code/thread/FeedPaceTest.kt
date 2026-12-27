package dev.mako.vita.code.thread

import android.app.Application
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a chat works out while an answer comes in, some forty words a second. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeedPaceTest {
    private val stage = ThreadStage()
    private val scope = CoroutineScope(Dispatchers.Default)
    @After fun close() { scope.cancel(); stage.end() }

    private fun chat(words: Int) = Script(Began).apply { turn("Go on"); ran("true"); say("See :codex-nothing and" + " more".repeat(words), streaming = true) }.state()

    private fun until(what: String, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ready()) { check(System.currentTimeMillis() < end) { what }; Thread.sleep(2) }
    }

    @Test fun `its lines are made a few times a second and the last word is never left out`() = with(stage) {
        show(Script.shell(), chat(0))
        val model = FeedModel(host)
        val made = CopyOnWriteArrayList<FeedView>()
        scope.launch { model.run(graph.context, colors) }
        scope.launch { model.view.collect { made += it } }
        fun said() = (model.view.value.lines.lastOrNull { it is Line.Block } as? Line.Block)?.block?.plainText.orEmpty().split(" more").size - 1
        until("the first") { model.view.value.streamingId != null }
        Thread.sleep(300)
        val before = made.size
        val from = System.nanoTime()
        for (words in 1..80) { state(chat(words), wait = 0); Thread.sleep(12) }
        until("the last word") { said() == 80 }
        val ran = (System.nanoTime() - from) / 1e9
        assertTrue("${made.size - before} in $ran s", (made.size - before) / ran < 17)

        // What somebody touches does not wait for that.
        Thread.sleep(300)
        state(chat(81), wait = 0)
        until("at once") { said() == 81 }

        // It is asked for all the time, for how it feels.
        val id = model.view.value.streamingId!!
        assertTrue(model.markdownOf(id)!!.endsWith(" more"))
        assertSame("the answer was read once", model.markdownOf(id), model.markdownOf(id))
    }

    private companion object { val Began = System.currentTimeMillis() - 60_000 }
}

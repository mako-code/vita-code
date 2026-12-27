package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ReadAloudSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Which place in the chat is meant by the words somebody selected. Each test has its own class, since Compose keeps one dispatcher for each process. */
abstract class PassagesTest {
    protected val link = "https://github.com/owner/repo/pull/12"

    internal class Chat(val stage: ThreadStage, val model: FeedModel) {
        val host get() = stage.host
        private val blocks = model.view.value.lines.filterIsInstance<Line.Block>()
        fun see(words: String) { val key = blocks.single { words in it.block.plainText }.key; model.inSight = { listOf(key) } }
        fun id(words: String) = blocks.single { words in it.block.plainText }.messageId
    }

    internal fun chat(test: Chat.() -> Unit) {
        val stage = ThreadStage()
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val state = Script().apply {
                turn("Go on")
                for (at in 1..20) say("Answer $at speaks of the list once.")
                say("I pushed it, see $link for the rest.")
                say("Here is twice and later twice again.")
            }.state()
            stage.show(Script.shell(), state)
            val model = FeedModel(stage.host)
            scope.launch { model.run(RuntimeEnvironment.getApplication(), stage.colors) }
            repeat(200) { if (model.view.value.lines.none { it is Line.Block && "twice again" in it.block.plainText }) stage.turn(30) }
            Chat(stage, model).test()
        } finally {
            scope.cancel()
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuotedLinkTest : PassagesTest() {
    @Test
    fun `a passage with a link in it is quoted`() = chat {
        val draft = host.graph.drafts.open(Drafts.thread(host.environmentId, host.threadId))
        // What a selection over a link gives has the mark of its site in it.
        see("I pushed it")
        host.quote(model, "see \u2060$link for")
        stage.turn(300)
        assertEquals("no complaint", emptyList<String>(), stage.toasts)
        assertTrue(draft.string, "github.com" in java.net.URLDecoder.decode(draft.string, "UTF-8"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuotedWordTest : PassagesTest() {
    @Test
    fun `a common word is quoted from what is in sight`() = chat {
        // A common word: the one in sight is offered, and where none is, the newest are.
        see("Answer 20 speaks")
        host.quote(model, "the list")
        assertTrue("the one that was selected is there: ${stage.words()}", stage.sees("…Answer 20 speaks of the list once.…"))
        stage.goBack()
        see("Answer 3 speaks")
        host.quote(model, "the list")
        assertTrue("${stage.words()}", stage.sees("…Answer 3 speaks of the list once.…"))
        assertTrue("with the newest", "…Answer 20 speaks of the list once.…" in stage.words())
        assertFalse("not with older ones", "…Answer 4 speaks of the list once.…" in stage.words())
        stage.goBack()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadFromHereTest : PassagesTest() {
    @Test
    fun `reading begins at the words in sight`() = chat {
        // Reading begins at the words in sight.
        host.graph.prefs[DevicePrefs.readAloud] = ReadAloudSettings(provider = "system", backgroundPlayback = false)
        fun reads(words: String): String? {
            host.graph.aloud.stop()
            stage.turn(200)
            host.readFrom(model, model.view.value, words)
            stage.turn(200)
            return host.graph.aloud.messageId
        }
        see("Answer 17 speaks")
        assertEquals(id("Answer 17 speaks"), reads("the list"))
        model.inSight = { emptyList() }
        assertEquals("the newest where none is in sight", id("Answer 20 speaks"), reads("the list"))
        see("I pushed it")
        assertEquals("over a link", id("I pushed it"), reads("see \u2060$link for"))
        see("twice again")
        assertEquals("which one is asked", null, reads("twice"))
        assertTrue("${stage.words()}", stage.sees("Which one?"))
    }
}

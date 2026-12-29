package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.ThreadState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivateFeedTest {
    @Test fun `large cached conversations leave space for the previous one`() {
        val tiny = FeedView()
        val file = FeedView(messageChars = 800_000)
        val steps = FeedView(lines = List(3_000) { Line.Earlier("earlier:$it", null) })
        assertEquals(1, tiny.cacheSlots)
        assertTrue(file.cacheSlots > tiny.cacheSlots)
        assertTrue(steps.cacheSlots > tiny.cacheSlots)
        assertTrue(steps.cacheSlots + file.cacheSlots <= 6)
    }

    @Test fun `a newly paired computer cannot display the previous pairing's cached chat`() = with(ThreadStage()) {
        try {
            val chat = Script(System.currentTimeMillis() - 1_000).apply {
                turn("The old account")
                say("Only the previous account should see this")
                done()
            }.state()
            show(Script.shell(), chat)
            val cached = FeedModel(host).view.value
            assertTrue("the current pairing can reopen from memory", cached.lines.isNotEmpty())
            assertTrue(cached.messageChars >= "Only the previous account should see this".length)
            val old = host
            runBlocking { graph.environments.remove(old.environmentId) }
            begin(Script.shell(), ThreadState(), ThreadPhase.Opening, old.environmentId)
            assertEquals(old.environmentId, host.environmentId)
            assertEquals(old.threadId, host.threadId)
            assertTrue("the new pairing shows no previous text while loading", FeedModel(host).view.value.lines.isEmpty())
            assertTrue("the old pairing has let go of its copy", FeedModel(old).view.value.lines.isEmpty())
        } finally {
            end()
        }
    }
}

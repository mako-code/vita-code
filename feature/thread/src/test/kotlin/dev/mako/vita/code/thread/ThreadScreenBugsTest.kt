package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadPhase
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h320dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadScreenBugsTest {
    private val stage by lazy { ThreadStage(font = 2f) }

    @After fun close() = stage.end()

    @Test
    fun `a refused or missing chat can be retried in a short window`() = with(stage) {
        begin(Script.shell(), Script().state(), ThreadPhase.Opening)
        failSync()
        turn(1800)
        assertTrue("offer another read", sees("Try again"))
        scroll(3000f)
        assertTrue("unavailable conversations can be retried", places("Try again").any { it.height > 0 && it.bottom <= root.height })
        shot("thread-read-short")
        failSync(null)
        turn(400)
        assertTrue("Try again" !in words())

        // After retry the computer can answer that the thread is gone. That has its own recovery.
        phase(ThreadPhase.Missing)
        turn(700)
        assertTrue("missing conversation can be retried", sees("Try again"))
        scroll(3000f)
        shot("thread-read-missing")
        assertTrue("${places("Try again")}", places("Try again").any { it.height > 0 && it.bottom <= root.height })
    }
}

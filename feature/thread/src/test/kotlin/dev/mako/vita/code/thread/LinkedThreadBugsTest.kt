package dev.mako.vita.code.thread

import android.app.Application
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkedThreadBugsTest {
    @Test
    fun `retry remains reachable after a long initial error`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            stage.over = { LinkedThreadSheet(LinkedTarget(stage.host.environmentId, "remote", "far", "Remote", "Thread"), stage.host.connection) { } }
            stage.turn(500)
            line.refuse(line.asked("peerLinks.subscribeThread").single(), "Cannot read this thread. ".repeat(200))
            assertTrue(stage.sees("Try again"))
            stage.scroll(50000f)
            assertTrue(stage.places("Try again").any { it.height > 0f })
        } finally {
            stage.end()
        }
    }
}

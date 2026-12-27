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
class LinkedNameBugsTest {
    @Test
    fun `a long computer name leaves space to read and connect`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val target = LinkedTarget(stage.host.environmentId, "remote", "far", "Remote ".repeat(400), "Thread")
            stage.over = { LinkedThreadSheet(target, stage.host.connection) { } }
            stage.turn(500)
            line.refuse(line.asked("peerLinks.subscribeThread").single(), "Offline")
            assertTrue(stage.sees("Offline"))
            assertTrue(stage.places("Connect to interact").any { it.height > 0f })
            stage.tap("Connect to interact")
            line.answer(line.asked("peerLinks.pairClient").single(), json("""{"type":"credential","credential":"test","urls":[]}"""))
            stage.turn(700)
            assertTrue(stage.words().any { it.startsWith("This phone can’t reach") })
            for (label in listOf("Offline", "Connect to interact")) {
                assertTrue("$label is visible", stage.places(label).any { it.height > 0f })
            }
        } finally {
            stage.end()
        }
    }
}

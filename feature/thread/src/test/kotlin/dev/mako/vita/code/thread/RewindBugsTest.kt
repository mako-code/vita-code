package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.protocol.CheckpointFile
import dev.mako.vita.protocol.RewindPoint
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RewindBugsTest {
    @Test
    fun `restoring many files keeps both choices visible in landscape`() {
        val stage = ThreadStage()
        try {
            val shell = Script.shell()
            stage.show(shell.copy(threads = shell.threads.mapValues { it.value.copy(worktreePath = "/work") }), Script.working().state())
            val files = List(30) { CheckpointFile("file-$it") }
            stage.host.askBack(RewindPoint("c", "s", true, files, 2, "r"), "Go back to before this message?", "Two messages", { "Go back and restore files" }, "Going back") { _, _, _ -> }
            stage.turn(900)
            stage.tap("Also restore the files")
            for (label in listOf("Go back and restore files", "Cancel")) {
                assertTrue("$label is visible", stage.places(label).any { it.height > 0f })
            }
        } finally {
            stage.end()
        }
    }
}

package dev.mako.vita.code.thread

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentsBugsTest {
    @Test
    fun `a long error leaves room to reload subagent work`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val method = "orchestration.getNativeChildWork"
            stage.host.openNativeWork()
            stage.turn(900)
            val error = "Could not read the transcript. ".repeat(120)
            line.refuse(line.asked(method).single(), error)
            stage.turn(900)
            assertTrue(stage.sees(error))
            assertTrue("Reload is visible", stage.places("Reload").any { !it.isEmpty })
            stage.tap("Reload")
            assertEquals(2, line.asked(method).size)
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentTranscriptBugsTest {
    @Test
    fun `a tool input grows past twenty lines`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            fun height(lines: Int): Float {
                val input = (1..lines).joinToString("\n")
                val call = """{"name":"write","input":${kotlinx.serialization.json.JsonPrimitive(input)}}"""
                line.answer(line.asked("orchestration.getNativeChildWork").last(), json("""{"children":[{"conversationId":"c","steps":[{"type":"tool","toolCalls":[$call]}]}]}"""))
                stage.turn(900)
                return stage.places("write $input").single().height
            }
            stage.host.openNativeWork()
            stage.turn(900)
            val before = height(20)
            stage.tap("Reload")
            assertTrue(height(21) > before)
        } finally {
            stage.end()
        }
    }
}

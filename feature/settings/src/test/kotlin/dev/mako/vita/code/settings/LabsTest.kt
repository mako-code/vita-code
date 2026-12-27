package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.testing.json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LabsTest {
    private fun labs(capabilities: String, act: ToolStage.() -> Unit) {
        val tool = ToolMac()
        tool.mac.config = JsonObject(tool.mac.config + json("""{"environment":{"capabilities":$capabilities}}"""))
        val stage = ToolStage("/${SettingsPages.Labs}", tool)
        stage.act()
        stage.end(); tool.close()
    }

    @Test fun `deleting old steps is offered by computers that can, and says what is lost`() {
        labs("{}") { assertFalse("an older one never hears of it", says("Delete old steps")) }
        labs("""{"deleteOldToolCalls":true}""") {
            assertTrue(says("Delete old steps") && says("Deletes for good") && says("Turning it off brings nothing back."))
            val switch = nodes().last { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().firstOrNull()?.text == "Studio Mac" && node.config.getOrNull(SemanticsActions.OnClick) != null }
            switch.config[SemanticsActions.OnClick].action!!()
            until("it was sent") { heard("server.updateSettings").isNotEmpty() }
            assertEquals(json("""{"patch":{"deleteOldToolCalls":true}}"""), heard("server.updateSettings").single())
        }
    }

    @Test fun `the note about experiments stays away once it was put away`() = labs("{}") {
        assertTrue(says("Features here are still being built."))
        touch("Dismiss")
        until("it is gone") { !says("Features here are still being built.") }
        assertTrue(page.graph.prefs[LabsNoteRead])
    }

    @Test fun `a computer that answers with an error is to be restarted, not woken`() {
        val resources = RuntimeEnvironment.getApplication().resources
        fun steps(status: Int?, connect: Boolean = false) = diagnose(Link.Retrying(1, LinkProblem({ "Mac has a problem right now." }, LinkPart.Machine, LinkTrouble.Other, overConnect = connect, status = status, traceId = "trace-500")), "Mac", true, "1", "2", resources)!!
        assertEquals(listOf("Restart T3 Code on Mac. A full disk there can be the reason, too."), steps(500).steps)
        assertTrue("500" in steps(500).facts.map { it.second } && "trace-500" in steps(500).facts.map { it.second })
        assertTrue(steps(500, connect = true).help!!.endsWith("#t3-code-on-the-host-returned-an-error"))
        assertTrue(steps(null).steps.first().startsWith("Make sure Mac is awake"))
    }
}

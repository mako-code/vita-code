package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskEditorBugsTest {
    @Test fun `a long refusal leaves room to edit and save again`() {
        ToolMac().use { tool ->
            tool.mac.streams += "scheduledTasks.subscribe"
            tool.mac.answers["scheduledTasks.subscribe"] = {
                json("""{"timeZone":"UTC","tasks":[{"id":"t","title":"Look","prompt":"Look at it","enabled":true,"projectId":"p","runtimeMode":"full-access","interactionMode":"default",
                    "modelSelection":{"instanceId":"codex","model":"m"},"workspaceStrategy":{"type":"root"},"schedule":{"type":"interval","everyMs":3600000}}]}""")
            }
            tool.mac.answers["scheduledTasks.upsert"] = { throw Refusal("TaskError", "Cannot save this task. ".repeat(100)) }
            with(ToolStage("/${SettingsPages.Tasks}/edit/t", tool)) {
                try {
                    until("the form") { field("Name") != null }
                    touch("Save")
                    until("the refusal") { says("Cannot save") }
                    page.turn(60)
                    assertTrue("name visible", (field("Name")?.boundsInRoot?.height ?: 0f) > 0)
                    assertTrue("save visible", (row("Save")?.boundsInRoot?.height ?: 0f) > 0)
                } finally {
                    end()
                }
            }
        }
    }
}

package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun checkGroupStart(multiple: Boolean) = StandInMac().use { mac ->
    val method = "orchestration.launchThread"
    mac.config = json("""{"settings":{"threadGroupsEnabled":true},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
    val group = json("""{"id":"g","name":"Designs","icon":{"kind":"emoji","emoji":"🎨"}}""")
    if (multiple) mac.projects = mac.projects + mac.projects.single()
        .replace("\"p\"", "\"b\"").replace("Shop", "Library").replace("/shop", "/library")
    val project = if (multiple) "b" else "p"
    mac.thread("item1", """{"title":"Design 1","group":$group}""")
    mac.thread("item2", """{"title":"Design 2","group":$group,"projectId":"$project"}""")
    mac.answers[method] = { json("{}") }
    with(Phone()) {
        try {
            join(mac)
            until("group heading", 8_000) { sees("Designs") }
            turn(520)
            hold("Designs")
            until("group shortcut", 5_000) { sees("New thread in Designs") }
            turn(380)
            if (!multiple) shot("group-start-menu")
            tap("New thread in Designs")
            if (multiple) {
                until("projects", 5_000) { sees("Library") && sees("Shop") }
                turn(300)
                shot("group-choose-project")
                tap("Library")
            }
            until("destination", 8_000) { sees("In group Designs") }
            turn(480)
            if (multiple) {
                tap("Remove")
                until("ungrouped") { !sees("In group Designs") }
            } else shot("group-start-draft")
            type("Make the toolbar fit on small phones")
            tap("Send")
            until("launch", 8_000) { mac.asked(method).isNotEmpty() }
            val start = mac.asked(method).single()
            assertEquals(project, start["projectId"].str())
            assertEquals(if (multiple) null else group, start["group"].obj())
        } finally {
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupStartTest {
    @Test fun `one project in a group starts there without asking twice`() = checkGroupStart(multiple = false)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupDestinationTest {
    @Test fun `choose one project and remove the group before sending`() = checkGroupStart(multiple = true)
}

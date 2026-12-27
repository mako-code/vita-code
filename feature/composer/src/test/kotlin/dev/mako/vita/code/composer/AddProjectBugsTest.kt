package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class AddProjectBugsTest : StandInTest() {
    @Test
    fun `a long repository address leaves the destination folders reachable`() = with(stage) {
        mac.answers["filesystem.browse"] = { json("""{"entries":[{"name":"target","fullPath":"/target"}]}""") }
        val address = "https://gitlab.com/" + "subgroup/".repeat(90) + "repo"
        show { AddProjectScreen(Route.AddProject(host.id, address)) }
        until("the folder lookup") { mac.asked("filesystem.browse").isNotEmpty() }; turn(600)
        readCard()
        assertTrue(words().toString(), whole("target") && place("target").height > 0)
    }
}

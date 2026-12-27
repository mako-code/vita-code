package dev.mako.vita.code.composer

import androidx.compose.runtime.mutableStateOf
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ProjectSearchBugsTest : StandInTest(make = {
    StandInMac().apply {
        projects = (1..8).map { """{"id":"p$it","title":"Project $it","workspaceRoot":"/work/$it","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
    }
}) {
    @Test
    fun `a project search can still be cleared when the computer disappears`() = with(stage) {
        val computers = mutableStateOf(listOf(host))
        show { ProjectSheet(computers.value, host.id, null, { _, _ -> }, {}, {}) }
        until("search at eight projects") { sees("Find a project") }
        type("Project 8")
        computers.value = emptyList(); turn(300)
        assertTrue(canTap("Clear search"))
        tap("Clear search")
        assertFalse(sees("Find a project") || sees("Project 8"))
    }
}

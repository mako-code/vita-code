package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class HandoffProjectsBugsTest : LongCards() {
    @Test
    fun `same named projects show their folders`() = with(stage) {
        val root = "/work/projects/" + "nested/".repeat(8)
        val projects = (1..2).joinToString { """{"id":"p$it","title":"Library","workspaceRoot":"${root}copy-$it"}""" }
        mac.answers["threadHandoff.options"] = { json("""{"options":[{"environmentId":"far","label":"Office","projectSelectionRequired":true,"projectChoices":[$projects]}]}""") }
        mac.answers["threadHandoff.start"] = { json("{}") }
        asks("v", """"type":"handoff_request","handoffStatus":"pending","environmentId":"far"""")
        until("the projects") { sees("Library") }; turn(700); shot("move-folders")
        assertTrue(sees("${root}copy-1") && sees("${root}copy-2"))
        tap("${root}copy-2"); tap("Move")
        until("it moves") { mac.asked("threadHandoff.start").isNotEmpty() }
        assertEquals("p2", mac.asked("threadHandoff.start").single()["projectId"].str())
    }
}

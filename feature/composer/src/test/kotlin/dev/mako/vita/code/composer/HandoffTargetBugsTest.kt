package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class HandoffTargetBugsTest : LongCards() {
    @Test
    fun `the only available computer still needs confirmation`() = with(stage) {
        mac.answers["threadHandoff.options"] = { json("""{"options":[{"environmentId":"near","label":"Desk","reason":"Offline"},{"environmentId":"far","label":"Office"}]}""") }
        mac.answers["threadHandoff.start"] = { json("{}") }
        asks("v", """"type":"handoff_request","handoffStatus":"pending"""")
        until("the computers") { sees("Office") }; turn(700)
        assertTrue(canTap("Move"))
        assertTrue(mac.asked("threadHandoff.start").isEmpty())
        tap("Move"); until("it moves") { mac.asked("threadHandoff.start").isNotEmpty() }
        assertEquals("far", mac.asked("threadHandoff.start").single()["environmentId"].str())
    }
}

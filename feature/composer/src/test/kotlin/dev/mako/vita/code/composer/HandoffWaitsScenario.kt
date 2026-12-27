package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** An offer to move the thread, seen from what the phone has saved. */
internal class HandoffWaitsTest : WritingTest() {
    @Test
    fun `the computers come once there is a line`() = with(stage) {
        val item = """{"id":"h1","type":"handoff_request","threadId":"v","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","handoffStatus":"pending","reason":"The other one has the simulator"}"""
        mac.thread("v", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"v","sourceItemId":"h1","item":$item}]}""")
        mac.answers["threadHandoff.options"] = { json("""{"options":[{"environmentId":"far","label":"Office Mac","projectId":"p"}]}""") }
        val saved = wait { host.thread("v").first { it.live } }
        mac.away = true; until("the line is gone") { host.link.value != Link.Online }
        show { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, "v", flowOf(saved), remember { NowState() }) } }
        until("the offer") { sees("The other one has the simulator") }; turn(500)
        assertFalse("nobody knows yet", sees("No linked computer can take this thread."))
        mac.away = false; until("it is back", 40_000) { host.link.value == Link.Online }
        until("the computer") { sees("Office Mac") }
        assertEquals("asked once", 1, mac.asked("threadHandoff.options").size)
    }
}

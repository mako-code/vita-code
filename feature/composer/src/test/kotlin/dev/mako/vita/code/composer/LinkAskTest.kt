package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An agent that wants another computer linked says how far it would like to go there. Nobody but the user chooses it. */
internal class LinkAskTest : StandInTest() {
    @Test fun `what an agent wishes is named and not chosen`() = with(stage) {
        mac.answers["peerLinks.answerRequest"] = { JsonObject(emptyMap()) }
        // The words begin with one computer and lead to another.
        val address = JsonPrimitive("http://studio.example@other.example:3773/")
        val item = """{"id":"l1","type":"link_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","linkStatus":"pending","url":$address,"requestedAccess":"full-access","reason":"To build there"}"""
        mac.thread("t", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"l1","item":$item}]}""")
        show { RequestAnswer(host.id, "t") {} }
        until("the card") { sees("The agent asked for: Full access") }
        assertTrue("the computer is named as it will be reached: ${words()}", sees("Link other.example:3773?"))
        turn(900)
        shot("link-asked")
        type("123456", into = "Pairing code")
        tap("Link")
        until("answered") { mac.asked("peerLinks.answerRequest").isNotEmpty() }
        assertEquals("approval-required", mac.asked("peerLinks.answerRequest").single()["answer"].obj()!!["access"].str())
    }
}

package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SendWhileItMovesTest : SendStays() {
    @Test fun `a chat that moves to another computer as a message goes out leads there and never to Home`() = phone { mac, talks ->
        StandInMac(id = "stand-in-2", label = "Office").use { office ->
            val host = graph.environments.connections.value!!.first(); join(office)
            Talk(office, "there", "It goes on here").apply { turn("What was said", "It goes on in the office."); tell() }
            val talk = talks.talk("moves", "It moves").apply { turn("What was said", "It begins here."); tell() }
            mac.answers["message.dispatch"] = { asked ->
                synchronized(talk) { talk.beside = ""","handoff":{"state":"departed","handoffId":"h","environmentId":"stand-in-2","label":"Office","threadId":"there"}"""; talk.starts(); talk.said(asked["text"].str()!!, asked["messageId"].str()!!); talk.ends(); talk.tell() }
                json("""{"sequence":1}""")
            }
            follow("vitacode://threads/${host.id}/moves"); until("the chat") { hears("It begins here.") }; turn(900)
            type("Sent as it goes"); turn(300); Hand(this).tap(onSend())
            repeat(190) { picture -> frame(16); assertTrue("picture $picture: ${workspace.front}", (workspace.front as? Route.Thread)?.threadId in setOf("moves", "there")) }
            until("the copy") { hears("It goes on in the office.") }
            assertEquals(Route.Thread("stand-in-2", "there"), (workspace.front as Route.Thread).copy(title = ""))
        }
    }
}

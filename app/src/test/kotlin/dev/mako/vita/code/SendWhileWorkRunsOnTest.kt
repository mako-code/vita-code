package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A turn is over and something of it goes on: a server it has started, or an agent. The end of the conversation then has a line for that. The next
 * message begins a turn with a line of its own in the same place, and two with one key ended the list, the screen with it, and led to Home.
 */
abstract class SendWhileWorkRunsOn : SendStays() {
    internal fun sends(mac: StandInMac, phone: Phone, talks: Talks, behind: String) = with(phone) {
        val host = graph.environments.connections.value!!.first()
        val talk = talks.talk("b", "Something runs on").apply { turn("Start the server", "It runs."); tell(row = behind) }
        mac.answers["message.dispatch"] = { asked -> talk.starts(); talk.said(asked["text"].str()!!, asked["messageId"].str()!!); talk.tell(row = behind); json("""{"sequence":1}""") }
        follow("vitacode://threads/${host.id}/b"); until("the chat") { hears("It runs.") }; turn(1_500)
        repeat(3) { round ->
            type("Message $round"); turn(400); Hand(this).tap(onSend())
            repeat(180) { picture ->
                frame(16)
                assertEquals("message $round, picture $picture: the screen was made anew", 0, remade)
                assertEquals("message $round, picture $picture: in front", "b", (workspace.front as? Route.Thread)?.threadId)
            }
            until("message $round is in its chat") { bubbles("Message $round") == 1 }
            talk.answers("Done with $round."); talk.ends(); talk.tell(row = behind); until("the turn is over") { hears("Done with $round.") }; turn(1_200)
        }
    }
}

class SendWhileCommandRunsOnTest : SendWhileWorkRunsOn() {
    @Test fun `a message to a chat whose command runs on after the turn stays in it`() = phone { mac, talks ->
        sends(mac, this, talks, ""","pendingBackgroundTasks":[{"taskId":"b1","kind":"command","command":"npm run dev","description":"npm run dev"}]""")
    }
}

class SendWhileAgentRunsOnTest : SendWhileWorkRunsOn() {
    @Test fun `a message to a chat whose agent runs on after the turn stays in it`() = phone { mac, talks ->
        sends(mac, this, talks, ""","pendingBackgroundTasks":[{"taskId":"a1","kind":"subagent","description":"Look through the tests"}]""")
    }
}

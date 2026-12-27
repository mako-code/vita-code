package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home lies open while two agents write. Nobody reads along, so the phone must not be told every word. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeRestTest {
    @Test
    fun `home with two agents at work follows no conversation and asks for little`() {
        val agents = listOf("a" to "Fix the login", "b" to "Draw the map")
        val mac = StandInMac("""{"wsAckWindow":4}""")
        val run = """{"id":"r1","ordinal":1,"status":"running","requestedAt":"${StandInMac.Then}","startedAt":"${StandInMac.Then}"}"""
        fun list(id: String) = """{"id":"todo","threadId":"$id","runId":"r1","ordinal":2,"status":"running","updatedAt":"${StandInMac.Then}","type":"todo_list","steps":[{"id":"s1","text":"Read the parser","status":"completed"},{"id":"s2","text":"Write the test","status":"running"}]}"""
        for ((id, title) in agents) {
            mac.thread(id, """{"title":"$title","activeRunId":"r1","latestRunId":"r1","status":"running","activityRunStatus":"running","activityRunStartedAt":"${Instant.now()}","latestRunStartedAt":"${Instant.now()}"}""", """{"runs":[$run]}""")
            mac.pages["/api/orchestration/threads/$id/bounded"] = { MockResponse.Builder().code(200).body("""{"snapshotSequence":1,"projection":{"thread":{"id":"$id"},"runs":[$run],"messages":[],"turnItems":[${list(id)}]}}""").build() }
        }
        mac.answers["orchestration.getTurnItem"] = { asked -> json("""{"item":${list(asked["threadId"].str()!!)}}""") }
        val phone = Phone()
        val writing = AtomicBoolean(true)
        val sequence = AtomicLong(10_000)
        val pen = thread(isDaemon = true) {
            var words = 0
            while (writing.get()) {
                for ((id, _) in agents) {
                    mac.push("orchestration.subscribeThread/$id", json("""{"kind":"text-delta","sequence":${sequence.incrementAndGet()},"id":"m","offset":0,"chunk":"word "}"""))
                    mac.push("orchestration.subscribeShell", json("""{"kind":"thread.patched","location":"active","sequence":${sequence.incrementAndGet()},"threadId":"$id","patch":{"updatedAt":"${Instant.now()}","latestVisibleMessage":{"id":"m","role":"assistant","text":"${"word ".repeat(words % 40)}","updatedAt":"${Instant.now()}"}}}"""))
                }
                words++
                Thread.sleep(50)
            }
        }
        try {
            phone.join(mac)
            phone.until("both agents") { agents.all { (_, title) -> phone.sees(title) } }
            phone.until("what one of them does") { phone.sees("Write the test") }
            phone.turn(1_500)
            mac.told.set(0); mac.heard.set(0)
            phone.turn(6_000)
            val told = mac.told.get() / 6.0
            val heard = mac.heard.get() / 6.0
            println("~~ Home at rest: ${"%.1f".format(told)} messages a second to the phone, ${"%.1f".format(heard)} back")
            for ((id, title) in agents) assertEquals("$title is followed", 0, mac.followed("orchestration.subscribeThread/$id"))
            // The list has forty rows a second here, of which every fourth message is acknowledged.
            assertTrue("$heard back", heard < 14)
            assertTrue("$told to the phone", told < 46)
        } finally {
            writing.set(false)
            pen.join()
            phone.end()
            mac.close()
        }
    }
}

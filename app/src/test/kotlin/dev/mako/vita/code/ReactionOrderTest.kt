package dev.mako.vita.code

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.str
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Quick taps on a reaction, on a host that takes its time. What was tapped last is what counts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReactionOrderTest {
    /** A host that keeps the reactions. It holds the first heart until it is let go, and refuses the hearts in [refused], counted from one. */
    private class Reactions(private val mac: StandInMac, private val method: String, private vararg val refused: Int) {
        val mine: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val first = CountDownLatch(1)
        private val count = AtomicInteger()
        val hearts get() = mac.asked(method).filter { it["content"].str() == "heart" }.map { it["reacted"].bool() }

        init {
            mac.answers[method] = { asked ->
                val content = asked["content"].str()!!
                if (content == "heart") {
                    val number = count.incrementAndGet()
                    if (number == 1) first.await(20, TimeUnit.SECONDS)
                    if (number in refused) throw Refusal("OperationError", "The host said no.")
                }
                if (asked["reacted"].bool() == true) mine += content else mine -= content
                json("{}")
            }
        }

        fun list(): String {
            val heart = "heart" in mine
            val rocket = if ("rocket" in mine) """,{"content":"rocket","count":1,"viewerHasReacted":true}""" else ""
            return """[{"content":"heart","count":${if (heart) 3 else 2},"viewerHasReacted":$heart}$rocket]"""
        }
    }

    private fun Phone.shows(reaction: String) = words().any { it.startsWith(reaction) }

    /** Hearts on and off again, with a rocket while the first heart is still held. */
    private fun Phone.overtake(host: Reactions) {
        press("2 reactions: heart"); tap("heart")
        press("3 reactions: heart"); tap("heart")
        press("2 reactions: heart"); tap("rocket")
        until("the rocket, which waits for no heart") { "rocket" in host.mine }
        elapsed(500)
        assertEquals("the second heart waits", listOf(true), host.hearts)
        assertTrue("all of it shows already: ${words()}", shows("2 reactions: heart") && shows("1 reaction: rocket"))
        assertFalse("nothing else waits: ${words()}", "Saving" in words())
        host.first.countDown()
        until("the second heart") { host.hearts.size == 2 }; elapsed(500)
        assertEquals(listOf(true, false), host.hearts)
        assertEquals("what was tapped last", setOf("rocket"), host.mine.toSet())
        assertTrue("${words()}", shows("2 reactions: heart") && shows("1 reaction: rocket"))
    }

    private fun StandInForge.reacts(host: Reactions) {
        mac.answers["pullRequests.activity"] = { json("""{"comments":[],"commits":[],"reactions":${host.list()}}""") }
    }

    private fun Phone.openPull() {
        go("Pull requests"); press("sam/shop number 1")
        until("the pull request") { sees("Rounds once.") && shows("2 reactions: heart") }
    }

    @Test
    fun `the last tap on a pull request counts`() {
        val forge = StandInForge()
        val host = Reactions(forge.mac, "pullRequests.setReaction")
        forge.reacts(host)
        forge.mac.use { mac -> withTestPhone { join(mac); openPull(); overtake(host) } }
    }

    @Test
    fun `the last tap on an issue counts`() {
        val forge = StandInForge()
        val host = Reactions(forge.mac, "issues.react")
        forge.mac.answers["issues.detail"] = {
            json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"90","displayKey":"#90","title":"Old endpoint goes away","url":"https://github.com/sam/shop/issues/90","state":{"category":"open","name":"Open"},"createdAt":${forge.ago(900)},"updatedAt":${forge.ago(5)},"writable":true,
                "capabilities":{"reactions":true},"viewerPermissions":{"setState":true},"states":[{"category":"open","name":"Open"},{"category":"closed","name":"Closed"}],"body":"The provider turns it off.","reactions":${host.list()}}""")
        }
        forge.mac.use { mac ->
            withTestPhone {
                join(mac)
                follow("vitacode://issues"); press("shop #90"); until("the issue") { sees("The provider turns it off.") }
                overtake(host)
            }
        }
    }

    @Test
    fun `a refused tap lets the next one through and can be tried again`() {
        val forge = StandInForge()
        val host = Reactions(forge.mac, "pullRequests.setReaction", 1, 3)
        forge.reacts(host)
        forge.mac.use { mac ->
            withTestPhone {
                join(mac); openPull()
                press("2 reactions: heart"); tap("heart")
                press("3 reactions: heart"); tap("heart")
                press("2 reactions: heart"); tap("heart")
                until("the first heart") { host.hearts.isNotEmpty() }
                host.first.countDown()
                // The first and the last are refused, and what the host holds shows again.
                until("all three") { host.hearts.size == 3 }
                assertEquals(listOf(true, false, true), host.hearts)
                until("that the last one was taken back") { shows("2 reactions: heart") }
                press("2 reactions: heart"); tap("heart")
                until("another try") { host.hearts.size == 4 && "heart" in host.mine }; elapsed(500)
                assertEquals(true, host.hearts.last())
                assertTrue("${words()}", shows("3 reactions: heart"))
            }
        }
    }
}

package dev.mako.vita.code

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every place right after the first pairing: on a computer without anything, on a very full one, and while it goes away and comes back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstMinuteTest {
    private fun Phone.walk(name: String) {
        until("the capsule", 15_000) { on("Home") && "New thread" in spoken() }
        turn(1_200); shot("$name-home"); println("$name Home: ${spoken()}")
        for (place in listOf("Pull requests", "Issues", "Usage", "Settings")) {
            go(place)
            until("$place is in front", 8_000) { on(place) }
            turn(1_200); shot("$name-${place.lowercase().replace(' ', '-')}")
            println("$name $place: ${spoken().take(24)}")
        }
        go("Home"); until("Home again", 8_000) { on("Home") }
        tap("New thread"); turn(1_500); shot("$name-new"); println("$name New: ${spoken().takeLast(20)}")
        back(); turn(600)
    }

    @Test @Config(sdk = [32], qualifiers = "w448dp-h997dp-480dpi")
    fun `an empty computer`() = StandInMac().apply { projects = emptyList() }.use { mac ->
        with(Phone()) { turn(500); join(mac); walk("empty"); end() }
    }

    @Test @Config(sdk = [34], qualifiers = "w448dp-h997dp-480dpi")
    fun `a very full computer that goes away and comes back`() = StandInMac().use { mac ->
        mac.projects = (1..60).map { """{"id":"p$it","title":"Project $it","workspaceRoot":"/Users/sam/p$it","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
        repeat(2_000) { n -> mac.thread("t$n", """{"projectId":"p${n % 60 + 1}","title":"Thread number $n","status":"completed","updatedAt":"${Instant.now().minusSeconds(n * 600L)}"}""") }
        with(Phone()) {
            turn(500)
            val host = join(mac); walk("full")
            val calm = LinkedHashSet<String>()
            repeat(3) {
                mac.away = true
                until("the link dropped") { host.link.value != Link.Online }
                // The notice runs on Android's clock. Waiting for 16 real milliseconds per
                // sample can advance several simulated frames and cross its 800 ms deadline.
                repeat(40) {
                    turn(16)
                    calm += spoken().filter(::trouble)
                }
                mac.away = false
                host.wake()
                until("back") { host.link.value == Link.Online && spoken().none(::trouble) }
                turn(300)
            }
            assertTrue("a short gap says nothing: $calm", calm.isEmpty())
            mac.away = true
            until("a long one says so", 20_000) { spoken().any(::trouble) }; elapsed(700); shot("full-away")
            println("away: ${spoken().take(14)}")
            assertTrue("once: ${spoken().filter(::trouble)}", spoken().count(::trouble) == 1)
            mac.away = false
            until("and stops saying it", 25_000) { host.link.value == Link.Online && spoken().none(::trouble) }
            assertFalse("Settings" in spoken().take(1))
            end()
        }
    }

    private fun trouble(said: String) = listOf("reach", "isn’t answering", "isn’t", "Reconnecting", "Trying", "offline", "Offline", "problem").any { it in said }
}

package dev.mako.vita.code.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.motion.LocalOnTop
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** When a computer is asked how it is doing, and when not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HealthAskingTest {
    @Before fun english() { Locale.setDefault(Locale.US); Nowhere.opened.clear() }

    @Test fun `an older computer is asked once and nothing is missing`() = StandInMac().use { mac ->
        val page = healthPage(mac)
        page.await("a question") { mac.askedHealth == 1 }
        page.pass(12.0)
        assertEquals("it said that it can't", 1, mac.askedHealth)
        assertFalse("${page.spoken()}", listOf("Processor", "Memory", "Disk", "Measured").any(page::says))
        page.end()
    }

    @Test fun `switching off a computer cancels checks and clears its route times`() = StandInMac().use { mac ->
        val path = "/.well-known/t3/environment"
        mac.pages[path] = { MockResponse(body = mac.descriptor.toString()) }
        var front by mutableStateOf(false)
        val page = healthPage(mac) { CompositionLocalProvider(LocalOnTop provides front) { EnvironmentScreen(Route.Environment(mac.id)) } }
        fun reads() = mac.visits.count { it.url.encodedPath == path }
        val milliseconds = Regex("""\d+\s*ms\b""")
        fun time() = page.spoken().any(milliseconds::containsMatchIn)
        try {
            page.pass(3.0)
            assertFalse("a covered page does not measure latency", time())
            front = true
            page.await("the connection time") { time() }
            val before = reads()
            page.press("Use this computer")
            page.await("switching off") { page.says("switched off") }
            page.pass(13.0)
            assertEquals("no request to a disabled computer", before, reads())
            assertFalse("a stale duration is misleading", time())
            page.press("Use this computer")
            page.await("fresh times after enabling") { !page.says("switched off") && time() }
        } finally {
            page.end()
        }
    }

    @Test fun `without the right to read threads it is not asked at all`() = StandInMac().says(Numbers()).use { mac ->
        mac.scopes = listOf("terminal:read")
        val page = healthPage(mac)
        page.pass(6.0)
        assertEquals(0, mac.askedHealth)
        assertFalse(page.says("Memory"))
        page.end()
    }

    @Test fun `it asks every 5 seconds, and never while the last question is open`() = StandInMac().use { mac ->
        val numbers = Numbers()
        val hold = CountDownLatch(1)
        mac.answers[Asking] = { if (mac.askedHealth == 3) hold.await(20, TimeUnit.SECONDS); numbers.next() }
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        page.pass(4.0)
        assertEquals(1, mac.askedHealth)
        page.pass(1.8)
        assertEquals(2, mac.askedHealth)
        page.pass(9.0)
        assertEquals("the third has no answer yet", 3, mac.askedHealth)
        hold.countDown()
        page.pass(6.0)
        assertEquals(4, mac.askedHealth)
        page.end()
    }

    @Test fun `nobody is asked for a page that nobody sees`() = StandInMac().says(Numbers()).use { mac ->
        var front by mutableStateOf(true)
        val page = healthPage(mac) { CompositionLocalProvider(LocalOnTop provides front) { EnvironmentScreen(Route.Environment(mac.id)) } }
        page.await("the first numbers") { page.says(Memory41) }
        front = false
        page.pass(0.5)
        val before = mac.askedHealth
        page.pass(11.0)
        assertEquals("a page lies over it", before, mac.askedHealth)
        front = true
        page.await("another question") { mac.askedHealth == before + 1 }
        page.away { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(60)); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(100); assertEquals("the app is away", before + 1, mac.askedHealth) }
        page.await("the first question back") { mac.askedHealth == before + 2 }
        page.end()
    }

    @Test fun `a connection that is back in a moment changes nothing`() = StandInMac().says(Numbers(used = 62)).use { mac ->
        val page = healthPage(mac)
        page.await("the first numbers") { page.says("Memory, 62 of 64") }
        mac.strained("""{"memory":"severe"}""")
        page.await("the strain") { page.says("Low on memory") }
        page.pass(1.5)
        val then = page.top("Ways to reach it")
        mac.away = true
        page.await("a line that is gone") { page.says("On the way to") }
        mac.away = false
        page.await("the line again") {
            assertEquals(then, page.top("Ways to reach it"))
            assertFalse(page.says("On the way to") && page.says("Connected to this device"))
            assertTrue("${page.spoken()}", page.says("Low on memory") && !page.says("Measured"))
            page.says("is right here")
        }
        page.end()
    }

    @Test fun `when the computer goes away the numbers stay and say how old they are`() = StandInMac().says(Numbers()).use { mac ->
        val page = healthPage(mac)
        page.await("the first numbers") { page.says(Memory41) }
        mac.strained("""{"memory":"severe"}""")
        page.await("the strain") { page.says("Low on memory") }
        mac.away = true
        page.await("their age") { page.says("Measured 1 min. ago") }
        assertTrue(page.says(Memory41))
        page.await("nobody knows whether it still is") { !page.says("Low on memory") }
        val before = mac.askedHealth
        page.pass(11.0)
        assertEquals(before, mac.askedHealth)
        mac.away = false
        page.await("numbers of now") { mac.askedHealth > before && !page.says("Measured") }
        page.end()
    }

}

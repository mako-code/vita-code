package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The screen goes off with Home on it, while an agent works. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutOfSightTest {
    @Test
    fun `its clocks stand still while nobody sees them, and are right when somebody does`() = StandInMac().use { mac ->
        val now = Instant.now()
        mac.thread("a", """{"title":"Fix the login","activeRunId":"r1","latestRunId":"r1","status":"running","activityRunStatus":"running","activityRunStartedAt":"$now","latestRunStartedAt":"$now"}""")
        with(Phone()) {
            join(mac)
            until("the agent") { sees("Fix the login") }
            val clock = Regex("""\d+\s?s""")
            fun seconds() = words().mapNotNull { clock.matchEntire(it.trim())?.value }
            until("its clock, among ${words()}") { seconds().isNotEmpty() }
            val before = seconds()
            // All clocks change on a whole second of the phone, so the first number can stand for nearly two.
            elapsed(2_100)
            assertNotEquals("it runs", before, seconds())
            leave()
            val left = seconds()
            elapsed(3_000)
            assertEquals("nobody sees it", left, seconds())
            come()
            until("it goes on", 2_000) { seconds() != left }
            end()
        }
    }
}

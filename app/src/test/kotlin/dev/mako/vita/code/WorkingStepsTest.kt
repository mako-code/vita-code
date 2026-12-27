package dev.mako.vita.code

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Home tells of the lists the agents keep, from what their computer sends to what a screen reader says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingStepsTest {
    @Test
    fun `a list of several steps is counted, one step alone or none is not`() = Day().use { day ->
        day.works("five", "Faster settings page", "s", 14, "Running the tests", 5, 3)
        day.works("twenty", "Search by colour", "w", 20, "Building the app", 20, 13)
        day.works("one", "New start page", "w", 3, "Comparing the pictures", 1)
        day.works("none", "Shipping for islands", "p", 2, "", 0)
        with(Phone()) {
            join(day.mac)
            until("what they do") { sees("Running the tests") && sees("Building the app") && sees("Comparing the pictures") }
            turn(1_000)
            assertTrue("${words()}", sees("3 of 5 steps") && sees("13 of 20 steps"))
            assertTrue("${words()}", !sees("0 of 1") && !sees("0 of 0"))
            end()
        }
    }
}

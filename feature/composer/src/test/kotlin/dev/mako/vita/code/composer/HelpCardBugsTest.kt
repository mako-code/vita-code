package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class HelpCardBugsTest : CardTest("2.0") {
    @Test
    fun `the second writing tool can be reached with large text`() = with(stage) {
        offer(Three); open(parts = "{${StandInMac.Finished}}")
        tap("Help with writing"); turn(700)
        val before = lies("Draft a reply").top
        readCard()
        assertTrue("the tools scroll", lies("Draft a reply").top < before)
        assertTrue(place("Draft a reply").height > 0)
    }
}

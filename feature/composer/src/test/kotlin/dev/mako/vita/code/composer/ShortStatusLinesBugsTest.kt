package dev.mako.vita.code.composer

import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w640dp-h240dp-land-420dpi")
internal class ShortStatusLinesBugsTest : StandInTest() {
    @Test
    fun `status lines leave room for sending in split screen`() = with(stage) {
        draft().setText("A reply")
        draft().notice = (1..8).joinToString("\n") { "File $it failed" }
        draft().freshSession = true
        thread(host, "t")
        until("the composer") { sees("Keep it") && sees("Send") }
        turn(700)
        assertTrue("send is in sight", whole("Send"))
        readCard()
        assertTrue("the last status action is reachable", whole("Keep it"))
    }
}

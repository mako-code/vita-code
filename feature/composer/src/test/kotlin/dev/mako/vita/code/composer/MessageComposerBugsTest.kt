package dev.mako.vita.code.composer

import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w640dp-h280dp-land-420dpi")
internal class MessageComposerBugsTest : WritingTest() {
    @Test
    fun `the command menu leaves room to send in split screen`() = with(stage) {
        thread(host, "t"); until("the box") { sees("Reply") }
        type("/"); until("commands") { sees("/model") }; turn(700)
        assertTrue("the first command", whole("/model"))
        assertTrue("send at ${lies("Send")} on a screen of height $tall", whole("Send"))
    }
}

package dev.mako.vita.code.composer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w320dp-h411dp-420dpi")
internal class RequestRoomBugsTest : StandInTest() {
    @Test
    fun `stacked approval buttons leave room to read the request in split screen`() = with(stage) {
        val chat = WaitingChat(ThreadKey(host.id, "t"), "item", "approval_request", "request")
        val dock = RequestDock(chat) {}
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f), LocalRequestDock provides dock) {
                RequestPanel("Approval", "Command", body = {
                    Text("Run this command?", Vita.type.body)
                }, actions = {
                    ButtonPair(back = { Button("Decline", it) {} }, ahead = { Button("Allow once", it) {} })
                })
            }
        }
        turn(600)
        assertTrue("the request is visible", place("Run this command?").height > 0)
        assertTrue(whole("Decline") && whole("Allow once"))
    }
}

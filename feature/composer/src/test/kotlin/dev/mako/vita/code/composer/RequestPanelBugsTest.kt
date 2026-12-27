package dev.mako.vita.code.composer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WithWave
import org.junit.Assert.assertTrue
import org.junit.Test

internal class RequestPanelBugsTest : WritingTest() {
    @Test
    fun `the title uses the waiting color of the wave`() = with(stage) {
        val chat = WaitingChat(ThreadKey(host.id, "t"), "a", "approval_request", "q")
        val waiting = Color.Magenta
        show {
            WithWave(Vita.wave.copy(colors = Vita.wave.colors.copy(waiting = waiting))) {
                CompositionLocalProvider(LocalRequestDock provides RequestDock(chat) {}) {
                    RequestPanel("Approval", "Command", body = {}, actions = {})
                }
            }
        }
        assertTrue(hasInk("Approval", waiting.toArgb()))
    }
}

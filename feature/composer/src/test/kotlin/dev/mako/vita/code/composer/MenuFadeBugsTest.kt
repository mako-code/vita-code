package dev.mako.vita.code.composer

import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ComposerTrigger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class MenuFadeBugsTest : WritingTest() {
    @Test
    fun `commands fade at the edge where more follow`() = with(stage) {
        val trigger = ComposerTrigger(ComposerTrigger.Kind.Command, "", 0, 1)
        val rows = (1..10).map { MenuRow("$it", Icons.Threads, "Command $it", "", Pick.Run("$it")) }
        var ink = 0
        show {
            ink = Vita.colors.ink.toArgb()
            MenuCard(trigger, Menu("", rows)) {}
        }
        shot("commands-fade")
        assertTrue(hasInk("Command 2", ink))
        assertFalse(hasInk("Command 5", ink))
    }
}

package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test

internal class LaterBugsTest : WritingTest() {
    @Test
    fun `a short sheet can reach the dial and confirm the time`() = with(stage) {
        var picked: Long? = null
        sheet { close ->
            Box(Modifier.heightIn(max = 220.dp)) {
                LaterSheet(host.saved.label, true, null, null, { picked = it }, close)
            }
        }
        turn(800); readCard()
        assertTrue("the last choice", whole("Choose a time") && place("Choose a time").height > 0)
        tap("Choose a time"); turn(500); readCard()
        assertTrue("the button below the dial", whole("Done") && place("Done").height > 0)
        tap("Done"); until("a time was chosen") { picked != null && !sheets.open }
    }
}

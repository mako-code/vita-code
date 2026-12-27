package dev.mako.vita.code.home

import androidx.compose.foundation.layout.Column
import dev.mako.vita.protocol.HiddenSignal
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ClosedHeadTest {
    @Test
    fun `a closed folder says what waits in it`() = HomeStage {
        Column { HiddenSignal.entries.forEach { signal -> FolderHead(FolderRow("$signal", "Folder", ProjectMark("F"), open = false, hidden = 2, signal = signal, newIn = null), onToggle = {}, onNew = {}) } }
    }.use { stage ->
        stage.watch(200)
        for (words in listOf("Needs you", "Failed", "Working", "Done")) assertTrue("$words in ${stage.words()}", words in stage.words())
    }
}

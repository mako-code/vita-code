package dev.mako.vita.code.composer

import dev.mako.vita.code.data.DraftFile
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class LocalPlayerBugsTest {
    @Test fun landscapeVideoLeavesItsControlsReachable() = with(Stage()) {
        try {
            val file = DraftFile(name = "clip.mp4", mimeType = "video/mp4", sizeBytes = 100, file = "clip")
            ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(graph.drafts.files.of(file).path), ShadowMediaPlayer.MediaInfo(60000, 0))
            sheet { PlayerSheet(file, it) }
            turn(900)
            readCard()
            for (label in listOf("Pause", "Save", "Share")) assertTrue(label, place(label).height > 0 && whole(label))
        } finally { end() }
    }
}

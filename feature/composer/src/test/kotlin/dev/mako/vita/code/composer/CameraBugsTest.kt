package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class CameraBugsTest {
    @Test fun cameraPermissionActionsFitInSplitScreen() = with(Stage()) {
        try {
            show { Box(Modifier.size(320.dp, 220.dp)) { CameraRefused(Modifier, {}, {}) } }
            readCard()
            for (label in listOf("Open settings", "Close")) assertTrue(label, place(label).height > 0 && whole(label))
        } finally { end() }
    }
}

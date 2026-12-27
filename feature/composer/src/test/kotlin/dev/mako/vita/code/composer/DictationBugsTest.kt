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
internal class DictationBugsTest {
    @Test fun audioHintSettingsStayReachableInSplitScreen() = with(Stage()) {
        try {
            show { Box(Modifier.size(320.dp, 200.dp)) { AudioHintSheet({}, {}, {}) } }
            readCard()
            assertTrue(place("Voice settings").height > 0 && whole("Voice settings"))
        } finally { end() }
    }
}

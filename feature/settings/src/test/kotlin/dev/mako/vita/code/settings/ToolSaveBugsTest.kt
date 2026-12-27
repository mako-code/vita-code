package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Column
import dev.mako.vita.code.ui.Button
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolSaveBugsTest {
    @Test fun `a long server error leaves room to retry`() = checkSheetButton("Save") {
        Column {
            ToolSaveProblem("Could not save the server. ".repeat(80))
            Button("Save") {}
        }
    }
}

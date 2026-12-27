package dev.mako.vita.code.settings

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolsBugsTest {
    @Test fun `a long server name leaves sign in reachable`() = checkSheetButton("Open the sign-in page") { ToolSignIn(it, "server".repeat(12), {}, {}) }
}

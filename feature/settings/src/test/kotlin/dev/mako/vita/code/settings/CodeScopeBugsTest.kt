package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CodeScopeBugsTest {
    @Test fun `a long project title leaves save reachable`() = checkSheetButton("Save") {
        ScopePicker(Tracker(json("""{"scopes":[{"key":"work","name":"Work"}]}""")), "Project ".repeat(30), emptyList()) {}
    }
}

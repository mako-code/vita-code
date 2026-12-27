package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.PastedSecret
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class ComposerSheetsBugsTest : StandInTest() {
    @Test
    fun `a secret can be added above the keyboard in landscape`() = with(stage) {
        mac.answers["secrets.storePasted"] = { json("""{"file":"/private/key-file"}""") }
        sheet { close -> SecretSheet(host, "t", draft(), PastedSecret("API_KEY", "example"), close) }
        turn(700); keyboard(true); readCard()
        assertTrue(whole("Add to message") && place("Add to message").height > 0)
        tap("Add to message"); until("the reference") { "API_KEY" in draft().string }
    }
}

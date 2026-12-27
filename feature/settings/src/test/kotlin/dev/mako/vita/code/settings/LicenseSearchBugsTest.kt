package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LicenseSearchBugsTest {
    @Test fun `the clear button empties a license search`() {
        val page = StrandPage { LicensesPage(null, null) }
        try {
            page.ready()
            fun field() = page.nodes().single { SemanticsActions.SetText in it.config }
            field().config[SemanticsActions.SetText].action!!(AnnotatedString("Accompanist"))
            page.turn(20)
            page.shot("license-search")
            val clear = page.nodes().single { "Clear search" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            clear.config[SemanticsActions.OnClick].action!!()
            page.turn(20)
            assertEquals("", field().config[SemanticsProperties.EditableText].text)
        } finally {
            page.end()
        }
    }
}

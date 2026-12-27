package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.theme.WavePrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How many frames the wave has, chosen on its own page out of what the screen can show. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaveRateSettingTest {
    private fun StrandPage.nodes() = semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
    private fun StrandPage.words() = nodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
    private fun StrandPage.tap(words: String) {
        nodes().last { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } }
            .let { found -> generateSequence(found) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick)?.action != null } }.config[SemanticsActions.OnClick].action!!()
        turn(60)
    }

    @After
    fun rest() { Beat.of.most = 0f }

    private fun offers(hertz: Float, vararg rates: Int) {
        Beat.of.most = hertz
        lateinit var chosen: () -> Int
        // The search opens it here, unfolded.
        val page = StrandPage(prepare = { settledMac(); chosen = { prefs[WavePrefs.rate] } }) { Settings(Spot.WaveRate.link) }
        page.ready(); page.turn(90)
        if (System.getenv("VITA_PICTURES") != null) page.shot("wave-rate-${hertz.toInt()}")
        assertEquals("nobody chose anything yet", 0, chosen())
        assertEquals("${page.words()}", rates.map { "$it a second" }, page.words().filter { it.endsWith(" a second") })
        assertTrue("Automatic" in page.words())
        page.tap("${rates.last()} a second"); assertEquals(rates.last(), chosen())
        page.tap("Automatic"); assertEquals(0, chosen())
        page.end()
    }

    @Test
    fun `a fast screen offers four, others what they can show evenly`() {
        offers(120f, 30, 40, 60, 120)
        offers(90f, 30, 45, 90)
        offers(60f, 30, 60)
    }
}

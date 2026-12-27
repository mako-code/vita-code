package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Robolectric's phone has no camera, so the page to scan on is the one without it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairLayoutTest {
    private fun StrandPage.nodes() = semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
    private fun StrandPage.word(id: Int): String = root.resources.getString(id)
    private fun StrandPage.at(words: String): Rect = nodes().first { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } || words in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }.let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    private fun StrandPage.sees(words: String) = nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } }

    @Composable
    private fun Blind() = Scanner("Connect your computer", null, false, false, null, true, {}, {}, {}, {}, {}, {}, {}, null) { Text("Studio Mac", Vita.type.body) }

    private fun StrandPage.use(block: StrandPage.() -> Unit) = try { turn(40); block() } finally { end() }

    @Test
    fun `without a camera the other ways and the computers around come before the steps`() = StrandPage { Blind() }.use {
        val note = at(word(R.string.settings_pair_camera_missing))
        val ways = listOf(R.string.settings_pair_type, R.string.settings_pair_paste, R.string.settings_pair_picture).map { at(word(it)) }
        val near = at("Studio Mac")
        val step = at(word(R.string.settings_pair_step_open))
        assertTrue("no picture before the note: $note", note.top < 200f)
        assertTrue("$note, $ways", ways.all { it.top >= note.bottom && it.bottom < 360f })
        assertTrue("$near between $ways and $step", near.top >= ways.maxOf { it.bottom } && near.bottom <= step.top)
        assertTrue("nothing asks to hold the phone over a code", sees(word(R.string.settings_pair_step_link)) && !sees(word(R.string.settings_pair_step_code)))
    }

    @Test @Config(qualifiers = "en-rUS-w800dp-h1100dp-port-mdpi")
    fun `an upright tablet has the instructions beside the alternatives`() = StrandPage { Blind() }.use {
        val step = at(word(R.string.settings_pair_step_open))
        val way = at(word(R.string.settings_pair_type))
        assertTrue("$step, $way", step.right <= way.left && at("Studio Mac").left >= 400f)
    }

    @Test @Config(qualifiers = "en-rUS-w800dp-h1100dp-port-mdpi")
    fun `large words keep one column`() = StrandPage(font = 1.5f) { Blind() }.use {
        assertTrue(at(word(R.string.settings_pair_step_open)).top >= at(word(R.string.settings_pair_type)).bottom)
    }

    @Composable
    private fun Form(typing: Boolean) = AddressForm("Connect your computer", "http://192.168.1.20:3773/", {}, "", {}, null, false, true, {}, {}, typing) {}

    @Test
    fun `above a keyboard both fields and Connect can be seen`() = StrandPage { Box(Modifier.size(411.dp, 400.dp)) { Form(typing = true) } }.use {
        val address = at(word(R.string.settings_pair_address))
        val code = at(word(R.string.settings_pair_code))
        val connect = at(word(R.string.settings_pair_connect))
        assertTrue("$address, $code, $connect", address.bottom <= code.top && code.bottom <= connect.top && connect.bottom <= 400f)
        assertFalse("the explanation made room", sees(word(R.string.settings_pair_how_typed)))
    }

    @Test
    fun `with hardly any room the field has it`() = StrandPage { Box(Modifier.size(411.dp, 170.dp)) { Form(typing = true) } }.use {
        assertFalse(sees("Connect your computer"))
        assertTrue(at(word(R.string.settings_pair_address)).bottom <= 170f)
    }

    @Test @Config(qualifiers = "en-rUS-w1100dp-h800dp-land-mdpi")
    fun `a wide form stands beside its explanation, also above a keyboard`() = StrandPage { Box(Modifier.size(1100.dp, 380.dp)) { Form(typing = true) } }.use {
        val how = at(word(R.string.settings_pair_how_typed))
        val address = at(word(R.string.settings_pair_address))
        assertTrue("$how, $address", how.right <= address.left)
        assertTrue(at(word(R.string.settings_pair_connect)).bottom <= 380f)
        assertEquals("one Connect", 1, nodes().count { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == word(R.string.settings_pair_connect) } })
    }
}

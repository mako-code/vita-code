package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.effort.EffortLevel
import dev.mako.vita.code.ui.effort.EffortSlider
import dev.mako.vita.code.ui.effort.rememberEffortState
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.glideKeys
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.theme.Vita
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a real key has the focus on can be seen, and nothing of it is there for a finger. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyLightTest {
    private var room: Showroom? = null
    @After fun end() { room?.keyboard(false); room?.end() }

    /** Where two pictures differ from top to bottom, in dp. */
    private fun differs(a: Bitmap, b: Bitmap, dp: Float): ClosedFloatingPointRange<Float>? {
        var first = -1
        var last = -1
        a.unlike(b) { y, one, two -> if ((one.indices step 3).any { one[it] != two[it] }) { if (first < 0) first = y; last = y } }
        return if (first < 0) null else first / dp..(last + 1) / dp
    }

    /** Goes with keys through two things 100 dp high, the first of them from 100 dp on. */
    private fun goes(name: String, content: @Composable () -> Unit) {
        val room = Showroom { Stand(true) { Column(Modifier.padding(top = 100.dp).fillMaxWidth()) { content() } } }.also { room = it }
        val dp = (room.root as View).resources.displayMetrics.density
        room.millis(900)
        val before = room.picture()
        room.keyboard(true)
        fun lit(): ClosedFloatingPointRange<Float>? { room.millis(900); return differs(before, room.picture(), dp) }
        fun focused() = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any { it.config.getOrNull(SemanticsProperties.Focused) == true }
        repeat(3) { if (!focused()) room.key(KeyEvent.KEYCODE_TAB) }
        assertTrue("something has the focus", focused())
        val first = lit()
        room.shot("keys-$name")
        assertTrue("the first one: $first", first != null && first.start > 90f && first.endInclusive < 205f)
        room.key(KeyEvent.KEYCODE_ENTER)
        assertEquals("it is still seen after Enter", first, lit())
        room.key(KeyEvent.KEYCODE_TAB)
        val second = lit()
        assertTrue("only the second one: $second", second != null && second.start > 195f && second.endInclusive < 310f)
        room.keyboard(false)
        assertEquals("a finger needs none of it", null, lit())
    }

    @Test fun `a row of a list`() = goes("row") { repeat(2) { Text("Row", Vita.type.row, Modifier.fillMaxWidth().touchRow { }.height(100.dp)) } }
    @Test fun `a row that can be held`() = goes("held") { repeat(2) { Text("Row", Vita.type.row, Modifier.fillMaxWidth().touchRow(onLongPress = { }) { }.height(100.dp)) } }
    @Test fun `a picture that lies over its light`() = goes("picture") { repeat(2) { Box(Modifier.fillMaxWidth().height(100.dp).touchRow(inset = 0.dp, covered = true) { }.background(Vita.colors.mint)) } }
    @Test fun `a row of settings`() = goes("settings") { Rows { ValueRow("Name", "Value", Modifier.height(94.dp)) { }; ToggleRow("Other", true, Modifier.height(94.dp)) { } } }
    @Test fun `a button`() = goes("button") {
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(20.dp)) {
            Button("Allow", Modifier.fillMaxWidth().height(80.dp)) { }
            Button("Delete", Modifier.fillMaxWidth().height(80.dp), tone = Tone.Danger) { }
        }
    }
    @Test fun `a ruler`() = goes("ruler") {
        repeat(2) { Box(Modifier.height(100.dp)) { Ruler(Scale(9, { it }, { Mark.Whole }, { null }), 4, describe = { "$it" }) { } } }
    }
    @Test fun `the slider of the effort`() = goes("effort") {
        val levels = listOf("Low", "High", "Max").map { EffortLevel(it, it) }
        repeat(2) { Box(Modifier.height(100.dp)) { EffortSlider(rememberEffortState(levels, "High") { }, "Effort") } }
    }

    /** Also the chosen one, which has the bar already. */
    @Test fun `one of a few choices`() {
        val room = Showroom { Stand(true) { Box(Modifier.padding(top = 100.dp)) { Segments(listOf("One", "Two", "Three"), 0) { } } } }.also { room = it }
        room.millis(900)
        val before = room.picture()
        room.keyboard(true)
        val seen = ArrayList<Bitmap>()
        repeat(3) { room.key(KeyEvent.KEYCODE_TAB); room.millis(900); seen += room.picture(); room.shot("keys-choice-$it") }
        assertTrue("each looks different", (seen + before).let { all -> all.indices.all { a -> (0 until a).all { b -> !all[a].sameAs(all[b]) } } })
        room.keyboard(false); room.millis(900)
        assertTrue("a finger needs none of it", room.picture().sameAs(before))
    }
    /** The bar tells what is chosen, so it goes back there. */
    @Test fun `choices that are touched as a group`() {
        val room = Showroom {
            Stand(true) {
                val glide = rememberGlide()
                Column(Modifier.padding(top = 100.dp).glideOver(glide).glideTouch(glide) { }) {
                    repeat(3) { Box(Modifier.glideKeys(glide, it) { }.glideStop(glide, it, chosen = it == 0).fillMaxWidth().height(60.dp)) }
                }
            }
        }.also { room = it }
        room.millis(900)
        val before = room.picture()
        room.keyboard(true)
        repeat(2) { room.key(KeyEvent.KEYCODE_TAB) }
        room.millis(900)
        assertTrue("the bar goes along", !room.picture().sameAs(before))
        room.keyboard(false); room.millis(900)
        assertTrue("a finger needs none of it", room.picture().sameAs(before))
    }
    @Test fun `a sign`() = goes("sign") { Column(Modifier.padding(20.dp), Arrangement.spacedBy(52.dp)) { repeat(2) { IconButton(Icons.More, "More") { } } } }
}

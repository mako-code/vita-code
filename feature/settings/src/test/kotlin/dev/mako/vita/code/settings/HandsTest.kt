package dev.mako.vita.code.settings

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.MicrophoneKind
import dev.mako.vita.code.data.RowItem
import dev.mako.vita.code.data.RowLine
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a real finger does on the pages of the settings: carrying things, twice, and only when it means to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HandsTest {
    private fun StrandPage.nodes(): List<SemanticsNode> = semantics.semanticsOwner.getAllSemanticsNodes(false).filter { it.layoutInfo.isPlaced }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun StrandPage.place(name: String): Rect = nodes().last { name in it.words() }.boundsInRoot
    private fun StrandPage.has(name: String) = nodes().any { name in it.words() }

    private class Finger(val page: StrandPage, var at: Offset) {
        private val down = SystemClock.uptimeMillis()
        fun send(action: Int) { MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x, at.y, 0).let { page.root.dispatchTouchEvent(it); it.recycle() }; page.turn(1) }
        init { send(MotionEvent.ACTION_DOWN) }
        fun rest(ms: Int) = apply { page.turn(ms / 16) }
        fun by(x: Float, y: Float, steps: Int = 14) = apply { val from = at; repeat(steps) { at = from + Offset(x, y) * ((it + 1f) / steps); send(MotionEvent.ACTION_MOVE) } }
        fun up() { send(MotionEvent.ACTION_UP); page.turn(50) }
    }

    /** Brings what is called [name] into the upper part of the page. */
    private fun StrandPage.bring(name: String) {
        // Also for what lies below the screen already, where its visible part would be nothing.
        fun top() = nodes().last { name in it.words() }.positionInRoot.y
        repeat(30) {
            if (has(name) && top() in 200f..(root.height * 0.55f)) return
            nodes().first { it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }.config[SemanticsActions.ScrollBy].action!!(0f, if (has(name) && top() < 200f) -300f else 300f)
            turn(25)
        }
    }

    private fun StrandPage.microphones() = microphoneOrder(graph.prefs[DevicePrefs.microphones]).map { it.kind }
    private fun grip(name: String) = "Reorder $name"

    @Test
    fun `a row is carried to its place, and then once more`() {
        val page = StrandPage(prepare = { settledMac() }) { Settings(SettingsPages.Voice) }
        page.ready()
        val names = page.nodes().flatMap { it.words() }.filter { it.startsWith("Reorder") || it.startsWith("Move") }.distinct()
        assertEquals("$names", 3, names.size)
        page.bring(names[1])
        val before = page.microphones()
        val high = page.place(names[1]).center.y - page.place(names[0]).center.y
        fun order() = names.sortedBy { page.place(it).top }
        Finger(page, page.place(names[0]).center).rest(600).by(0f, high * 1.02f).up()
        assertEquals(listOf(before[1], before[0], before[2]), page.microphones())
        assertEquals(listOf(names[1], names[0], names[2]), order())
        // The same row again: it lies under the finger all the way.
        val finger = Finger(page, page.place(names[0]).center).rest(600).by(0f, high * 1.02f)
        assertEquals("the row is where the finger is", finger.at.y, page.place(names[0]).center.y, high * 0.2f)
        assertEquals("and the others have made room", listOf(names[1], names[2], names[0]), order())
        finger.up()
        assertEquals(listOf(before[1], before[2], before[0]), page.microphones())
        page.end()
    }

    @Test
    fun `reading on over the grips carries nothing`() {
        val page = StrandPage(prepare = { settledMac() }) { Settings(SettingsPages.Voice) }
        page.ready()
        val names = page.nodes().flatMap { it.words() }.filter { it.startsWith("Reorder") || it.startsWith("Move") }.distinct()
        page.bring(names[1])
        val before = page.microphones()
        for (rests in listOf(0, 64)) for (way in listOf(-260f, 220f)) {
            page.bring(names[1])
            Finger(page, page.place(names[1]).center).rest(rests).by(8f, way).up()
            assertEquals("after $rests ms, by $way", before, page.microphones())
        }
        page.end()
    }

    @Test
    fun `a finger that stops the moving page lifts nothing`() {
        val page = StrandPage(prepare = { settledMac(); prefs[DevicePrefs.threadRowLayout] = ThreadRowLayout.Default.stored() }) { Settings(Spot.RowLines.link) }
        page.ready(); page.bring("Hidden")
        val before = page.layout()
        // Thrown, and then stopped by a finger that rests on a chip and goes on from there.
        val chip = page.place("Subagents")
        repeat(3) {
            Finger(page, Offset(500f, 1_900f)).by(0f, if (it % 2 == 0) -500f else 500f, steps = 4).send(MotionEvent.ACTION_UP)
            val finger = Finger(page, chip.center.copy(y = page.nodes().filter { node -> node.words().any { word -> word in setOf("Subagents", "Issues", "Branch", "Project", "Title") } }.map { node -> node.boundsInRoot.center.y }.minByOrNull { y -> kotlin.math.abs(y - chip.center.y) } ?: chip.center.y)).rest(700)
            finger.by(0f, -200f).up()
            assertEquals(before, page.layout())
            page.bring("Hidden")
        }
        page.end()
    }

    private fun StrandPage.layout() = ThreadRowLayout.resolve(graph.prefs[DevicePrefs.threadRowLayout])
    private fun ThreadRowLayout.lineOf(item: RowItem) = RowLine.entries.first { line -> this[line].any { it.item == item } }

    @Test
    fun `a chip is carried to another line, and that does not undo what was chosen before`() {
        val page = StrandPage(prepare = { settledMac(); prefs[DevicePrefs.threadRowLayout] = ThreadRowLayout.Default.stored() }) { Settings(Spot.RowLines.link) }
        page.ready(); page.bring("Hidden")
        val was = page.layout()
        assertEquals("$was", RowLine.Hidden, was.lineOf(RowItem.Subagents))
        // Touched once before, so that what is carried later was made before the choice.
        Finger(page, page.place("Subagents").center).rest(700).by(0f, page.place("Middle").center.y + 90f - page.place("Subagents").center.y).up()
        assertEquals(RowLine.Middle, page.layout().lineOf(RowItem.Subagents))
        // By its menu, or as TalkBack does it.
        page.nodes().first { "Issues" in it.words() || it.children.any { child -> "Issues" in child.words() } && it.config.getOrNull(SemanticsActions.CustomActions) != null }
            .let { node -> generateSequence(node) { it.parent }.first { it.config.getOrNull(SemanticsActions.CustomActions) != null } }.config[SemanticsActions.CustomActions].first { it.label == "Move to Top" }.action()
        page.turn(20)
        assertEquals(RowLine.Top, page.layout().lineOf(RowItem.Issues))
        val finger = Finger(page, page.place("Subagents").center).rest(700)
        finger.by(0f, page.place("Bottom").center.y + 90f - finger.at.y)
        page.turn(4)
        assertTrue("the chip is seen where it would land", page.place("Subagents").center.y < page.place("Hidden").top)
        finger.up()
        assertEquals("the one that was carried", RowLine.Bottom, page.layout().lineOf(RowItem.Subagents))
        assertEquals("and the one that was chosen before", RowLine.Top, page.layout().lineOf(RowItem.Issues))
        page.end()
    }

    @Test
    fun `two rulers that run at the same time both arrive`() {
        val page = StrandPage(prepare = { settledMac() }) { Settings(SettingsPages.Wave) }
        page.ready(); page.bring("Speed")
        val rulers = page.nodes().filter { it.config.getOrNull(SemanticsActions.SetProgress) != null }
        fun ruler(name: String) = rulers.first { name in it.words() }.config[SemanticsActions.SetProgress].action!!
        ruler("Height")(16f); ruler("Speed")(4f)
        page.turn(120)
        val waves = page.graph.prefs[WavePrefs.waves].at(null)
        assertEquals(16 to 4, waves.height to waves.speed)
        page.end()
    }

    @Test
    fun `the light of polishing gets colors of its own, and the wave keeps its own`() {
        val page = StrandPage(prepare = { settledMac(); prefs[WavePrefs.waves] = WaveSettings(WaveChoice(WaveSet.Gold)) }) { Settings(Spot.PolishColors.link) }
        page.ready()
        fun waves() = page.graph.prefs[WavePrefs.waves]
        fun tap(name: String) { Finger(page, page.place(name).center).up(); page.turn(40) }
        tap("Other colors")
        assertEquals("it begins as the wave is", WaveChoice(WaveSet.Gold), waves().polished)
        page.bring("Dusk"); tap("Dusk")
        assertTrue(waves().polishApart)
        assertEquals(WaveSet.Dusk to WaveSet.Gold, waves().polished.set to waves().all.set)
        page.bring("Like the wave"); tap("Like the wave")
        assertFalse(waves().polishApart)
        assertEquals("the choice is kept for the next time", WaveSet.Dusk, waves().polished.set)
        page.end()
    }
}

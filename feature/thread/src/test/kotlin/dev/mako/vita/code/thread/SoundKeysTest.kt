package dev.mako.vita.code.thread

import android.app.Application
import android.app.Instrumentation
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A sound in a conversation with a real keyboard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SoundKeysTest {
    private val stage = ThreadStage()
    private fun root(view: View): RootForTest? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { root(group.getChildAt(it)) } }
    private fun key(code: Int) { for (action in 0..1) (root(stage.root) as View).dispatchKeyEvent(KeyEvent(action, code)); stage.turn(300) }
    private fun words(node: SemanticsNode): List<String> = with(node.config) { getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    private fun focused() = root(stage.root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.flatMap(::words)

    /** How much brighter or darker the name of the sound or what is around it has become at the most, of 255. */
    private fun change(before: Bitmap, after: Bitmap): Int {
        val place = stage.places(Name).first()
        return (place.top.toInt() until place.bottom.toInt()).maxOf { y -> (place.left.toInt() until place.right.toInt()).maxOf { x -> abs((before.getPixel(x, y) shr 8 and 255) - (after.getPixel(x, y) shr 8 and 255)) } }
    }

    @Test
    fun `its name can be seen to have the focus, and keys go into its menu and back`() = try {
        stage.begin(Script.shell(), Script().apply { Script.question(this); say("Here is a tone.\n\n![Tone](${Script.Folder}/$Name)"); done() }.state(), ThreadPhase.Live)
        val tone = mediaTarget(MdBlock.Media("${Script.Folder}/$Name", "", MdMediaKind.Audio), stage.host.environmentId, "t", Script.Folder)!!
        stage.mint(tone.asset!!, AssetUrl("file:///nowhere/$Name", Long.MAX_VALUE, "1"))
        stage.turn(1_500)
        assertTrue("${stage.words()}", stage.sees(Name))
        Instrumentation().setInTouchMode(false)
        // Android tells every window that is there already, which nobody does here.
        (root(stage.root) as ViewTreeObserver.OnTouchModeChangeListener).onTouchModeChanged(false)
        stage.turn(300)
        val before = stage.seen()
        val way = ArrayList<List<String>>()
        repeat(40) { if (focused() != listOf(Name)) { key(KeyEvent.KEYCODE_TAB); way += focused() } }
        assertTrue("keys get to it: $way", focused() == listOf(Name))
        stage.shot("keys-sound")
        assertTrue("it can be seen", change(before, stage.seen()) > 120)
        stage.tap(Name, long = true)
        assertTrue("the menu has the focus: ${focused()}", focused().isNotEmpty() && Name !in focused())
        key(KeyEvent.KEYCODE_ESCAPE)
        stage.turn(900)
        assertTrue("and then it has it again: ${focused()}", focused() == listOf(Name))
    } finally {
        Instrumentation().setInTouchMode(true)
        stage.end()
    }

    private companion object { const val Name = "tone.wav" }
}

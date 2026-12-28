package dev.mako.vita.code.ui

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A menu of something without a place of its own, such as a link in a text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuBesideTest {
    private val menus = Menus()
    private lateinit var room: Showroom
    @After fun end() { if (::room.isInitialized) room.end() }
    private val view get() = room.root as View
    private val density get() = view.resources.displayMetrics.density

    private fun show() {
        room = Showroom { VitaTheme(true) { MenuHost(menus) { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) } } }
        room.millis(200)
    }

    private fun open(count: Int = 2) {
        menus.open(Menu(MenuHead("https://example.org/"), groups = listOf(List(count) { Act("Choice $it") {} })))
        room.millis(900)
    }

    /** The finger rests at [y] dp and the menu opens beneath it. */
    private fun press(y: Float, count: Int = 2) {
        val since = SystemClock.uptimeMillis()
        fun send(action: Int) = MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, 200 * density, y * density, 0).let { view.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN); room.millis(500); open(count); send(MotionEvent.ACTION_UP); room.millis(300)
    }

    /** From the first choice to the last, in dp. */
    private fun choices(): ClosedFloatingPointRange<Float> = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
        .filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.toString().isNotEmpty() && it.boundsInRoot.height < 100 * density }
        .map { it.boundsInRoot }.let { all -> all.minOf { it.top } / density..all.maxOf { it.bottom } / density }

    @Test
    fun `it opens beside the finger, below it or else above`() {
        show()
        press(300f); room.shot("beside-middle")
        choices().let { assertTrue("right below the finger: $it", it.start in 320f..420f) }
        room.back(); room.millis(700)

        press(820f); room.shot("beside-low")
        choices().let { assertTrue("over a finger that is far down: $it", it.endInclusive in 700f..800f) }
        room.back(); room.millis(700)

        press(500f, count = 9); room.shot("beside-long")
        choices().let { assertTrue("a long one takes the room there is: $it", it.start > 60f && it.endInclusive < 891f) }
    }

    @Test
    fun `without a finger it stands at the top`() {
        show()
        open(); room.shot("beside-none")
        choices().let { assertTrue("$it", it.start < 220f) }
        room.back(); room.millis(700)

        // One that was there long ago has nothing to do with it.
        press(600f); room.back(); room.millis(3_000)
        open()
        choices().let { assertTrue("$it", it.start < 220f) }
    }
}

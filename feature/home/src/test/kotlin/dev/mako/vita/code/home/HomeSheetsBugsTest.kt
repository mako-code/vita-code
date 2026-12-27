package dev.mako.vita.code.home

import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.protocol.ProjectIcon
import dev.mako.vita.protocol.ThreadGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun sheetStage(show: Navigator.() -> Unit): HomeStage {
    val sheets = SheetStack()
    return HomeStage {
        val base = LocalNavigator.current
        val navigator = object : Navigator by base {
            override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
        }
        LaunchedEffect(Unit) { navigator.show() }
        SheetHost(sheets)
    }
}

private fun HomeStage.tapButton(label: String) {
    val top = places(Regex("^$label$")).values.single()
    tap(Offset(root.width / density / 2, top + 10f))
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupSheetBugsTest {
    @Test
    fun `a group with letters can be saved in landscape`() {
        val group = ThreadGroup("g", "Drafts", ProjectIcon("monogram", text = "D", color = "blue"))
        var saved: ThreadGroup? = null
        sheetStage { editGroup(group) { saved = it } }.use { stage ->
            stage.font = 2f
            stage.watch(900)
            stage.finger(MotionEvent.ACTION_DOWN, Offset(440f, 260f))
            repeat(14) { stage.finger(MotionEvent.ACTION_MOVE, Offset(440f, 260f - 12f * (it + 1))) }
            stage.finger(MotionEvent.ACTION_UP, Offset(440f, 92f))
            stage.watch(600)
            val rose = stage.places(Regex("^Rose$")).values.single()
            val save = stage.places(Regex("^Save$")).values.single()
            assertTrue("Last color at $rose, Save at $save", rose + 48 <= save)
            stage.tapButton("Save")
            assertEquals(group, saved)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscardBugsTest {
    @Test
    fun `a long unsent task can be deleted with large text`() {
        var deleted = false
        sheetStage {
            ask(say(R.string.home_unsent_delete_ask), say(R.string.home_unsent_delete_about, "Review the changes. ".repeat(6)), say(R.string.home_delete)) { deleted = it }
        }.use { stage ->
            stage.font = 2f
            stage.watch(900)
            stage.tapButton("Delete")
            stage.watch(800)
            assertEquals(true, deleted)
        }
    }
}

package dev.mako.vita.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The shared controls in every look, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1236dp-h1100dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitPictures {
    private var chosen by mutableIntStateOf(0)
    private var size by mutableIntStateOf(12)
    private var on by mutableStateOf(true)

    @Composable
    private fun Page() = Column(Modifier.width(400.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Rows(title = "Ways to reach it") {
            listOf("This network" to "4 ms", "Tailscale" to "18 ms", "T3 Connect" to "Sign in").forEachIndexed { index, (name, value) -> ValueRow(name, value, chosen = index == chosen) { chosen = index } }
        }
        Rows {
            ToggleRow("Haptics", on) { on = it }
            ToggleRow("Settle by itself", !on, note = "Threads without news for three days leave the list") { }
            ValueRow("A name that is much too long to share its line with anything", "Everything it can say")
            ValueRow("Not now", "Offline", enabled = false) { }
            ValueRow("Sign out", danger = true) { }
        }
        Segments(listOf("System", "Light", "Dark"), chosen, Modifier.padding(horizontal = 20.dp)) { chosen = it }
        Segments(listOf("1 hour", "3 hours", "This evening", "Tomorrow", "Next week", "Until woken"), chosen, Modifier.padding(horizontal = 20.dp)) { chosen = it }
        Facts(
            listOf(
                Fact("smooth-list", "Branch"), Fact(buildAnnotatedString { withStyle(SpanStyle(Vita.colors.mint)) { append("+182 ") }; withStyle(SpanStyle(Vita.colors.rose)) { append("−40") } }, "3 files"), Fact("38%", "Context"),
            ),
            Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
        )
        Box(Modifier.background(Vita.colors.raised).padding(top = 8.dp)) {
            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                Row {
                    Figures("${14 + size / 4}", Vita.type.figure, Modifier.alignByBaseline())
                    Text("pt", Vita.type.unit, Modifier.alignByBaseline().padding(start = 6.dp), color = Vita.colors.muted)
                }
                Ruler(Scale(33, { 14 + it / 4f }, { if (it % 4 == 0) Mark.Whole else Mark.Quarter }, { if (it % 4 == 0) "${14 + it / 4}" else null }), size, describe = { "$it" }) { size = it }
            }
        }
    }

    @Test
    fun controls() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        var dark by mutableStateOf(true)
        val room = Showroom {
            Stand(dark) {
                Row(Modifier.fillMaxSize().padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Page()
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Page() }
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { Column(Modifier.verticalScroll(rememberScrollState(if (chosen == 1) 9_000 else 0))) { Page() } }
                }
            }
        }
        room.millis(400); room.shot("kit-dark")
        chosen = 1; size = 17; on = false
        room.frames(9); room.shot("kit-moving")
        room.millis(600); room.shot("kit-dark-2")
        dark = false
        room.millis(100); room.shot("kit-light")
        room.end()
    }
}

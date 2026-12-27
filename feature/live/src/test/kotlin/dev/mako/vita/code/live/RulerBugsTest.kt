package dev.mako.vita.code.live

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.live.browser.Zoom
import dev.mako.vita.code.live.terminal.TextSize
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RulerBugsTest {
    @Test
    fun `returning both rulers to their opening marks applies those values again`() {
        val sizes = mutableListOf<Float>()
        val zooms = mutableListOf<Double>()
        val scene = BarScene {
            Column {
                TextSize(10f) { sizes += it }
                Zoom(1.0) { zooms += it }
            }
        }
        try {
            fun step(by: Int) {
                val nodes = scene.owner(scene.root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                for (node in nodes) {
                    val move = node.config.getOrNull(SemanticsActions.SetProgress)?.action ?: continue
                    move(node.config[SemanticsProperties.ProgressBarRangeInfo].current + by)
                }
                scene.turn(60)
            }
            step(1)
            step(-1)
            assertEquals(listOf(10.5f, 10f), sizes)
            assertEquals(listOf(1.1, 1.0), zooms)
        } finally {
            scene.end()
        }
    }
}

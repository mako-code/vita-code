package dev.mako.vita.code.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.tour.Tour
import dev.mako.vita.code.ui.tour.TourHost
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "es-w320dp-h568dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TourBugsTest {
    @Test
    fun `the tour can be left beside a long Next label in large type`() {
        val tour = Tour().apply { aside = true }
        val room = Showroom {
            Stand(true) {
                val scope = rememberCoroutineScope()
                val graph = remember { Graph(RuntimeEnvironment.getApplication(), scope) }
                CompositionLocalProvider(LocalGraph provides graph, LocalDensity provides Density(2f, 2f)) {
                    TourHost(tour, {}, {}, {}) {}
                }
            }
        }
        val nodes = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        for (label in listOf("Salir del recorrido", "Siguiente")) {
            val words = nodes.single { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } }
            assertTrue("$label has ${words.boundsInRoot}", words.boundsInRoot.width >= 48 * 2)
        }
        room.end()
    }
}

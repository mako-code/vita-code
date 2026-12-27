package dev.mako.vita.code.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.SignSets
import dev.mako.vita.code.ui.sign.SignShapes
import dev.mako.vita.code.ui.sign.signSeed
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveSet
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Windows with every content, in every state, size and set of colors, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w460dp-h700dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WindowPictures {
    private var dark by mutableStateOf(true)

    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    @Composable
    private fun Line(content: @Composable () -> Unit) = Row(Modifier.background(Vita.colors.raised).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { content() }

    private fun both(name: String, content: @Composable () -> Unit) {
        val room = Showroom { Stand(dark) { Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } } }
        for (night in listOf(true, false)) { dark = night; room.millis(1_400); room.shot("$name-${if (night) "dark" else "light"}") }
        room.end()
    }

    private val some = listOf("Pocket" to WaveSet.Mako, "lantern" to WaveSet.Lavender, "Ember" to WaveSet.Lagoon, "Arbor" to WaveSet.Coral, "violet" to WaveSet.Dusk).map { (name, set) -> Sign(set, signSeed(name)) }

    @Test fun states() = both("window-states") {
        val faces = listOf(Face.Wave(some[0]) to some[0], Face.Wave(some[1]) to some[1], Face.Glyph("🧾") to some[2], Face.Glyph("AB") to some[4], Face.Glyph("S") to some[3], null to null)
        faces.forEachIndexed { index, (face, sign) ->
            Line { for (going in Going.entries) Box(Modifier.width(66.dp), contentAlignment = Alignment.Center) { FaceTile(face, 50.dp, going = going, key = "states-$index-$going", sign = sign) } }
        }
    }

    @Test fun sizes() = both("window-sizes") {
        for ((index, face) in listOf(Face.Wave(some[0]), Face.Glyph("🧾"), Face.Glyph("AB")).withIndex()) Line { for (size in listOf(56, 48, 36, 30, 26, 23, 18)) FaceTile(face, size.dp, going = Going.Works, key = "sizes-$index", sign = some[index]) }
        Line { repeat(SignShapes) { FaceTile(Face.Wave(Sign(WaveSet.Copper, signSeed("Vita Code", it))), 36.dp, going = Going.Shown) } }
        Line { GlyphTile("🐦", 36.dp); GlyphTile("VC", 36.dp); IconTile(Icons.Pencil, 36.dp); IconTile(Icons.Threads, 26.dp) }
    }

    @Test fun sets() = both("window-sets") {
        SignSets.chunked(2).forEach { line -> Line { line.forEach { set ->
            val sign = Sign(set, signSeed("p-${set.name}"))
            for (face in listOf(Face.Wave(sign), Face.Glyph("A"))) for (going in listOf(Going.Works, Going.Rests)) Box(Modifier.requiredSize(26.dp), contentAlignment = Alignment.Center) { FaceTile(face, 24.dp, going = going, key = "sets-$set-$going-$face", sign = sign) }
        } } }
    }
}

package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Color as Pixel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A page that comes from nowhere, as by a link: what is on it never lies on what was there. One page is all red here, and the next all blue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagesTest {
    @Test
    fun `no words on words while pages come, go and take each other's place`() {
        lateinit var stage: Stage<String>
        val room = Showroom { Stand(true) { stage = rememberStage(); StageHost(stage, root = { Box(Modifier.fillMaxSize().background(Color.Red)) }) { Box(Modifier.fillMaxSize().background(if (it == "blue") Color.Blue else Color.Red)) } } }
        room.millis(500)
        /** How many points show both, and still do two pixels below. The edge of a page is smoothed and does so in a single row. */
        fun mixed(): Int {
            val picture = room.picture()
            var both = 0
            fun shows(x: Int, y: Int) = picture.getPixel(x, y).let { Pixel.red(it) > 60 && Pixel.blue(it) > 60 }
            for (y in 0 until picture.height - 2 step 9) for (x in 0 until picture.width step 9) if (shows(x, y) && shows(x, y + 2)) both++
            return both
        }
        fun watch(what: String) = assertEquals(what, emptyList<Int>(), (0 until 70).mapNotNull { frame -> room.frames(); frame.takeIf { mixed() > 40 } })
        stage.push("blue"); watch("opening")
        stage.replace("red"); watch("giving way")
        stage.replace("blue"); watch("and back")
        stage.pop(); watch("closing")
        room.end()
    }
}

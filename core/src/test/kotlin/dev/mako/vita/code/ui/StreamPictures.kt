package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The stream alone, moment by moment, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    private fun shot(name: String, dark: Boolean = true, wide: Int = 412, high: Int = 240, at: Double = 5.0, density: Float = 2.625f, pose: WavePose.() -> Unit) {
        val stage = StrandStage().apply { width = wide * density; height = high * density; dp = density; this.dark = dark }
        val now = WavePose().apply { begin(at); WavePose.dye(waveLook(RuntimeEnvironment.getApplication(), WaveChoice(), dark).colors, dyes); pose() }
        val picture = Bitmap.createBitmap(stage.width.toInt(), stage.height.toInt(), Bitmap.Config.ARGB_8888)
        picture.eraseColor(if (dark) 0xFF181818.toInt() else 0xFFFAFAFA.toInt())
        Ribbon().draw(Canvas(picture), now, stage)
        File(folder!!, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test
    fun moments() {
        assumeTrue(folder != null)
        folder!!.mkdirs()
        fun WavePose.steps() { for (gap in listOf(1.4f, 0.7f, 1.1f)) { surge(0.75f); flow(gap) } }
        for (n in 0 until 6) shot("stream-dark-$n", at = 5.0 + n * 23.7) { lift = 0.69f; steps() }
        for (n in 0 until 2) shot("stream-quiet-$n", at = 5.0 + n * 23.7) { lift = 0f }
        for (n in 0 until 2) shot("stream-waits-$n", at = 5.0 + n * 23.7) { lift = 0.69f; call = 1f; steps() }
        for (n in 0 until 3) shot("stream-light-$n", dark = false, at = 5.0 + n * 23.7) { lift = 0.69f; steps() }
        shot("stream-light-3", dark = false, at = 28.7) { lift = 0.69f; call = 1f; steps() }
        shot("stream-close", at = 28.7, density = 3.5f) { lift = 0.93f; steps() }
        for (n in 0 until 4) shot("small-dark-$n", wide = 120, high = 58, at = 5.0 + n * 11.3) { lift = 0.85f }
        for (n in 0 until 2) shot("small-row-$n", wide = 290, high = 36, at = 5.0 + n * 11.3) { lift = 1f }
        for (n in 0 until 2) shot("small-head-$n", wide = 412, high = 83, at = 5.0 + n * 11.3) { lift = 0.55f }
        for (n in 0 until 2) shot("small-light-$n", dark = false, wide = 120, high = 58, at = 5.0 + n * 11.3) { lift = 0.85f }
    }
}

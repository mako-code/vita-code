package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

private const val Words = "can u make the settings page also fast like the list and check it on the phone pls"
private const val Clear = "Make the settings page as fast as the list, and check it on the phone."

/** Press and hold Send as a film, one picture for each 16 ms, when VITA_PICTURES names a folder. What each of them shows stands in frames.txt. */
internal abstract class HoldPictures(private val name: String, look: String = "", private val text: String = Words, /** The frames that are kept, or none for all of them. */ private val only: Set<Int> = Moments, /** So much of the screen from below, in dp. */ private val high: Int = 240) : CardTest(look) {
    private fun picture(): Bitmap = stage.window().let { root ->
        val tall = (high * root.resources.displayMetrics.density).toInt()
        Bitmap.createBitmap(root.width, tall, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it).apply { translate(0f, (tall - root.height).toFloat()) }) }
    }

    override fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    open fun prepare() = Unit

    @Test
    fun film() = with(stage) {
        val folder = File(System.getenv("VITA_PICTURES")!!, name).apply { deleteRecursively(); mkdirs() }
        graph.prefs[ComposerPrefs.holdHint] = true
        offer(Three); open(); prepare(); type(text); turn(700)
        val help = Help.of(draft(), smart, null)
        val told = StringBuilder()
        var at = 0
        fun frames(count: Int) = repeat(count) {
            turn(1)
            if (only.isEmpty() || at in only) File(folder, "%04d.png".format(at)).outputStream().use { out -> picture().compress(Bitmap.CompressFormat.PNG, 60, out) }
            told.appendLine("$at charge ${help.turn.charge.value} since ${help.turn.since}")
            at++
        }
        frames(20)
        val send = place("Send").center
        finger(MotionEvent.ACTION_DOWN, send.x, send.y); frames(46)
        finger(MotionEvent.ACTION_UP, send.x, send.y); frames(134)
        smart.finishes("polish:" + Drafts.thread(host.id, "t"), Clear); frames(100)
        File(folder, "frames.txt").writeText(told.toString())
    }
}

/** Half held, almost full, right after it let go, on its way, at work, and as it goes back into the button. */
private val Moments = setOf(43, 58, 62, 70, 86, 123, 220, 232)

internal class HoldFilmTest : HoldPictures("film", only = emptySet())
internal class HoldLightThemeTest : HoldPictures("light", "light")
internal class HoldRtlTest : HoldPictures("rtl", "rtl")
internal class HoldSlimTest : HoldPictures("slim", text = "fix it")
internal class HoldLongTest : HoldPictures("long", text = List(7) { Words }.joinToString("\n"), high = 440)
internal class HoldStillTest : HoldPictures("still", "still")
internal class HoldLargeTest : HoldPictures("large", "+w320dp-h640dp,2.0", high = 400)
internal class HoldTabletTest : HoldPictures("tablet", "+w900dp-h1200dp-mdpi")
internal class HoldOtherColorTest : HoldPictures("other") {
    override fun prepare() = with(stage) {
        graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
        graph.prefs[WavePrefs.waves] = WaveSettings(polishApart = true, polish = WaveChoice(WaveSet.Dusk))
        // The stage itself has a theme that follows no settings.
        show { VitaTheme(graph.prefs) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { ChatDock(host.id, "t", host.thread("t"), now) } } }
        turn(400)
    }
}
internal class HoldKeyboardTest : HoldPictures("keyboard", high = 620) {
    override fun prepare() = stage.keyboard(true)
}

package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.io.File
import java.util.concurrent.CountDownLatch
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From the draft that arrives to its last answer, one picture for each 16 ms, when VITA_FILM names a folder. */
abstract class GapFilm(private val light: Boolean) {
    @Test
    fun film() = writer().use { mac ->
        val folder = File(System.getenv("VITA_FILM").also { assumeTrue(it != null) }!!, if (light) "light" else "dark").apply { deleteRecursively(); mkdirs() }
        val talk = Talk(mac, "t", "Export of the orders").apply { turn("Build an export for the orders", "The export works now and all 212 tests pass. CSV opens in Excel, JSON keeps nested fields. Which one do you want, and who gets the first file?"); tell() }
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            val host = join(mac); until("Home") { sees("Export of the orders") }; turn(600)
            follow("vitacode://threads/${host.id}/${talk.id}"); until("the conversation", 12_000) { sees("212 tests") }; turn(1_500)
            var at = 0
            fun rolls(pictures: Int) = repeat(pictures) {
                frame(16)
                val root = activity.window.decorView
                val one = Bitmap.createBitmap(root.width / 2 * 2, root.height / 2 * 2, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
                File(folder, "%04d.png".format(at++)).outputStream().use { out -> one.compress(Bitmap.CompressFormat.PNG, 40, out) }
            }
            val key = Drafts.thread(host.id, talk.id)
            // It answers after so many pictures, and not after a time in which a slow computer has made only two of them.
            val asked = CountDownLatch(1)
            mac.texts.writes = { asked.await(); "Go with [CSV | Which format? | a JSON file with one entry for each order] and see that no nested field gets lost. Send the first one to [which customer? | Miller | Novak & Sons] and show me the file." }
            graph.smart.draftReply(key, ThreadKey(host.id, talk.id)); rolls(40); asked.countDown(); until("the draft") { rolls(1); "Go with" in graph.drafts.open(key).string }; rolls(110)
            val hand = Hand(this)
            fun touches(words: String) { val place = stops().last { it.says() == words }.boundsInRoot.center; hand.down(place); rolls(4); hand.up(Offset(place.x, place.y)) }
            touches("A JSON file with one entry for each order"); rolls(75)
            touches("Novak & Sons"); rolls(75)
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapDarkFilm : GapFilm(light = false)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapLightFilm : GapFilm(light = true)

package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.io.File
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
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
            val key = Drafts.thread(host.id, talk.id)
            val hand = Hand(this)
            PngFrames(activity.window.decorView, even = true).use { film ->
                var at = 0
                fun rolls(pictures: Int) = repeat(pictures) {
                    frame(16)
                    film.save(File(folder, "%04d.png".format(at++)))
                }
                fun touches(words: String) {
                    val place = stops().last { it.says() == words }.boundsInRoot.center
                    hand.down(place)
                    rolls(4)
                    hand.up(place)
                }

                // Deliver the reply on the same frame even when saving the pictures is slow.
                val asked = CountDownLatch(1)
                mac.texts.writes = { asked.await(); "Go with [CSV | Which format? | a JSON file with one entry for each order] and see that no nested field gets lost. Send the first one to [which customer? | Miller | Novak & Sons] and show me the file." }
                graph.smart.draftReply(key, ThreadKey(host.id, talk.id))
                try { rolls(40) } finally { asked.countDown() }
                until("the draft") { rolls(1); "Go with" in graph.drafts.open(key).string }
                rolls(110)
                touches("A JSON file with one entry for each order")
                rolls(75)
                touches("Novak & Sons")
                rolls(75)
            }
            assertEquals(
                "Go with a JSON file with one entry for each order and see that no nested field gets lost. Send the first one to Novak & Sons and show me the file.",
                graph.drafts.open(key).string,
            )
            end()
        }
    }
}

@RunWith(FilmOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapDarkFilm : GapFilm(light = false)

@RunWith(FilmOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapLightFilm : GapFilm(light = true)

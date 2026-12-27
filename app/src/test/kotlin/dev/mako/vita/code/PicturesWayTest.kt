package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val Title = "Smooth chats list"

/** From Home to the pictures of all chats, to those of one, into the chat and back, with a computer that really hands them out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturesWayTest {
    private val png = ByteArrayOutputStream().also { out -> Bitmap.createBitmap(540, 1_200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 160)) }.compress(Bitmap.CompressFormat.PNG, 100, out) }.toByteArray()

    @Test
    fun `the pictures are found, loaded once, and lead to their place`() = StandInMac().use { mac ->
        // Robolectric's decoder sets itself up with the first picture. Two threads that do so at once stop the whole machine for good.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(png)))
        // Off a phone the loader keeps its files where the next run finds them again.
        val version = System.nanoTime()
        val fetched = AtomicInteger()
        val gone = AtomicInteger()
        mac.answers["assets.createUrl"] = { asked ->
            if ("gone.png" in asked.toString()) gone.incrementAndGet()
            if ("list.png" !in asked.toString()) throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            json("""{"relativeUrl":"/api/assets/key/list.png","expiresAt":${System.currentTimeMillis() + 3_000_000},"fileRevision":"$version","imageDimensions":{"width":540,"height":1200}}""")
        }
        mac.pages["/api/assets/key/list.png"] = { fetched.incrementAndGet(); MockResponse.Builder().code(200).setHeader("Content-Type", "image/png").body(Buffer().write(png)).build() }
        Talk(mac, "t", Title).apply {
            turn("Show me the list", "It is smooth now.\n\n![The list while it scrolls](/tmp/list.png)")
            turn("And the old one?", "Here.\n\n![The list as it was](/tmp/gone.png)")
            tell()
        }
        with(Phone()) {
            val host = join(mac)
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            until("Home") { sees(Title) }; turn(900)
            // It is known once the chat was read, which its page does.
            follow("vitacode://threads/${host.id}/t")
            until("the chat", 12_000) { sees("The list as it was") }; turn(3_000)
            shot("gallery-chat")
            tap("Chat gallery")
            until("recent pictures") { sees("picture in this chat") || sees("All 2 pictures") }
            tap(words().first { it.endsWith("picture in this chat") || it == "All 2 pictures" })
            until("right into this chat") { sees("list.png, The list while it scrolls") && sees("And the old one?") }
            back()
            until("same conversation") { sees("The list as it was") }
            tap(Title); turn(700)
            assertTrue("the chat's own menu: ${words()}", "Gallery" in words())
            tap("Gallery"); until("the chat's pictures", 8_000) { sees("list.png, The list while it scrolls") }; turn(1_200); shot("way-chat")
            assertTrue("${words()}", "And the old one?" in words())
            back(); back(); turn(800)
            until("Home again") { !sees("The list as it was") }
            shot("gallery-home")
            val asked = gone.get()
            tap(activity.getString(dev.mako.vita.code.home.R.string.home_filter)); turn(600)
            tap("Gallery"); until("all pictures", 8_000) { sees("list.png, The list while it scrolls") }; turn(1_500); shot("way-all")
            assertFalse("no tile for one known to be gone: ${words()}", sees("gone.png"))
            assertTrue("${words()}", "1 picture is no longer on the computer" in words())
            assertEquals("and the computer is not asked for it again", asked, gone.get())
            assertEquals("the whole picture was fetched once for the chat and both walls", 1, fetched.get())
            fun copies() = PictureFiles.copies(app, host.id).walk().filter { it.isFile }.map(File::getName).toList()
            assertEquals("${copies()}", 1, copies().size)
            back(); turn(600); assertFalse(sees("list.png, The list while it scrolls")); assertTrue(sees(Title))
            val notes = PictureFiles.known(app, host.id)
            assertTrue(notes.listFiles().orEmpty().any { it.isFile })
            tap("Gallery")
            val tile = "list.png, The list while it scrolls"
            until("Gallery again") { sees(tile) }
            tap(words().first { it.startsWith(tile) })
            until("viewer") { ShadowDialog.getShownDialogs().any { it.isShowing } }
            val viewer = ShadowDialog.getShownDialogs().last { it.isShowing }
            mac.remove("t", deleted = true)
            until("the computer deleted the chat") { "t" !in host.shell.value.threads }
            until("no open viewer of the deleted chat", 4_000) {
                sees("No pictures yet") && !sees(tile) && !viewer.isShowing
            }
            back()
            until("Home after deletion") { !sees("No pictures yet") }
            assertTrue("the thumbnail is gone", copies().isEmpty())
            assertFalse("the picture index is gone", notes.listFiles().orEmpty().any { it.isFile })
            // With the computer goes what is known of its pictures.
            wait { graph.environments.remove(host.id) }; turn(1_500)
            assertEquals("${copies()}", 0, copies().size)
            assertFalse(PictureFiles.known(app, host.id).exists())
            end()
        }
    }
}

package dev.mako.vita.code.review

import android.app.Application
import android.widget.VideoView
import androidx.compose.foundation.layout.Column
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import dev.mako.vita.code.ui.loadFrom
import dev.mako.vita.protocol.review.Forge
import java.io.IOException
import java.time.Duration
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/** Pictures and films whose address leads nowhere, without a computer that could sign one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class LostPicturesTest {
    @After fun resetImageLoader() = SingletonImageLoader.reset()

    private val place = ForgePlace("e", Forge.GitHub, "https://github.com/acme/shop/pull/7", "/Users/sam/shop", "acme/shop")
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())

    /** Otherwise each frame that is asked for comes at once, and whatever goes on moving never lets the page rest. */
    @Before
    fun steadyClock() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @Before
    fun nothingLoads() = SingletonImageLoader.setUnsafe(
        ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(Interceptor { chain -> asked += chain.request.data.toString(); ErrorResult(null, chain.request, IOException("404")) })
        }.build(),
    )

    private fun shown(address: String, video: Boolean = false, act: OnePage.() -> Unit) = OnePage().use { page ->
        page.show { Column { MediaView(ForgeMedia(address, "", video), place) {} } }
        page.act()
    }

    private fun OnePage.says(words: String) {
        until { words in words() }
        assertTrue("$words is not among ${words()}", words in words())
    }

    private fun OnePage.fail() {
        shadowOf(player()).onErrorListener.onError(null, 1, 0)
        frames()
    }

    private fun OnePage.player(): VideoView {
        until { views().any { it is VideoView } }
        return views().filterIsInstance<VideoView>().singleOrNull() ?: error("no player, only ${words()}")
    }

    private fun VideoView.begin() = shadowOf(this).onPreparedListener.onPrepared(null)

    // One test, since the effects of a page only run in the first test of a class.
    @Test
    fun `what can't be loaded leads to the browser`() {
        picture()
        untyped()
        film()
        background()
    }

    private fun picture() {
        shown("https://github.com/acme/shop/raw/main/shot.png") {
            says(say(R.string.review_picture_failed))
        }
        asked.clear()
        shown("https://pictures.example/shot.png") {
            tap(loadFrom("pictures.example"))
            says(say(R.string.review_picture_failed))
            assertEquals("Nobody signs its address, so asking again would change nothing", 1, asked.size)
        }
    }

    /** What is no picture is tried as a film, and says when it is none either. */
    private fun untyped() = shown("https://github.com/user-attachments/assets/1b2c") {
        says(say(R.string.review_play_video))
        tap(say(R.string.review_play_video))
        fail()
        says(say(R.string.review_video_failed))
    }

    private fun background() = shown("https://github.com/acme/shop/raw/main/demo.mp4", video = true) {
        tap(say(R.string.review_play_video))
        val film = player()
        leave()
        film.begin()
        assertTrue("a late answer must be quiet", !film.isPlaying)
        returnToPage()
        film.start()
        assertTrue(film.isPlaying)
        film.seekTo(18_400)
        leave()
        assertTrue("stops as the app leaves", !film.isPlaying)
        returnToPage()
        film.begin() // Surface recreated after unlocking.
        assertTrue("waits for the user to start it", !film.isPlaying)
        assertEquals(18_400, film.currentPosition)
    }

    private fun film() = shown("https://github.com/acme/shop/raw/main/demo.mp4", video = true) {
        tap(say(R.string.review_play_video))
        player().begin()
        player().seekTo(12_000)
        // Where it is gets noted twice a second, by the clock of the page.
        frames(80)
        fail()
        // Its address was asked for once more, and came out the same. It goes on from where it was.
        player().begin()
        assertEquals(12_000, player().currentPosition)
        fail()
        says(say(R.string.review_video_failed))
    }
}

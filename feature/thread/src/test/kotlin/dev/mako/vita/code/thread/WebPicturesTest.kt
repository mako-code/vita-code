package dev.mako.vita.code.thread

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import dev.mako.vita.code.data.PictureHosts
import dev.mako.vita.code.ui.loadFrom
import java.io.IOException
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a conversation fetches from the web by itself. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebPicturesTest {
    @After fun resetImageLoader() = SingletonImageLoader.reset()

    /** Every address the image loader was asked for. Nothing is fetched. */
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())

    private fun askedOf(host: String) = asked.filter { host in it }

    @Test fun `a picture from a stranger waits for a tap`() {
        val app = RuntimeEnvironment.getApplication()
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(app).components {
                add(Interceptor { chain -> asked += chain.request.data.toString(); ErrorResult(null, chain.request, IOException("No network in tests")) })
            }.build(),
        )
        // VITA_TAIL and VITA_LOOK choose the look of the picture, as in ThreadPictures.
        val tail = System.getenv("VITA_TAIL").orEmpty()
        System.getenv("VITA_LOOK")?.let { RuntimeEnvironment.setQualifiers(it) }
        val stage = ThreadStage("light" !in tail, if ("large" in tail) 2f else 1f)
        try {
            val answer = "Here is the chart.\n\n![Chart](https://pictures.example/p.png?d=secret)\n\nAnd the pull request shows this.\n\n![shot.png](https://github.com/user-attachments/assets/1b2c)\n\n" +
                "Two more.\n\n![One](https://pictures.example/one.png)\n\n![Two](https://other.example/two.png)\n\nThat is all."
            stage.show(Script.shell(), Script().apply { Script.question(this); say(answer) }.state())
            assertTrue(stage.sees("That is all."))
            stage.turn(1_500)
            assertEquals("A stranger's picture is not fetched before a tap", emptyList<String>(), askedOf("pictures.example") + askedOf("other.example"))
            assertEquals("The code host's own pictures load as before", 1, askedOf("github.com/user-attachments").size)
            // On a small screen with large text the first picture is above what the list has built.
            val first = "Chart" in stage.words()
            assertTrue("Each names its host: ${stage.words()}", stage.words().count { it == loadFrom("pictures.example") } == (if (first) 2 else 1) && loadFrom("other.example") in stage.words())

            // One tap is for the host, on this phone, for the picture alone and the one among others.
            stage.tap(loadFrom("pictures.example"))
            stage.turn(600)
            assertEquals(setOfNotNull("https://pictures.example/p.png?d=secret".takeIf { first }, "https://pictures.example/one.png"), askedOf("pictures.example").toSet())
            assertEquals(emptyList<String>(), askedOf("other.example"))
            assertEquals(setOf("pictures.example"), PictureHosts.of(app).shown.value)
            assertTrue(loadFrom("pictures.example") !in stage.words())

            // The connection can be back by now, however often it failed before.
            for (picture in listOf("shot.png", "Image 1 of 2")) repeat(3) { round ->
                assertEquals(picture, "Try again", stage.told(picture).third)
                val before = asked.size
                stage.tap(picture)
                assertEquals("Try ${round + 1} asks again for $picture", before + 1, asked.size)
            }

            PictureHosts.of(app).askAgain("pictures.example")
            stage.turn(600)
            assertTrue("Taken back, it waits again", loadFrom("pictures.example") in stage.words())
            stage.shot("web-pictures$tail")
        } finally {
            stage.end()
        }
    }
}

package dev.mako.vita.code.thread

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.view.MotionEvent
import androidx.compose.ui.geometry.Rect
import androidx.media3.common.Player
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.MediaSize
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Where pages, sounds, films and output stand in a conversation. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgesTest {
    private val dp = 420 / 160f
    private fun ThreadStage.place(words: String): Rect = places(words).firstOrNull { it.width > 1f && it.height > 1f } ?: error("no “$words” in ${words()}")
    private fun near(what: String, wanted: Float, found: Float, by: Float = 1.5f) = assertTrue("$what: wanted ${wanted / dp} dp, found ${found / dp} dp", kotlin.math.abs(wanted - found) <= by * dp)

    /** The colors of some points of [view] as it is drawn. */
    private fun ThreadStage.colors(view: android.view.View): Set<Int> {
        turn(60)
        val drawn = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) }
        return (0 until view.height step 20).flatMapTo(HashSet()) { y -> (0 until view.width step 20).map { x -> drawn.getPixel(x, y) } }
    }

    @Test
    fun `everything stands on the edges of the text`() {
        val stage = ThreadStage()
        try {
            // A page of the agent, a film and a sound.
            val media = Script().apply {
                Script.question(this)
                read("page")
                say("Here is a line of text.\n\n![Film](${Script.Folder}/clip.mp4)\n\n![Tone](${Script.Folder}/tone.wav)")
                done()
            }.state().let { state ->
                val output = buildJsonObject { putJsonObject("htmlRender") { put("attachmentId", "att-1"); put("title", "Counter and drawing"); put("height", 200) } }
                fun change(item: dev.mako.vita.protocol.TurnItem) = if (item.type == "dynamic_tool") item.copy(toolName = "mcp__t3-code__html_render", input = null, output = output) else item
                state.copy(items = state.items.map(::change), rows = state.rows.map { it.copy(item = change(it.item)) })
            }
            stage.begin(Script.shell(), media, dev.mako.vita.code.data.ThreadPhase.Live)
            fun target(name: String, kind: MdMediaKind) = mediaTarget(MdBlock.Media("${Script.Folder}/$name", "", kind), stage.host.environmentId, "t", Script.Folder)!!
            for (one in listOf(target("clip.mp4", MdMediaKind.Video), target("tone.wav", MdMediaKind.Audio))) stage.mint(one.asset!!, dev.mako.vita.code.data.AssetUrl("file:///nowhere/${one.name}", Long.MAX_VALUE, "1"))
            stage.turn(1_500)
            assertTrue("${stage.words()}", stage.sees("Counter and drawing"))
            stage.turn(500)
            val text = stage.place("Here is a line of text.")
            near("the title of a page begins where the text does", text.left, stage.place("Counter and drawing").left)
            near("the text margin", 24 * dp, text.left)

            // The sound card has as much room above its title as below its last line.
            val name = stage.place("tone.wav")
            val kind = stage.place("Sound")
            val knob = stage.place("Play tone.wav")
            near("title and times lie evenly around the button", knob.center.y, (name.top + 14 * dp + kind.bottom) / 2)
            stage.shot("edges-media")

            // A film that has ended shows its first picture again.
            val parts = stage.host.mediaParts
            val film = target("clip.mp4", MdMediaKind.Video)
            val clip = Clip(film.key, film, video = true)
            val pictured = parts.posters[clip.key] ?: error("the film has not been seen: ${parts.posters}")
            Posters.kept.put(pictured, Poster(Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }, MediaSize(160, 90), 8_000))
            // Its row is made anew, with a first picture this time.
            stage.state(media.copy(rows = media.rows.take(2)))
            stage.state(media)
            val playback = parts.playback
            Playback::class.java.getDeclaredMethod("setCurrent", Clip::class.java).apply { isAccessible = true }.invoke(playback, clip)
            playback.onPlaybackStateChanged(Player.STATE_ENDED)
            assertTrue(playback.ended)

            // In full screen it begins again, and shows its picture once it is over.
            parts.film = clip
            stage.turn(900)
            assertFalse("it began again", playback.ended)
            assertEquals(0L, playback.positionMs)
            playback.onPlaybackStateChanged(Player.STATE_ENDED)
            stage.turn(900)
            stage.shot("edges-film-ended")
            assertTrue("its picture is there", stage.colors(stage.root).contains(Color.MAGENTA))

            assertFalse("the movie stays in the activity window", ShadowDialog.getShownDialogs().any { it.isShowing })
            assertTrue(stage.place("Close").height > 0f)
            parts.film = null
            stage.turn(900)
            assertTrue("and in the conversation", stage.colors(stage.root).contains(Color.MAGENTA))
            stage.shot("edges-film-in-chat")

            // The bars over a picture that reaches behind them have no edge.
            val green = java.io.File.createTempFile("tall", ".png").apply { deleteOnExit(); outputStream().use { out -> Bitmap.createBitmap(411, 891, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF20C997.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, out) } }
            stage.host.openGallery(listOf(GalleryImage("tall.png", file = green)), 0, null)
            stage.turn(2_500)
            stage.shot("edges-gallery")
            assertFalse("the picture stays in the activity window", ShadowDialog.getShownDialogs().any { it.isShowing })
            assertTrue(stage.place("Close").height > 0f)
            val cover = stage.root
            val drawn = Bitmap.createBitmap(cover.width, cover.height, Bitmap.Config.ARGB_8888).also { cover.draw(android.graphics.Canvas(it)) }
            val column = (6 until drawn.height - 6).map { Color.green(drawn.getPixel(3, it)) }
            assertTrue("the picture lies behind the bars: ${column.min()} to ${column.max()}", column.max() > 190 && column.min() < 120)
            assertTrue("no step from one line of points to the next", column.zipWithNext().all { (one, next) -> kotlin.math.abs(one - next) <= 6 })
            // A short upward pull returns to the centre. The controls must come back with it.
            val x = cover.width / 2f
            val y = cover.height / 2f
            stage.finger(MotionEvent.ACTION_DOWN, x, y)
            for (step in 1..8) {
                stage.turn(50)
                stage.finger(MotionEvent.ACTION_MOVE, x, y - step * 18f)
            }
            stage.turn(100)
            stage.finger(MotionEvent.ACTION_UP, x, y - 144f)
            stage.turn(900)
            assertTrue("Close returns after an upward pull", "Close" in stage.words())
            stage.finger(MotionEvent.ACTION_DOWN, x, y)
            stage.finger(MotionEvent.ACTION_UP, x, y)
            stage.turn(900)
            assertFalse("a tap can still hide the controls", "Close" in stage.words())
            stage.leave()
            stage.comeBack()
            stage.turn(900)
            assertTrue("Close is available on return to the app", "Close" in stage.words())
            stage.goBack()
            assertTrue(parts.gallery == null)

            // Output: the way from one line to the next is the same after a break and where a line wraps.
            val long = "a long line that goes on for a while so that it does not fit into one line of a phone"
            val output = Script().apply { Script.question(this); ran("make", "Build it") }.state().let { state ->
                fun change(item: dev.mako.vita.protocol.TurnItem) = if (item.type == "command_execution") item.copy(output = JsonPrimitive("first\nsecond\n$long\nlast")) else item
                state.copy(runs = state.runs.map { it.copy(status = "running") }, items = state.items.map(::change), rows = state.rows.map { it.copy(item = change(it.item)) })
            }
            stage.show(Script.shell(), output)
            stage.tap("Build it")
            assertTrue("${stage.words()}", stage.sees(long))
            val step = stage.place("second").top - stage.place("first").top
            val wrapped = stage.place(long)
            val lines = Math.round(wrapped.height / step)
            assertTrue("it wraps", lines > 1)
            assertEquals("each of its lines is as high as any other", step * lines, wrapped.height, 1.5f)
            assertEquals(wrapped.bottom, stage.place("last").top, 1.5f)
            stage.shot("edges-output")
        } finally {
            stage.end()
        }
    }

    @Test
    fun `a linked thread leaves out the lines of a question block`() {
        val state = Script().apply { turn("Go on"); say("Done so far.\n\n:::question_for_user\nWhich color?\n:::"); done() }.state()
        val words = LinkedLines().of(state).filterIsInstance<LinkedLine.Words>().map { it.block.plainText }
        assertEquals(listOf("Which color?", "Done so far."), words)
    }
}

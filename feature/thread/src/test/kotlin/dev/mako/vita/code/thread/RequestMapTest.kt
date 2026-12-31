package dev.mako.vita.code.thread

import android.os.SystemClock
import android.view.MotionEvent
import dev.mako.vita.code.data.MarkExcerpts
import dev.mako.vita.code.data.bookmarkKey
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.thread.Script.Companion.Folder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RequestMapTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    @Test fun `bookmarking keeps the whole reply outside the list and unmarking removes it`() = with(stage) {
        val body = "Here are the changes. ".repeat(16) + "\n\nThe last paragraph stays readable."
        val script = Script().apply { turn("Show me the changes"); say(body); done() }
        show(Script.shell(), script.state())
        val answer = host.requestMap!!.model.view.value.lines.filterIsInstance<Line.Block>().first().messageId
        host.bookmarkAct(answer).run()
        val excerpt = graph.prefs[MarkExcerpts.All].getValue(host.connection.saved.pairing).getValue(bookmarkKey(host.threadId, answer))
        assertEquals(body.take(120).trim(), excerpt.words)
        assertNull(excerpt.fullText)
        assertEquals(body, runBlocking { graph.marks.read(host.connection, host.threadId, answer) })
        host.bookmarkAct(answer).run()
        assertNull(runBlocking { graph.marks.read(host.connection, host.threadId, answer) })
    }

    @Test fun `bookmarked requests and answers use live excerpts and return to the reading position`() = with(stage) {
        val script = Script().apply {
            for (i in 1..16) { turn("Request $i"); say("Answer $i"); done() }
        }
        show(Script.shell(), script.state())
        val map = host.requestMap!!
        val lines = map.model.view.value.lines
        val request = lines.filterIsInstance<Line.Sent>().first().message.id
        val answer = lines.filterIsInstance<Line.Block>().first().messageId
        assertNull(host.bookmarksAct())
        host.bookmarkAct(request).run()
        host.bookmarkAct(answer).run()
        val saved = graph.prefs[MarkExcerpts.All].getValue(host.connection.saved.pairing).getValue(bookmarkKey(host.threadId, answer))
        assertEquals("Answer 1", saved.words)
        assertEquals("Request 1", saved.asked)
        assertEquals("Smooth chats list", saved.title)
        assertTrue(saved.markedAt > 0)
        tap("Smooth chats list")
        tap("Bookmarks")
        assertTrue(words().toString(), sees("Request 1") && sees("Answer 1"))
        tap("Answer 1")
        turn(750)
        assertTrue(words().toString(), sees("Answer 1") && map.canReturn)
        goBack(); turn(800)
        assertTrue(sees("Answer 16"))
        host.bookmarkAct(request).run()
        host.bookmarkAct(answer).run()
        assertNull(host.bookmarksAct())
        assertTrue(graph.prefs[MarkExcerpts.All].isEmpty())
    }

    @Test fun `a request opens where it was asked and Back returns to the answer`() = with(stage) {
        val script = Script().apply {
            for (i in 1..16) {
                turn("Request $i")
                say("Answer $i")
                done()
            }
        }
        show(Script.shell(), script.state())
        assertTrue(words().toString(), sees("Answer 16"))
        val target = host.requestMap!!
        assertEquals(16, target.model.view.value.requests.size)
        tap("Smooth chats list")
        shot("chat-navigation-menu")
        tap("Jump to request")
        shot("chat-requests")
        val rows = words()
        val early = (2..13).first { "Request $it" in rows }
        assertTrue(rows.toString(), rows.any { it.startsWith("Answer ") })
        tap("Request $early")
        turn(750)
        shot("chat-jumped")
        assertTrue(words().toString(), sees("Request $early") && target.canReturn)
        goBack()
        turn(800)
        assertTrue(words().toString(), sees("Answer 16") && !target.canReturn)
    }

    @Test fun `the drag previews a request without moving the conversation until release`() = with(stage) {
        val script = Script().apply {
            for (i in 1..18) {
                turn("Item $i")
                say("Reply $i")
                done()
            }
        }
        show(Script.shell(), script.state())
        assertTrue(words().toString(), sees("Reply 18"))
        scroll(-root.height * 1.4f)
        assertTrue("the request handle clears Jump to latest",
            places("Jump to request").last().bottom < places("Jump to latest").last().top)
        val grip = places("Jump to request").last().center
        val list = host.requestMap!!.scroll.list
        val line = list.firstVisibleItemIndex
        val start = SystemClock.uptimeMillis()
        fun touch(action: Int, dy: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, grip.x, grip.y + dy, 0)
            root.dispatchTouchEvent(event)
            event.recycle()
            turn(48)
        }
        touch(MotionEvent.ACTION_DOWN, 0f)
        for (i in 1..6) touch(MotionEvent.ACTION_MOVE, -i * root.height * 0.045f)
        shot("chat-preview")
        assertEquals(line, list.firstVisibleItemIndex)
        val destination = words().firstOrNull { it.endsWith(" / 18") }?.substringBefore(' ')?.toInt()
        assertNotNull(words().toString(), destination)
        touch(MotionEvent.ACTION_UP, -root.height * 0.27f)
        turn(850)
        assertTrue(words().toString(), sees("Item $destination") && list.firstVisibleItemIndex < line)
        goBack()
        assertEquals(line, list.firstVisibleItemIndex)
    }

    @Test fun `inspection groups unfold and show their contents with separate rail icons`() = with(stage) {
        val script = Script().apply {
            turn("Inspect the chat layout")
            read("$Folder/Thread.kt")
            read("$Folder/Feed.kt")
            read("$Folder/Model.kt")
            ran("./gradlew check", "Check the build", status = "running")
        }
        show(Script.shell(), script.state())
        val model = host.requestMap!!.model
        assertTrue(words().toString(), sees("Read 3 files"))
        turn(500)
        shot("chat-inspections")
        val row = model.view.value.lines.filterIsInstance<Line.Inspections>().firstOrNull()
        assertNotNull(words().toString(), row)
        assertEquals(3, row!!.members.size)
        tap(row.label, wait = 0)
        film("chat-rail-motion", frames = 48)
        turn(500)
        shot("chat-inspections-open")
        assertTrue(words().toString(), sees { "Feed.kt" in it })
        val middle = places(words().first { "Feed.kt" in it }).first().center.y
        val image = seen()
        val density = root.resources.displayMetrics.density
        fun pixel(x: Float, y: Float) = image.getPixel((x * density).toInt(), (middle + y * density).toInt())
        // The middle file has a connector on both sides. Sample the clearance outside its
        // 18 dp box and the connector farther out, against the neighbouring background.
        for (direction in listOf(-1f, 1f)) {
            // The dark surface has a subtle gradient. Compare contrast, not exact colours.
            fun contrast(y: Float) = kotlin.math.abs(android.graphics.Color.green(pixel(18f, y)) - android.graphics.Color.green(pixel(33.5f, y)))
            val gap = contrast(10.5f * direction)
            val stroke = contrast(16f * direction)
            assertTrue("middle=$middle direction=$direction gap=$gap line=$stroke", gap <= 4 && stroke > 10)
        }
        tap(row.label)
        assertFalse(words().any { "Feed.kt" in it })
    }
}

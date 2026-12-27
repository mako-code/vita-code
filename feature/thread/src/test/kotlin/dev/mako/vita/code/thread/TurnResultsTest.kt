package dev.mako.vita.code.thread

import dev.mako.vita.code.thread.Script.Companion.Folder
import dev.mako.vita.protocol.CheckpointFile
import dev.mako.vita.protocol.ToolCallVisibility
import dev.mako.vita.protocol.buildThreadFeed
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
class TurnResultsTest {
    private val stage = ThreadStage(true)
    @After fun close() = stage.end()

    @Test fun `a different command does not cancel a failure and success needs an exit code`() = with(stage) {
        val script = Script().apply {
            turn("Check the list")
            ran("./gradlew test", status = "failed", exit = 1)
            ran("echo done")
            ran("./gradlew check")
            ran("./gradlew test", exit = null)
        }
        fun results() = script.state().let { turnResults(it, buildThreadFeed(it), ToolCallVisibility.showAll).getValue("r1") }
        assertEquals(1, results().failures)
        script.ran("./gradlew test")
        assertTrue(results().recovered)
        assertEquals(0, results().failures)
        script.ran("./gradlew check", status = "failed", exit = 1)
        assertEquals(1, results().failures)
        val state = script.state()
        assertEquals(1, results().unresolved.size)
        val dry = Script().apply {
            turn("Check the list")
            ran("./gradlew :app:testDebugUnitTest --dry-run")
            ran("npm test --help")
            ran("./gradlew testClasses")
            ran("./gradlew test || true")
        }.state()
        assertTrue(turnResults(dry, buildThreadFeed(dry), ToolCallVisibility.showAll).getValue("r1").commands.isEmpty())
        assertTrue(turnResults(state, buildThreadFeed(state), ToolCallVisibility.zen).isEmpty())
    }

    @Test fun `opening a finished run goes straight to its unresolved command`() = with(stage) {
        val script = Script().apply {
            turn("Check the two builds")
            ran("./gradlew lint", ms = 100, status = "failed", exit = 1)
            ran("./gradlew test", status = "failed", exit = 1)
            ran("./gradlew test")
            say("The tests passed. Lint still failed.")
            done()
        }
        show(Script.shell(), script.state())
        assertTrue(words().toString(), sees("1 command failed"))
        val work = host.requestMap!!.model.view.value.lines.filterIsInstance<Line.Entry>().first { it.tally != null }
        tap((work.entry as dev.mako.vita.protocol.FeedEntry.Fold).label)
        assertTrue(words().toString(), sees { "gradlew lint" in it })
        shot("chat-unresolved")
    }

    @Test fun `an answer opens its own patch and command output`() = with(stage) {
        val script = Script().apply {
            turn("Can you fix the scrolling and check it?")
            read("$Folder/Thread.kt")
            read("$Folder/Feed.kt")
            read("$Folder/List.kt")
            edited("$Folder/home/ThreadList.kt", Script.Diff, 2, 1)
            ran("./gradlew test", "Run the tests", status = "failed", exit = 1)
            ran("./gradlew test", "Run the tests")
            say("The list now updates only the row that changed. The same test passed on retry.")
            done(listOf(CheckpointFile("home/ThreadList.kt", additions = 2, deletions = 1)))
        }
        show(Script.shell(), script.state())
        assertTrue(words().toString(), sees("Passed on retry"))
        shot("chat-brief")
        tap("ThreadList.kt")
        shot("chat-diff")
        assertTrue(words().toString(), sees("See changes"))
        tap("Passed on retry")
        shot("chat-logs")
        assertTrue(words().toString(), sees { "gradlew" in it })
    }

    @Test fun `matched screenshots switch in one frame and keep their gallery positions`() = with(stage) {
        val script = Script().apply {
            turn("Show the file group closed and open")
            looked("$Folder/usage-after.png", 411, 891)
            looked("$Folder/usage-before.png", 411, 891)
            say("The three reads now fit on one line. Tap the group to see each file.")
            done()
        }
        show(Script.shell(), script.state())
        // Use the two native layouts themselves as fixtures. No network or previous run is needed.
        val preview = Script().apply {
            turn("Inspect the chat layout")
            read("$Folder/Thread.kt")
            read("$Folder/Feed.kt")
            read("$Folder/Model.kt")
            ran("./gradlew check", "Check the build", status = "running")
        }
        state(preview.state())
        assertTrue(words().toString(), sees("Read 3 files"))
        for (phase in listOf("before", "after")) {
            if (phase == "after") tap("Read 3 files")
            val file = java.io.File.createTempFile("photo-$phase", ".png", graph.context.cacheDir)
            file.outputStream().use { seen(0.5f).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            mint("$Folder/usage-$phase.png", file)
        }
        state(script.state())
        assertTrue(words().toString(), sees("Compare screenshots"))
        tap("Compare screenshots")
        turn(800)
        shot("chat-after")
        val place = places("After").last()
        tap("Before")
        shot("chat-before")
        assertEquals(place, places("After").last())
        tap(words().first { it.startsWith("Before · ") })
        val gallery = requireNotNull(host.mediaParts.gallery)
        assertEquals(0, gallery.start)
        assertEquals(2, gallery.images.size)
    }

    @Test fun `only distinct before and after variants of one path can be compared`() {
        val pair = "/shots/login-before.png" to "/shots/login-after.png"
        assertEquals(pair, matchingCaptures(listOf(pair.second, pair.first)))
        assertNull(matchingCaptures(listOf(pair.first, "/other/login-after.png")))
        assertNull(matchingCaptures(listOf("before.jpg", "after.png")))
        assertNull(matchingCaptures(listOf("before.png", "after.png", pair.first, pair.second)))
        assertNull(matchingCaptures(listOf("beforehand.png", "afterhand.png")))
    }
}

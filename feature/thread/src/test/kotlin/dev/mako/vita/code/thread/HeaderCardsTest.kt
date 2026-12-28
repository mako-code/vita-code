package dev.mako.vita.code.thread

import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import dev.mako.vita.protocol.seenPictures
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.LimitReport
import dev.mako.vita.protocol.LimitWindow
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerModel
import dev.mako.vita.protocol.ServerProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeaderCardsTest {
    @Test fun `returning from Steps shows actions for the current run`() {
        val stage = ThreadStage()
        try {
            val list = Script.shell()
            val chat = list.threads.getValue("t")
            fun running(id: String) = list.copy(threads = mapOf("t" to chat.copy(latestRunId = id, activeRunId = id, status = "running")))
            val script = Script().apply {
                turn("Check the draft")
                plan("Read" to "completed", "Check" to "running")
            }
            stage.show(running("r1"), script.state())
            stage.tap(chat.title)
            assertTrue(stage.words().toString(), "Stop the agent" in stage.words())
            assertEquals("1 of 2 done", stage.told("Steps").second)
            stage.tap("Steps")
            assertTrue(stage.sees("1 of 2 done"))
            script.plan("Read" to "completed", "Check" to "completed")
            script.done()
            stage.set(list.copy(threads = mapOf("t" to chat.copy(latestRunId = "r1", status = "completed"))))
            stage.state(script.state())
            assertTrue(stage.sees("2 of 2 done"))
            stage.goBack()
            assertFalse(stage.words().toString(), "Stop the agent" in stage.words())
            assertEquals("2 of 2 done", stage.told("Steps").second)
            stage.tap("Steps")
            script.turn("One more check")
            stage.set(running("r2"))
            stage.state(script.state())
            assertTrue(stage.placeInPane("Earlier steps", "2 of 2 done").height > 0)
            stage.goBack()
            assertTrue(stage.words().toString(), "Stop the agent" in stage.words())
            assertEquals("2 of 2 done", stage.told("Earlier steps").second)
            stage.tap("Earlier steps")
            assertTrue(stage.sees("2 of 2 done"))
            script.plan("Review" to "pending")
            stage.state(script.state())
            assertTrue(stage.placeInPane("Earlier steps", "2 of 2 done").height > 0)
            stage.goBack()
            assertEquals("0 of 1 done", stage.told("Steps").second)
            stage.tap("Steps")
            script.plan()
            stage.state(script.state())
            assertTrue(stage.placeInPane("Steps", "No steps for this request.").height > 0)
            stage.goBack()
            assertFalse("a cleared checklist must leave the title menu", "Steps" in stage.words().dropWhile { it != "Rename" })
            stage.tap("Stop the agent")
            assertTrue(stage.words().toString(), "Stop the agent?" in stage.words())
            script.plan("Review" to "running")
            stage.state(script.state())
            assertTrue("a plan update must not dismiss the question", "Stop the agent?" in stage.words())
            // The same chat started a different run. Its Stop action needs a new confirmation.
            stage.set(running("r3"))
            stage.turn(700)
            assertFalse(stage.words().toString(), "Stop the agent?" in stage.words())
            assertTrue(stage.words().toString(), "Stop the agent" in stage.words())
        } finally { stage.end() }
    }

    @Test fun `the header follows changes to the parent even without a new message`() {
        val stage = ThreadStage()
        try {
            val list = Script.shell()
            val state = Script().apply { turn("Review"); say("Ready") }.state().copy(
                thread = json("""{"id":"t","launchedFrom":{"threadId":"parent","title":"Design review"}}"""),
            )
            stage.show(list, state)
            fun started() = stage.words().any { "Started by Design review" in it }
            assertTrue(stage.words().toString(), stage.waitFor(::started))
            val fork = list.threads.getValue("t").copy(lineage = Lineage(parentThreadId = "origin"))
            stage.set(list.copy(threads = mapOf("t" to fork)))
            assertTrue("the launch label survived a fork", stage.waitFor { !started() && stage.words().any { "Pocket" in it } })
            stage.set(list)
            assertTrue("restoring the original shell restores its launch label", stage.waitFor(::started))
        } finally { stage.end() }
    }

    @Test fun `context and recent pictures open in place and Back keeps the conversation`() {
        val stage = ThreadStage()
        try {
            val script = Script().apply { turn("Review the flow"); say("Looking at the layout.") }
            stage.show(Script.shell(), script.state())
            stage.serverConfig(ServerConfig(providers = listOf(ServerProvider(
                "claude", "claudeAgent", displayName = "Claude", models = listOf(ServerModel("claude-opus-5-6", "Opus 5.6")),
                limits = LimitReport(windows = listOf(
                    LimitWindow("five_hour", usedPercent = 34.0),
                    LimitWindow("other", usedPercent = 95.0, modelIds = listOf("another-model")),
                )),
            ))))
            stage.turn(850)
            val ring = stage.words().first { it.startsWith("Context:") }
            stage.tap(ring)
            stage.shot("header-context")
            assertTrue(stage.words().toString(), stage.sees("Usage"))
            assertTrue(stage.words().any { "tokens are used" in it })
            assertTrue(stage.words().toString(), stage.words().any { "34% used" in it && "66% left" in it })
            stage.tap("Model usage")
            stage.goBack()
            assertTrue(stage.words().toString(), "Model usage: 34% used" in stage.words())
            assertFalse("Usage" in stage.words())
            stage.tap("Chat gallery")
            stage.shot("header-gallery")
            assertTrue(stage.words().toString(), stage.sees("No pictures yet"))
            stage.goBack()
            assertFalse("No pictures yet" in stage.words())
            assertTrue(stage.opened.isEmpty())
        } finally { stage.end() }
    }

    @Test fun `recent pictures lead to the full gallery for this conversation`() {
        val stage = ThreadStage()
        val cache = checkNotNull(SingletonImageLoader.get(stage.graph.context).memoryCache)
        val keys = mutableListOf<MemoryCache.Key>()
        try {
            val script = Script().apply { turn("Compare the six colors") }
            stage.show(Script.shell(), script.state())
            repeat(6) { script.looked("${Script.Folder}/shots/color-$it.png", 480, 320) }
            // Exercise the warm thumbnail path. ImageRecoveryTest covers cold loads and retries.
            script.state().seenPictures(stage.host.threadId, stage.host.cwd).forEachIndexed { index, picture ->
                val key = MemoryCache.Key(PictureCopy(stage.graph, stage.host.key, picture).name)
                keys.add(key)
                val image = android.graphics.Bitmap.createBitmap(480, 320, android.graphics.Bitmap.Config.ARGB_8888)
                image.eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(145f + 16 * index, .55f, .8f)))
                cache[key] = MemoryCache.Value(image.asImage())
            }
            stage.state(script.state())
            stage.turn(1200)
            stage.tap("Chat gallery")
            stage.turn(600)
            stage.shot("header-pictures")
            assertTrue(stage.words().toString(), stage.sees("All 6 pictures"))
            assertTrue(stage.words().toString(), stage.sees { "color-5.png" in it } && stage.sees { "color-4.png" in it })
            stage.tap("All 6 pictures")
            assertTrue(stage.opened.single() is Route.Pictures)
        } finally {
            stage.end()
            keys.forEach { cache.remove(it) }
        }
    }
}

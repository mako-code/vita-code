package dev.mako.vita.code.home

import dev.mako.vita.code.data.Drafts
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1160dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDraftTest {
    @Test
    fun `a reply stays with its own thread and leaves the question in view`() = Shop().use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            val drafts = stage.graph.drafts
            val reply = drafts.open(Drafts.thread(shop.mac.id, "asks"))
            reply.setText("Keep the cache folder\nSecond line")
            drafts.open(Drafts.thread(shop.mac.id, "week")).setText("Start with the checkout")
            drafts.open(Drafts.thread("other", "week")).setText("Different computer")
            stage.until("both previews") { stage.sees("Keep the cache folder") && stage.sees("Start with the checkout") }
            stage.watch(600)
            assertTrue(stage.words().count { it.startsWith("Draft") && " · " in it.replace('\u00a0', ' ') } >= 2)
            assertTrue(stage.sees("Allow asks"))
            assertFalse(stage.sees("Second line") || stage.sees("Different computer"))
            reply.setText("")
            stage.until("removed") { !stage.sees("Keep the cache folder") }
            assertTrue(stage.sees("Allow asks") && stage.sees("Start with the checkout"))
        }
    }
}

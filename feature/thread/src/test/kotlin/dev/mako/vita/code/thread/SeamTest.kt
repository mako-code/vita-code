package dev.mako.vita.code.thread

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The end of a conversation that was summed up and put aside: a line across it, and one line in place of the box. */
abstract class SeamLook(private val dark: Boolean, private val font: Float) {
    @Test fun `a summary parts the conversation, and how it stands is said in the box alone`() {
        val stage = ThreadStage(dark, font)
        try {
            val script = Script().apply {
                turn("Make the settings page as fast as the list."); say("The page opens in 60 ms now, down from 240. All 212 tests pass.\n\n- **Your phone:** I only measured on the Pixel.\n- **One decision:** pictures load after the words. I'd leave it."); done()
                later(9_000_000); turn(null); summedUp(233_100, 8_690); done()
            }
            val shell = Script.shell().let { all -> all.copy(threads = all.threads.mapValues { it.value.copy(settledOverride = "settled", settledAt = 1) }) }
            stage.show(shell, script.state())
            assertTrue("on one line", stage.sees("Summarized  233K → 8.7K"))
            assertTrue(stage.sees("Reopen")); assertEquals("in one place, and in the box", 1, stage.places("Settled").map { it.top.toInt() / 40 }.distinct().size)
            assertFalse("${stage.words()}", stage.words().any { "ompact" in it || "cache" in it })
            stage.shot("seam-" + (if (dark) "dark" else "light") + (if (font > 1f) "-large" else ""))
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeamTest : SeamLook(true, 1f)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeamLightLargeTest : SeamLook(false, 2f)

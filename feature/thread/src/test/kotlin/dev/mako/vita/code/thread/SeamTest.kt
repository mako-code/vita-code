package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.ThreadPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The summary divider in a live conversation and after the conversation is put aside. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeamTest {
    @Test fun `a summary parts the conversation, and how it stands is said in the box alone`() = seam(dark = true, font = 1f)
    @Test fun `it does so in the light and with large text too`() = seam(dark = false, font = 2f)

    private fun withStage(dark: Boolean = true, font: Float = 1f, check: ThreadStage.() -> Unit) {
        val stage = ThreadStage(dark, font)
        try { stage.check() } finally { stage.end() }
    }

    private fun seam(dark: Boolean, font: Float) = withStage(dark, font) {
        val script = Script().apply {
            turn("Make the settings page as fast as the list."); say("The page opens in 60 ms now, down from 240. All 212 tests pass.\n\n- **Your phone:** I only measured on the Pixel.\n- **One decision:** pictures load after the words. I'd leave it."); done()
            later(9_000_000); turn(null); summedUp(233_100, 8_690); done()
        }
        val shell = Script.shell().let { all -> all.copy(threads = all.threads.mapValues { it.value.copy(settledOverride = "settled", settledAt = 1) }) }
        show(shell, script.state())
        assertTrue(sees("Chat summarized"))
        assertTrue(words().toString(), "233K → 8.7K" in words())
        assertTrue(sees("Reopen")); assertEquals("in one place, and in the box", 1, places("Settled").map { it.top.toInt() / 40 }.distinct().size)
        assertFalse("${words()}", words().any { "ompact" in it || "cache" in it })
        shot("seam-" + (if (dark) "dark" else "light") + (if (font > 1f) "-large" else ""))
    }

    // Both snapshots have the same run, timeline item and start time.
    private fun summary(status: String, after: Long? = 12_500L) = Script(began = 1_790_000_000_000).apply {
        turn("How long did the tests take?")
        say("Two minutes.")
        done()
        turn("/compact")
        summedUp(148_000, after, status)
        if (status != "running") done(status = status)
    }.state()

    @Test fun `a running summary turns into a finished divider with the before and after counts`() = withStage {
        show(Script.shell(), summary("running"))
        val before = places("Two minutes.").first().top
        assertTrue(sees("Summarizing chat"))
        assertFalse(words().any { "Chat summarized" in it || "148K" in it })

        state(summary("completed"), wait = 0)
        assertTrue("the result replaces the progress label", waitFor {
            val labels = words()
            "Chat summarized" in labels && "148K → 12.5K" in labels && labels.none { "Summarizing chat" in it }
        })
        turn(700)
        assertEquals("Context changed from 148,000 to 12,500 tokens", told("Chat summarized").second)
        assertEquals(before, places("Two minutes.").first().top, 0f)
        // Another snapshot can still correct the terminal state.
        state(summary("interrupted"))
        assertTrue(sees("The summary was stopped"))
        assertFalse(words().any { "Chat summarized" in it || "148K" in it })
    }

    @Test @Config(qualifiers = "de-rDE-w320dp-h740dp-320dpi")
    fun `a wrapped label makes room for the localized result before the counts arrive`() = withStage(font = 1.9f) {
        show(Script.shell(), summary("running"))
        val before = places("Chat wird zusammengefasst").maxBy { it.width }
        state(summary("completed"))
        val after = places("Chat zusammengefasst").maxBy { it.width }
        assertEquals("divider height", before.height, after.height, 0f)
        assertEquals("divider position", before.top, after.top, 0f)
        assertTrue(places("148.000 → 12.500").single().bottom <= after.bottom)
    }

    @Test fun `a finished summary with only the before count omits the comparison`() = withStage {
        begin(Script.shell(), summary("completed", after = null), ThreadPhase.Live)
        assertTrue(sees("Chat summarized"))
        assertFalse(words().any { "148K" in it || "→" in it })
    }

    @Test fun `a failed summary with counts still reports failure`() = withStage {
        begin(Script.shell(), summary("failed"), ThreadPhase.Live)
        assertTrue(sees("The summary failed"))
        assertFalse(words().any { "Chat summarized" in it || "148K" in it })
    }
}

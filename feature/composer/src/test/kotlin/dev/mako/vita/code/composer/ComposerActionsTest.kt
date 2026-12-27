package dev.mako.vita.code.composer

import android.view.KeyEvent
import androidx.compose.ui.text.TextRange
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ReturnKey
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.fileLink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ComposerActionsTest : CardKeys() {
    private val matches = json("""{"entries":[{"kind":"file","path":"art/Design Notes.md"},{"kind":"file","path":"DesignNavigation.kt"}]}""")
    private fun enter(meta: Int = 0) = key(KeyEvent.KEYCODE_ENTER, meta, hardware = true)

    @Test fun `the physical keyboard chooses a current mention before it can send`() = with(stage) {
        mac.answers["projects.searchEntries"] = { matches }
        offer(Three); open(); keyboard()
        type("See @Design")
        until("both files") { canTap("Design Notes.md") && canTap("DesignNavigation.kt") }
        turn(400)
        val first = place("Design Notes.md").top < place("DesignNavigation.kt").top
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        turn(350); shot("keyboard-select")
        enter()
        val second = if (first) "DesignNavigation.kt" else "art/Design Notes.md"
        assertEquals("See ${fileLink(second)} ", draft().string)
        type("See @Design")
        until("matches") { canTap("Design Notes.md") }
        type("See @Design N")
        until("the one file") { canTap("Design Notes.md") && !canTap("DesignNavigation.kt") }
        key(KeyEvent.KEYCODE_TAB)
        assertEquals("See ${fileLink("art/Design Notes.md")} ", draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }

    @Test fun `a lone result takes Enter without an arrow key`() = with(stage) {
        mac.answers["projects.searchEntries"] = { json("""{"entries":[{"kind":"file","path":"Design Notes.md"}]}""") }
        offer(Three); open(); keyboard()
        type("See @Design")
        until("the one file") { canTap("Design Notes.md") }
        enter()
        assertEquals("See ${fileLink("Design Notes.md")} ", draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }

    @Test fun `a result belonging to the old caret cannot replace text or send`() = with(stage) {
        mac.answers["projects.searchEntries"] = { matches }
        offer(Three); open(); keyboard()
        type("See @Design")
        until("the file menu") { canTap("Design Notes.md") }
        // Dispatch in the same frame, while the old list is still on screen.
        draft().text.edit { selection = TextRange(0) }
        enter()
        assertEquals("See @Design", draft().string)
        assertEquals(TextRange(0), draft().text.selection)
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }

    @Test fun `a new conversation accepts a mention and can polish before launching`() = with(stage) {
        mac.answers["projects.searchEntries"] = { matches }
        offer(Three)
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the new thread") { sees("Project: ") }
        keyboard()
        type("See @Design")
        until("matches") { canTap("Design Notes.md") }
        enter(); turn(400)
        assertTrue(!canTap("Design Notes.md"))
        type("fix the padding"); turn(400)
        tap("Add photos or files"); turn(500)
        tap("Polish")
        until("the request") { smart.asked.any { it.second == "fix the padding" } }
        assertTrue(mac.asked("orchestration.launchThread").isEmpty())
    }

    @Test fun `the virtual keyboard leaves Enter available for a newline`() = with(stage) {
        mac.answers["projects.searchEntries"] = { matches }
        offer(Three); open()
        type("See @Design")
        until("the file menu") { canTap("Design Notes.md") }
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals("See @Design\n", draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }

    @Test fun `Enter waits for the lookup and Escape dismisses even the late result`() = with(stage) {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        mac.answers["projects.searchEntries"] = { started.countDown(); finish.await(10, TimeUnit.SECONDS); matches }
        offer(Three); open(); keyboard()
        try {
            type("See @Design")
            until("remote lookup") { started.count == 0L }
            enter()
            assertEquals("See @Design", draft().string)
            key(KeyEvent.KEYCODE_ESCAPE)
        } finally { finish.countDown() }
        turn(500)
        assertTrue(!canTap("Design Notes.md") && mac.asked("message.dispatch").isEmpty())
        enter()
        until("explicit send after dismissal") { mac.asked("message.dispatch").size == 1 }
    }

    @Test fun `the first app command needs an explicit choice and newlines stay newlines`() = with(stage) {
        mac.answers["projects.searchEntries"] = { matches }
        offer(Three); open(); keyboard()
        type("/mod")
        until("model command") { canTap("/model") }
        enter(); turn(350)
        assertEquals("/mod", draft().string)
        assertTrue(!sees("All models"))
        type("See @Design")
        until("file") { canTap("Design Notes.md") }
        enter(KeyEvent.META_SHIFT_ON)
        assertEquals("See @Design\n", draft().string)
        graph.prefs[DevicePrefs.returnKey] = ReturnKey.NewLine
        type("See @Design")
        until("file again") { canTap("Design Notes.md") }
        enter()
        assertEquals("See @Design\n", draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }

    @Test fun `the plus can polish a short prompt and undo without sending`() = with(stage) {
        offer(Three); open()
        val text = "fix the padding"
        type(text); turn(400)
        tap("Add photos or files"); turn(500)
        shot("plus-polish")
        tap("Polish")
        until("a polish request") { smart.asked.any { it.second == text } }
        smart.finishes("polish:" + Drafts.thread(host.id, "t"), "Fix the padding.")
        until("the polished text") { draft().string == "Fix the padding." }
        turn(800); tap("Undo")
        until("the original text") { draft().string == text }
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }
}

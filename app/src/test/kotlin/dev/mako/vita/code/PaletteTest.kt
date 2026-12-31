package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.MarkWords
import dev.mako.vita.code.data.bookmarkIds
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.parseQuote
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteEnterTest {
    @Test
    fun `pressing Enter in the same frame as the last edit never opens the old result`() = search {
        val field = stops().last { SemanticsActions.SetText in it.config }
        field.config[SemanticsActions.SetText].action!!(AnnotatedString("calendar"))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteGoTest {
    @Test
    fun `a reply bookmarked in a chat can be quoted from Home without sending`() = StandInMac().use { mac ->
        Talk(mac, "notes", "Local itinerary").apply { turn("Where next?", "Walk to the lighthouse."); tell() }
        withTestPhone {
            val host = join(mac)
            follow("vitacode://threads/${host.id}/notes")
            until("the reply menu") { hears("More about this answer") }
            tap("More about this answer")
            tap("Bookmark")
            val marks = bookmarkIds(host.id, "notes")
            until("saved") { graph.prefs[marks].size == 1 }
            back()
            until("Home") { workspace.main.layers.isEmpty() }
            workspace.fromList.open(Route.Bookmarks)
            tap("Quote in original chat")
            val draft = graph.drafts.open(Drafts.thread(host.id, "notes"))
            until("the original composer") { app.watch.openThread == host.id to "notes" && draft.string.isNotEmpty() }
            val quote = checkNotNull(parseQuote(draft.string.trim()))
            assertEquals(graph.prefs[marks].single(), quote.messageId)
            assertEquals("Walk to the lighthouse.", quote.text)
            assertEquals(0, mac.asked("message.dispatch").size)
        }
    }

    @Test
    fun `the bookmarks action opens the saved message and Back returns to the list`() = StandInMac().use { mac ->
        mac.thread("notes", """{"title":"Local itinerary"}""")
        withTestPhone {
            val computer = join(mac)
            graph.marks.set(computer, "notes", "m", MarkWords("Walk to the lighthouse"))
            ctrl(KeyEvent.KEYCODE_K)
            until("the palette") { sees("Find anything") }
            type(">bookmarks")
            tap("Bookmarks")
            until("the bookmarked reply") { sees("Walk to the lighthouse") }
            tap("Walk to the lighthouse")
            until("the message") { (workspace.main.top as? Route.Thread)?.itemId == "m" }
            assertEquals("notes", (workspace.main.top as Route.Thread).threadId)
            back()
            until("the list again") { workspace.main.top == Route.Bookmarks && sees("Walk to the lighthouse") }
        }
    }

    @Test
    fun `a fast computer can answer while another is still searching and moved threads stay hidden`() =
        StandInMac().use { mac ->
            StandInMac(id = "stand-in-2", label = "Office").use { other ->
                mac.thread("notes", """{"title":"Local itinerary"}""")
                mac.thread("old", """{"title":"Old itinerary","handoff":{"state":"departed","handoffId":"h","environmentId":"stand-in-2","label":"Office","threadId":"there"}}""")
                val gate = CountDownLatch(1)
                other.answers["orchestration.searchThreads"] = {
                    gate.await(10, TimeUnit.SECONDS)
                    json("""{"matches":[]}""")
                }
                mac.answers["orchestration.searchThreads"] = {
                    json("""{"matches":[{"threadId":"notes","messageId":"m","snippet":"lighthouse","source":"assistant","quality":1,"hits":1,"messageCreatedAt":"${Instant.now()}"}]}""")
                }
                with(Phone()) {
                    try {
                        join(mac)
                        join(other)
                        ctrl(KeyEvent.KEYCODE_K)
                        until("palette") { sees("Find anything") }
                        type("lighthouse")
                        until("partial results") { hears("Local itinerary") && sees("Searching messages") }
                        assertFalse(sees("Nothing matches"))
                        gate.countDown()
                        until("all replies") { !sees("Searching messages") }
                        type("itinerary")
                        until("title results") { hears("Local itinerary") && !hears("lighthouse") }
                        assertFalse(hears("Old itinerary"))
                    } finally {
                        gate.countDown()
                        end()
                    }
                }
            }
        }

    @Test
    fun `action search goes directly to appearance settings`() = StandInMac().use { mac ->
        with(Phone()) {
            join(mac)
            ctrl(KeyEvent.KEYCODE_K)
            until("palette") { sees("Find anything") }
            type(">appearance")
            until("settings result") { hears("Appearance") }
            stops().last { SemanticsActions.OnImeAction in it.config }.config[SemanticsActions.OnImeAction].action!!()
            until("appearance page") { sees("Appearance and language") && sees("Look") && !sees("Find anything") }
            end()
        }
    }

    @Test
    fun `the phone keyboard's Go opens the current selection`() = search {
        type("calendar")
        until("the new result") { hears("Office calendar") }
        val field = stops().last { SemanticsActions.OnImeAction in it.config }
        field.config[SemanticsActions.OnImeAction].action!!()
    }
}

private fun search(submit: Phone.() -> Unit) = StandInMac().use { mac ->
    mac.thread("a", """{"title":"Local itinerary"}""")
    mac.thread("b", """{"title":"Office calendar"}""")
    with(Phone()) {
        join(mac)
        ctrl(KeyEvent.KEYCODE_K)
        until("the palette") { sees("Find anything") }
        type("itinerary")
        until("the first result") { hears("Local itinerary") && !hears("Office calendar") }
        submit()
        until("a thread opens", 5_000) { app.watch.openThread != null }
        assertEquals(mac.id to "b", app.watch.openThread)
        end()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteComputerTest {
    @Test
    fun `another computer can have the same thread id as this one`() = StandInMac().use { mac ->
        StandInMac(id = "stand-in-2", label = "Office").use { other ->
            mac.thread("shared", """{"title":"Local itinerary"}""")
            other.thread("shared", """{"title":"Office calendar"}""")
            with(Phone()) {
                join(mac)
                join(other)
                follow("vitacode://threads/${mac.id}/shared")
                until("the local thread") { app.watch.openThread == mac.id to "shared" }
                ctrl(KeyEvent.KEYCODE_K)
                until("the palette") { sees("Find anything") }
                type("calendar")
                until("the chat on the other computer", 5_000) { hears("Office calendar") }
                tap("Office calendar")
                until("the office thread") { app.watch.openThread == other.id to "shared" }
                end()
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteTest {
    @Test
    fun `with other words it begins at its first row again`() = StandInMac().use { mac ->
        (('A'..'J').map { "Alpha $it" } + "Alpha Beta").forEach { mac.thread(it.replace(' ', '-'), """{"title":"$it"}""") }
        with(Phone()) {
            join(mac)
            /** The first of them in sight, whichever way they are ranked. */
            fun first() = spoken().first { Regex("Alpha .") in it }
            ctrl(KeyEvent.KEYCODE_K); until("the palette") { sees("Find anything") }
            type("beta"); until("one") { hears("Alpha Beta") && !hears("Alpha A") }; turn(300)
            type("a"); until("many") { spoken().count { "Alpha" in it } > 3 }; turn(500); shot("palette-less")
            val shown = first()
            back(); ctrl(KeyEvent.KEYCODE_K); until("the palette again") { sees("Find anything") }
            type("a"); until("many") { spoken().count { "Alpha" in it } > 3 }; turn(500)
            assertEquals("as when it is asked anew", first(), shown)
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteScopeTest {
    @Test
    fun `each result says what it is, and a command names the thread it acts on`() = StandInMac().use { mac ->
        mac.thread("notes", """{"title":"Local itinerary"}""")
        with(Phone()) {
            join(mac)
            follow("vitacode://threads/${mac.id}/notes")
            until("the thread") { app.watch.openThread == mac.id to "notes" }
            ctrl(KeyEvent.KEYCODE_K)
            until("the palette") { sees("Find anything") }
            type(">terminal")
            until("the command") { hears("Terminal") }
            turn(400)
            shot("palette-scope")
            assertEquals("what it is, its thread and its computer: ${spoken()}", 1, spoken().count { it == "Action · Local itinerary · ${StandInMac.Label}" })
            type("shop")
            until("the project") { spoken().any { it.startsWith("Project") } }
            back(); back()
            until("Home") { app.watch.openThread == null }
            ctrl(KeyEvent.KEYCODE_K)
            until("the palette again") { sees("Find anything") }
            type("itinerary")
            until("a thread") { sees("Local itinerary") && spoken().any { it.startsWith("Thread · Shop") } }
            end()
        }
    }
}

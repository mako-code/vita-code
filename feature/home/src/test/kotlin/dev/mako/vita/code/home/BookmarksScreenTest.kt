package dev.mako.vita.code.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextRange
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.MarkExcerpts
import dev.mako.vita.code.data.MarkWords
import dev.mako.vita.code.data.bookmarkIds
import dev.mako.vita.code.data.bookmarkKey
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.parseQuote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookmarksScreenTest {
    @Test fun `quoting an offline search result appends the full reply only to its own draft`() = StandInMac().use { mac ->
        mac.thread("a:b", """{"title":"Build"}""")
        HomeStage(mac) { BookmarksScreen() }.use { stage ->
            val graph = stage.graph
            val connection = graph.environments.find(mac.id)!!
            val draft = graph.drafts.open(Drafts.thread(mac.id, "a:b"))
            draft.setText("Keep this")
            draft.text.edit { selection = TextRange(0, length) }
            val text = "One **important** thing. " + "Try again. ".repeat(24) + "Check the logs."
            graph.marks.set(connection, "a:b", "c:d", MarkWords("One important thing.", asked = "Why?", fullText = text))
            mac.away = true
            stage.until("offline") { !stage.online && stage.sees("Read full message") }
            stage.type("logs")
            stage.until("excerpt at the end") { stage.sees("Check the logs.") && !stage.sees("One important thing.") }
            stage.press("Quote in original chat")
            stage.until("original thread") { stage.opened == listOf("a:b") }
            assertTrue(draft.string.startsWith("Keep this\n"))
            val quote = checkNotNull(parseQuote(draft.string.substringAfter('\n').trim()))
            assertEquals(mac.id, quote.environmentId)
            assertEquals("a:b", quote.threadId)
            assertEquals("c:d", quote.messageId)
            assertEquals(text.replace("**", ""), quote.text)
            assertTrue(mac.asked("message.dispatch").isEmpty())
        }
    }

    @Test fun `requests and read only sessions never offer a reply quote`() = StandInMac().use { mac ->
        mac.scopes = mac.scopes - Scope.OrchestrationOperate.wire
        HomeStage(mac) { BookmarksScreen() }.use { stage ->
            val graph = stage.graph
            val connection = graph.environments.find(mac.id)!!
            graph.marks.set(connection, "a", "m", MarkWords("A saved answer", asked = "Question"))
            stage.until("read access") { stage.sees("A saved answer") }
            stage.watch(300)
            assertFalse(stage.sees("Quote in original chat"))
        }
    }

    @Test fun `a long answer cannot replace a draft with a truncated quotation`() = StandInMac().use { mac ->
        HomeStage(mac) { BookmarksScreen() }.use { stage ->
            val graph = stage.graph
            val connection = graph.environments.find(mac.id)!!
            graph.marks.set(connection, "a", "q", MarkWords("A saved request"))
            stage.until("request") { stage.sees("A saved request") }
            stage.watch(300)
            assertFalse(stage.sees("Quote in original chat"))
            val draft = graph.drafts.open(Drafts.thread(mac.id, "a"))
            draft.setText("Keep this")
            graph.marks.set(connection, "a", "r", MarkWords("Part one", asked = "Question", fullText = "Long answer. ".repeat(700)))
            stage.press("Quote in original chat")
            stage.watch(500)
            assertEquals("Keep this", draft.string)
            assertTrue(stage.opened.isEmpty())
        }
    }

    @Test fun `the Home filter opens bookmarks`() = StandInMac().use { mac ->
        mac.thread("a", """{"title":"Choose a photo"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.press("Filter and more")
            stage.rest(600)
            stage.press("Bookmarks")
            stage.until("bookmark page") { stage.opened == listOf(Route.Bookmarks.toString()) }
        }
    }

    @Test fun `search finds the question offline, opens its answer and removes it in both places`() = StandInMac().use { mac ->
        mac.thread("a:b", """{"title":"New title"}""")
        var opened: Route? = null
        HomeStage(mac) {
            val parent = LocalNavigator.current
            val navigator = remember {
                object : Navigator by parent {
                    override fun open(route: Route, origin: Rect?, originRadius: Float) { opened = route }
                }
            }
            CompositionLocalProvider(LocalNavigator provides navigator) { BookmarksScreen() }
        }.use { stage ->
            val graph = stage.graph
            val connection = graph.environments.find(mac.id)!!
            val answer = MarkWords("Use a smaller bitmap.", asked = "What caused the crash?", title = "Old title", markedAt = 1234)
            graph.prefs[MarkExcerpts.All] = mapOf("${mac.id}/old" to mapOf("1:t:m" to MarkWords("Old pairing")))
            graph.marks.set(connection, "a:b", "c", answer)
            graph.marks.set(connection, "a", "b:c", MarkWords("Another answer", title = "An older chat"))
            mac.away = true
            stage.until("both, with one offline") { !stage.online && stage.sees("Use a smaller bitmap.") && stage.sees("Another answer") }
            assertFalse(stage.sees("Old pairing"))
            stage.type("CRASH")
            stage.until("only that reply") { !stage.sees("Another answer") && stage.sees("New title") }
            assertTrue(mac.asked("orchestration.searchThreads").isEmpty())
            assertEquals(0, mac.followed("orchestration.subscribeThread/a:b"))
            stage.press("Use a smaller bitmap.")
            assertEquals(Route.Thread(mac.id, "a:b", "New title", "c"), opened)
            stage.press("Remove bookmark")
            stage.until("no match") { stage.sees("Nothing found") }
            graph.marks.refresh(connection, "a:b", mapOf("c" to answer))
            assertEquals(emptyList<String>(), graph.prefs[bookmarkIds(mac.id, "a:b")])
            assertEquals(listOf("b:c"), graph.prefs[bookmarkIds(mac.id, "a")])
            assertEquals(setOf(bookmarkKey("a", "b:c")), graph.prefs[MarkExcerpts.All].getValue(connection.saved.pairing).keys)
            stage.press("Show all")
            stage.until("remaining bookmark") { stage.sees("Another answer") }
        }
    }

    @Test fun `filters keep the same message on different computers apart and work with old excerpts`() = StandInMac().use { one ->
        StandInMac(id = "other", label = "Attic Mac").use { two ->
            one.thread("t", """{"title":"Prepare checkout"}""")
            two.thread("t", """{"title":"Choose colors"}""")
            two.projects = two.projects.map { it.replace("Shop", "Website") }
            HomeStage(one, two) { BookmarksScreen() }.use { stage ->
                val graph = stage.graph
                val first = "The checkout now keeps the cart when a payment fails."
                val second = "Use navy on white for the primary button. The outline stays visible in dark mode."
                for ((mac, text) in listOf(one to first, two to second)) {
                    val connection = graph.environments.find(mac.id)!!
                    graph.prefs[bookmarkIds(mac.id, "t")] = listOf("message")
                    graph.marks.keep(connection.saved.pairing, mapOf("1:t:message" to MarkWords(text, asked = if (mac === one) "What changed in the last patch?" else null)), reads = true)
                }
                stage.until("both") { stage.sees(first) && stage.sees(second) }
                stage.rest(600)
                stage.shot("bookmarks")
                stage.press("Filter and more"); stage.rest(600); stage.press("Project"); stage.rest(600); stage.press("Website")
                stage.until("only the chosen project") { !stage.sees(first) && stage.sees(second) }
                stage.rest(600)
                stage.press("Filter and more, on"); stage.rest(600); stage.press("Computer"); stage.rest(600); stage.press("Studio Mac")
                stage.until("only the chosen computer") { stage.sees(first) && !stage.sees(second) }
                stage.rest(600)
                stage.press("Filter and more, on"); stage.rest(600); stage.press("Reset filters")
                stage.until("all again") { stage.sees(first) && stage.sees(second) }
            }
        }
    }

    @Test fun `the whole saved reply can be searched and read with no chat on the phone or network`() = StandInMac().use { mac ->
        HomeStage(mac) { BookmarksScreen() }.use { stage ->
            val graph = stage.graph
            val connection = graph.environments.find(mac.id)!!
            val opening = "The test fixture kept the previous session."
            val body = opening + "\n\n" + "Close the fixture between tests. ".repeat(9) + "\nThe final assertion checks the response headers."
            graph.marks.set(connection, "not-cached", "m", MarkWords(opening, title = "Tests", fullText = body))
            mac.away = true
            stage.until("an excerpt offline") { !stage.online && stage.sees(opening) && stage.sees("Read full message") }
            assertFalse(stage.sees("response headers"))
            stage.type("HEADERS")
            stage.until("matching excerpt from the end of the reply") { stage.sees("response headers") }
            assertFalse(stage.sees(opening))
            stage.press("Read full message")
            stage.until("complete saved message") { body in stage.words() }
            stage.press("Collapse message")
            stage.until("matching excerpt again") { !stage.sees(opening) && stage.sees("response headers") }
            assertTrue(mac.asked("orchestration.searchThreads").isEmpty())
            assertEquals(0, mac.followed("orchestration.subscribeThread/not-cached"))
            stage.press("Remove bookmark")
            stage.until("no remaining search result") { stage.sees("Nothing found") && !stage.sees("response headers") }
        }
    }

    @Test fun `no saved words are visible through a session without read access`() = StandInMac().use { mac ->
        mac.scopes = mac.scopes - Scope.OrchestrationRead.wire
        HomeStage(mac) { BookmarksScreen() }.use { stage ->
            val graph = stage.graph
            val connection = graph.environments.find(mac.id)!!
            graph.prefs[MarkExcerpts.All] = mapOf(
                connection.saved.pairing to mapOf("1:t:m" to MarkWords("Access revoked")),
            )
            graph.marks.set(connection, "t", "other", MarkWords("New bookmark", fullText = "No copy should be saved"))
            stage.watch(300)
            assertFalse(stage.sees("Access revoked") || stage.sees("New bookmark"))
            assertTrue(graph.prefs[bookmarkIds(mac.id, "t")].isEmpty())
            assertTrue(stage.sees("No bookmarks yet"))
        }
    }
}

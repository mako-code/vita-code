package dev.mako.vita.code

import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Title = "Smooth chats list"
private const val Able = """{"threadSettlement":true,"threadSnooze":true,"threadWorkspaceMoves":true,"threadTitleRegeneration":true,"threadAutoSettleOptOut":true,"peerLinks":true}"""
private const val Computers = """{"options":[{"environmentId":"studio","label":"Studio","projectId":"p","projectSelectionRequired":false,"projectChoices":[]}]}"""

/** The names in the menu that is open, from its first tile to its last row. */
private fun Phone.choices(): List<String> = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.lastOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) != null }?.let { pane ->
    fun under(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> = node.children.flatMap { listOf(it) + under(it) }
    under(pane).filter { SemanticsActions.OnClick in it.config }.mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
}.orEmpty()

private fun Phone.home(mac: StandInMac): EnvironmentConnection = join(mac).also {
    graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
    until("Home") { sees(Title) }; turn(900)
}

private fun Phone.held() { hold(Title); turn(700); assertTrue("the held menu: ${spoken()}", choices().isNotEmpty()) }

private fun Phone.header(host: EnvironmentConnection) {
    follow("vitacode://threads/${host.id}/t")
    until("the conversation", 12_000) { sees("Answer 2.") }; turn(1_200)
    tap(Title); turn(700)
}

private fun Phone.copied() = activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

private fun mac(able: String = Able) = StandInMac(able).also { mac ->
    mac.config = json("""{"settings":{"threadGroupsEnabled":true,"guestSharingEnabled":true},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
    mac.answers["threadHandoff.options"] = { json(Computers) }
    mac.answers["threadHandoff.start"] = { json("""{"state":"departing"}""") }
    mac.answers["guestShare.create"] = { json("""{"url":"https://app.t3.codes/guest/one"}""") }
    Talk(mac, "t", Title).apply { turn("Question 1", "Answer 1."); turn("Question 2", "Answer 2."); tell() }
}

// A test phone starts once in a class, so every class has one test.

/** A thread has one menu, on a list and in its chat. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMenuTest {
    @Test
    fun `the list and the chat name the same things in the same order`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            held(); shot("same-list")
            val list = choices()
            assertEquals(listOf("Settle", "Snooze", "Pin", "Rename"), list.take(4))
            tap("More"); turn(500); shot("same-list-more"); val more = choices(); back(); tap("Share"); turn(500); shot("same-list-share"); val share = choices(); back(); tap("Organize"); turn(500); shot("same-list-organize"); val organize = choices()
            back(); back(); turn(500)

            header(host); shot("same-chat")
            val chat = choices()
            assertEquals(listOf("Settle", "Snooze", "Pin", "Rename"), chat.take(4))
            val shared = list.filter { it in chat }
            assertEquals("in the same order", shared, chat.filter { it in list })
            assertEquals("only what needs the list is missing: $list, $chat", setOf("Select", "Mark unread"), (list - shared.toSet()).toSet() + setOf("Select", "Mark unread"))
            tap("More"); turn(500); assertEquals(more, choices()); shot("same-chat-more"); back()
            tap("Share"); turn(500); assertEquals(share, choices()); back()
            tap("Organize"); turn(500); assertEquals(choices(), organize.filter { it in choices() }); back()
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameLinkTest {
    @Test
    fun `a copied link is a web address in both`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            val link = "https://app.t3.codes/threads/${host.id}/t"
            held(); tap("Share"); tap("Copy link"); turn(500); assertEquals(link, copied())
            activity.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
            header(host); tap("Share"); tap("Copy link"); turn(500); assertEquals(link, copied())
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameMoveTest {
    @Test
    fun `moving says what happens, and waits for a button`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            for (place in listOf("the list", "the chat")) {
                if (place == "the list") held() else header(host)
                tap("More"); tap("Move to another computer"); until("the computers in $place") { sees("Studio") }; turn(500); shot("same-move-${place.takeLast(4)}")
                assertTrue("$place says it", sees("This copy becomes read-only"))
                until("$place says from where to where") { sees("From Studio Mac to Studio") }
                turn(500)
                assertEquals("$place: nothing moves by itself", if (place == "the list") 0 else 1, mac.asked("threadHandoff.start").size)
                tap("Move to Studio"); until("it moves") { mac.asked("threadHandoff.start").size == if (place == "the list") 1 else 2 }; turn(700)
            }
            assertEquals("t", mac.asked("threadHandoff.start").first()["threadId"].str())
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameGuestTest {
    @Test
    fun `a guest link is made only after it was said what the guest sees`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            held(); tap("Share"); tap("Share with a guest"); turn(700); shot("same-guest")
            assertTrue(sees("The guest sees the thread as you do")); assertTrue(mac.asked("guestShare.create").isEmpty())
            until("it may be made") { runCatching { tap("Create link") }; mac.asked("guestShare.create").isNotEmpty() }
            until("the link") { sees("https://app.t3.codes/guest/one") }; back()
            header(host); tap("Share"); tap("Share with a guest"); turn(700)
            assertTrue(sees("The guest sees the thread as you do"))
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameSnoozeTest {
    @Test
    fun `snoozing is the same dial in both`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            held(); tap("Snooze"); turn(700); shot("same-snooze"); val list = spoken().filter { it in listOf("Tomorrow", "1 hour", "Snooze") }; back(); back(); turn(400)
            header(host); tap("Snooze"); turn(700)
            assertEquals(list, spoken().filter { it in listOf("Tomorrow", "1 hour", "Snooze") })
            assertTrue("nothing sleeps before the button", mac.asked("thread.snooze").isEmpty())
            tap("Tomorrow"); tap("Snooze"); until("it sleeps") { mac.asked("thread.snooze").isNotEmpty() }
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameNameTest {
    @Test
    fun `the thread is renamed from its chat too`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            header(host); tap("Rename"); turn(700); type("Calm chats list"); tap("Rename"); until("its new name") { mac.asked("thread.metadata.update").any { it["title"].str() == "Calm chats list" } }
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SameDeleteTest {
    @Test
    fun `a thread deleted in its chat closes the chat`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            header(host); tap("Delete"); turn(500); shot("same-delete")
            assertTrue(sees("Delete for good?")); assertTrue(mac.asked("thread.delete").isEmpty())
            tap("Delete"); until("it is deleted") { mac.asked("thread.delete").isNotEmpty() }
            until("Home again") { !sees("Answer 2.") }
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentMenuTest {
    @Test
    fun `only the newest own message shows that it has a menu`() = mac().use { mac ->
        with(Phone()) {
            val host = home(mac)
            follow("vitacode://threads/${host.id}/t"); until("the conversation", 12_000) { sees("Answer 2.") }; turn(1_200)
            assertEquals("only the newest", 1, spoken().count { it == "More about this message" })
            tap("More about this message"); turn(500); shot("same-message")
            assertEquals(listOf("Copy", "Bookmark", "Share", "Save as prompt", "Copy as a link"), choices().take(5))
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OldComputerMenuTest {
    @Test
    fun `a computer that cannot settle offers to archive, also in the chat`() = mac("""{"threadSnooze":true}""").use { mac ->
        with(Phone()) {
            val host = home(mac)
            held(); assertEquals("Archive", choices().first()); assertFalse("Settle" in choices()); back(); turn(400)
            header(host); assertEquals("Archive", choices().first()); assertFalse("Settle" in choices())
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TurnChangesTest {
    @Test
    fun `the changes of an answer are those of its turn`() = mac().use { mac ->
        fun point(turn: Int, file: String) = """{"id":"c$turn","scopeId":"s","runId":"r$turn","ordinalWithinScope":${turn - 1},"appRunOrdinal":$turn,"status":"ready","capturedAt":"${StandInMac.Then}","files":[{"path":"$file","kind":"modified","additions":3,"deletions":1}]}"""
        Talk(mac, "t", Title).apply {
            turn("Question 1", "Answer 1."); turn("Question 2", "Answer 2.")
            tell("""{"checkpoints":[${point(1, "a.kt")},${point(2, "b.kt")}],"checkpointScopes":[{"id":"s","cwd":"/Users/sam/shop"}]}""")
        }
        mac.answers["orchestration.getTurnDiff"] = { json("""{"diff":"diff --git a/b.kt b/b.kt\n--- a/b.kt\n+++ b/b.kt\n@@ -1 +1 @@\n-old\n+new\n"}""") }
        with(Phone()) {
            val host = home(mac)
            follow("vitacode://threads/${host.id}/t"); until("the conversation", 12_000) { sees("Answer 2.") }; turn(1_200)
            tap("More about this answer"); turn(500); shot("same-answer")
            assertEquals(listOf("New thread from here", "Show changes", "Bookmark", "Share", "Try again"), choices())
            tap("Show changes"); until("the changes of the second turn are asked for") { mac.asked("orchestration.getTurnDiff").isNotEmpty() }
            assertEquals("2", mac.asked("orchestration.getTurnDiff").first()["toTurnCount"].toString())
            end()
        }
    }
}

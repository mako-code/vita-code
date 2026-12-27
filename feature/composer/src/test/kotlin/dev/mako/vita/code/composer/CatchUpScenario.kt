package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatchUp
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

private val answer = """
    Now: The chats list no longer stutters when you scroll fast, and all 214 tests pass. The agent waits to hear how it should hand this over.
    Asks: Commit to main, or open a pull request?
    Changed: app/src/ThreadList.kt | each row keeps its own state
    Changed: ThreadStore.kt | one message redraws one row
    Changed: Scrolling | measured on a slow phone, no late frames
    Next: Open a pull request | Open a pull request with this and put the measurements before and after into its description.
    Next: Commit to main | Commit this to main with a clear message, then tell me the commit hash.
""".trimIndent()
private val files = """"checkpoints":[{"id":"c1","scopeId":"s","runId":"r1","status":"ready","capturedAt":"${StandInMac.Then}","files":[{"path":"app/src/ThreadList.kt"},{"path":"app/src/ThreadStore.kt"}]}]"""

/** "Catch me up" in the message box, from the word to the sent message. */
internal class CatchUpTest : WritingTest() {
    private val approval = """"runtimeRequests":[{"id":"a","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
        "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"ia","item":{"id":"ia","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"a","requestKind":"command","prompt":"git push origin main"}}]"""
    private val now = NowState()
    private var asked = 0

    private fun row(run: String) = """{"latestRunId":"$run","latestRunCompletedAt":"${StandInMac.Then}"}"""
    private fun open() = stage.show {
        now.showLast = { asked++ }
        Box(Modifier.fillMaxSize()) {
            Text((1..14).joinToString("\n\n") { "Every new message rebuilt the whole list, so a fast fling fought with the work behind it." }, Vita.type.body, Modifier.padding(24.dp))
            Box(Modifier.align(Alignment.BottomCenter)) { ChatDock(host.id, "t", host.thread("t"), now) }
        }
    }
    private fun key() = smart.asked.last { it.second == "catch up" }.first
    private fun times() = smart.asked.count { it.second == "catch up" }

    @Test
    fun `it is told in the message box, and one touch answers`() = with(stage) {
        mac.thread("t", row("r1"), "{${StandInMac.Finished},$files}")
        now.missed = true
        open(); until("the offer") { canTap("Catch me up") }; turn(700); shot("1-missed")

        // The first letter is enough of an answer to the offer.
        type("a"); turn(300); assertFalse(sees("Catch me up")); type(""); turn(300); assertFalse("it stays away", sees("Catch me up"))

        // The sign opens both kinds of help over the box, each with what it does.
        tap("Help with writing"); turn(400); shot("2-words")
        for (word in listOf("Catch me up", "Draft a reply")) assertTrue(word, spoken().any { it.startsWith(word) }); assertTrue("the tools stay", words().any { it.startsWith("Model:") })
        pressBack(); assertFalse(spoken().any { it.startsWith("Draft a reply") })
        tap("Help with writing"); tap("Catch me up"); until("it reads") { sees("Reading the thread…") && times() == 1 }; turn(1_800); shot("3-reading")
        assertTrue("the field stays", sees("Reply")); assertFalse(canTap("Copy"))

        // Nothing can be touched before it is whole.
        smart.writes(key(), answer.substringBefore(" with this and")); until("words") { sees("The chats list no longer") }; turn(700); shot("4-writing")
        assertTrue(canTap("Close") && sees("Commit to main, or open a pull request?")); assertFalse(sees("Open a pull request")); assertFalse(sees("Write again"))
        val whole = CatchUp.read(answer, complete = true).text(); assertFalse("not said while it is written", words().any { it == whole })
        smart.finishes(key(), answer); until("it is said as a whole") { words().any { it == whole } }; until("all of it") { canTap("Commit to main") }; turn(2_000); shot("5-done")
        assertFalse("and only once", words().any { it == whole })
        assertTrue("less than half of the page", place("Reply").top - place("Where it stands").top < tall * 0.48f)
        for (part in listOf("Where it stands", "What changed", "What to do next")) assertTrue(part, sees(part))

        // A file leads to its changes, a feature nowhere, and the question to where it was asked.
        tap("ThreadStore.kt", exact = false); assertEquals(Route.Review(host.id, "t", "app/src/ThreadStore.kt"), opened.last())
        assertFalse(canTap("Scrolling   measured on a slow phone, no late frames"))
        keyboard(true); turn(900); shot("6-keyboard"); keyboard(false)

        // A finger pulls it down, a little is not enough, and Back closes it as well.
        drag("The chats list", 40f); assertTrue("it springs back", sees("What changed"))
        drag("The chats list", 260f); assertFalse("it is gone", sees("What changed")); assertTrue(draft().blank)
        fun again() { tap("Help with writing"); tap("Catch me up"); until("at once") { canTap("Commit to main") }; turn(700); assertEquals(1, times()) }
        again(); tap("Help with writing"); pressBack(); assertTrue("Back takes the words first", sees("What changed") && !canTap("Draft a reply"))
        pressBack(); assertFalse(sees("What changed")); again()

        // A step is put into the field, and nothing is sent.
        tap("Open a pull request"); turn(900); shot("7-step")
        assertEquals("Open a pull request with this and put the measurements before and after into its description.", draft().string)
        assertTrue(mac.asked("message.dispatch").isEmpty()); assertFalse("one line is left", sees("What changed"))
        tap("The chats list", exact = false); until("open again") { canTap("Commit to main") }; assertEquals("it was not written again", 1, times())
        tap("Commit to main"); turn(500); assertEquals("the next step takes its place", "Commit this to main with a clear message, then tell me the commit hash.", draft().string)
        type("My own words"); tap("The chats list", exact = false); tap("Commit to main"); turn(500)
        assertEquals("My own words\n\nCommit this to main with a clear message, then tell me the commit hash.", draft().string)
        tap("The chats list", exact = false); tap("Commit to main, or open a pull request?"); assertEquals(1, asked); turn(600); assertFalse(sees("What changed"))

        // Sending closes it.
        tap("Send"); until("sent") { mac.asked("message.dispatch").size == 1 }; turn(900); assertFalse(sees("The chats list")); shot("8-sent")

        // Until something new happens it is there at once, then it is written anew.
        assertTrue(mac.asked("message.dispatch").single()["text"].str()!!.startsWith("My own words"))
        mac.thread("t", row("r2"), "{${StandInMac.Finished},$approval,$files}"); until("a request") { sees("Run this command?") || sees("git push origin main") }
        turn(900); shot("9-approval")
        assertFalse("the approval has the box", canTap("Help with writing"))
        tap("Approval"); turn(400)
        assertFalse("the pen stays the pen", canTap("Catch me up")); tap("Help with writing"); turn(400)
        assertTrue("${spoken()}", spoken().any { it == "Draft a reply. Answer its question first" }); shot("9-asks"); tap("Catch me up"); until("anew") { times() == 2 }
        smart.finishes(key(), answer.lines().filterNot { it.startsWith("Asks") }.joinToString("\n")); until("it") { sees("What changed") }; turn(1_000); shot("10-approval-steps-back")
        tap("Close"); turn(900); assertFalse(sees("What changed")); tap("Help with writing"); tap("Catch me up"); until("at once") { sees("What changed") }; assertEquals(2, times())

        // A failure says why, and can be tried again.
        tap("Write again"); until("again") { times() == 3 && sees("Reading the thread…") }
        smart.fails(key(), "Codex has reached its limit."); until("why") { sees("Codex has reached its limit.") }; turn(700); shot("11-failed")
        tap("Try again"); until("again") { times() == 4 }
        smart.finishes(key(), "I can't tell what happened here."); until("plain text") { sees("I can't tell what happened here.") }; turn(600); shot("12-plain")
    }
}

/** The same in one look, for the eye. Drawn only where pictures are asked for. */
internal abstract class CatchUpLook(private val look: String) : WritingTest(look = look) {
    override fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    @Test
    fun `in every state`() = with(stage) {
        val name = look.replace(Regex("[^A-Za-z0-9.]+"), "-").trim('-').ifEmpty { "dark" }
        fun say(id: Int) = Language.resources.getString(id)
        val row = """{"latestRunId":"r1","latestRunCompletedAt":"${StandInMac.Then}"}"""
        mac.thread("t", row, "{${StandInMac.Finished},$files}")
        val now = NowState().apply { missed = true }
        show {
            Box(Modifier.fillMaxSize()) {
                Text((1..14).joinToString("\n\n") { "Every new message rebuilt the whole list, so a fast fling fought with the work behind it." }, Vita.type.body, Modifier.padding(24.dp))
                Box(Modifier.align(Alignment.BottomCenter)) { ChatDock(host.id, "t", host.thread("t"), now) }
            }
        }
        until("the offer") { canTap(say(R.string.composer_catch_me_up)) }; turn(700); shot("$name-1-missed"); now.missed = false
        tap(say(R.string.composer_help_with_writing)); turn(500); shot("$name-2-words")
        tap(say(R.string.composer_catch_me_up)); until("it reads") { smart.asked.isNotEmpty() }; turn(2_500); shot("$name-3-reading")
        val key = smart.asked.last().first
        smart.writes(key, answer.substringBefore("stutters")); turn(500); smart.writes(key, answer.substringBefore(" one row")); turn(900); shot("$name-4-writing")
        smart.finishes(key, answer); turn(1_200); shot("$name-5-done")
        keyboard(true); turn(1_000); shot("$name-6-keyboard"); keyboard(false); turn(500)
        Help.of(draft(), smart, ThreadKey(host.id, "t")).catchUp!!.fold(); draft().setText("Yes, open a pull request."); turn(900); shot("$name-7-folded")
        assertTrue("there is room to send", canTap(say(R.string.composer_send)))
    }
}

internal class CatchUpDark : CatchUpLook("")
internal class CatchUpLight : CatchUpLook("light")
internal class CatchUpSmall : CatchUpLook("+w320dp-h640dp")
internal class CatchUpLarge : CatchUpLook("2.0")
internal class CatchUpSmallLarge : CatchUpLook("+w320dp-h640dp,2.0,light")
internal class CatchUpTurned : CatchUpLook("rtl")
internal class CatchUpStill : CatchUpLook("still")
internal class CatchUpGerman : CatchUpLook("+de,language=de")
internal class CatchUpJapanese : CatchUpLook("+ja,language=ja,light")

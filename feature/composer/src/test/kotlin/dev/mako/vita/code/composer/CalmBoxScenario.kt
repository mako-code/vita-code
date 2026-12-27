package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.net.Uri
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Row = """{"latestRunId":"r1","latestRunCompletedAt":"${StandInMac.Then}"}"""
private const val Approval = """"runtimeRequests":[{"id":"a","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
    "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"ia","item":{"id":"ia","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"a","requestKind":"command","prompt":"git push origin main"}}]"""
private const val Question = """"runtimeRequests":[{"id":"q","kind":"user_input","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
    "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"iq","item":{"id":"iq","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","questions":[
    {"id":"q1","header":"Design","question":"Which design?","options":[{"label":"Plain"},{"label":"Rich"}]}]}}]"""
private const val Long = "The settings page should scroll as smoothly as the list does. "
private val Answer = """
    Now: The chats list no longer stutters when you scroll fast, and all 214 tests pass. The agent waits to hear how it should hand this over.
    Changed: ThreadList.kt | each row keeps its own state
    Changed: ThreadStore.kt | one message redraws one row
    Next: Open a pull request | Open a pull request with this.
    Next: Commit to main | Commit this to main.
""".trimIndent()

/** Every change of the box's shape goes one way, on one spring, and arrives. Three of them, because each takes its time. */
internal abstract class CalmBox : WritingTest() {
    protected abstract fun Stage.play(film: Film, now: NowState)
    protected fun rest() = stage.turn(700)

    @Test
    fun `the box never turns around and never leaps`() = with(stage) {
        val film = Film(this)
        mac.thread("t", Row, "{${StandInMac.Finished}}")
        film.open(host); until("the box") { sees("Reply") }; turn(900)
        play(film, film.now)
        film.tell()
        assertTrue(film.takes.filterNot { it.calm }.joinToString("\n", "\n"), film.takes.all { it.calm })
    }
}

internal class CalmBoxTest : CalmBox() {
    override fun Stage.play(film: Film, now: NowState) {
        val working = NowLine(NowLine.Kind.Working, "Editing ThreadList.kt", 1_000, 2)

        film.take("line comes") { now.line = working }
        film.take("line changes") { now.line = working.copy(text = "Running all of the tests once more") }
        film.take("slim with line") { now.reading = true }
        film.take("open with line") { now.reading = false }
        film.take("slim, turned around", turns = 1, during = { if (it == 7) now.reading = false }) { now.reading = true }
        film.take("slim, line goes at once") { now.reading = true; now.line = null }
        film.take("line comes while slim") { now.line = working }
        film.take("line goes while slim") { now.line = null }
        film.take("open without line") { now.reading = false }
        film.take("line comes as it opens", turns = 1, during = { if (it == 5) now.line = working }) { now.reading = true; now.reading = false }
        film.take("line goes") { now.line = null }

        // Waiting for the picker advances the test clock. Start filming before the result is
        // attached so a slow import cannot hide the first frames of the spring.
        val dot = folder.resolve("dot.png")
        dot.outputStream().use { Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 90, it) }
        val picked = wait { importUri(graph.context, graph.drafts.files, Uri.fromFile(dot), resize = false, limit = null) }
        val up = film.take("strip comes") { draft().attach(listOf(picked)) }
        assertTrue("The strip opened", up.top.last() > up.top.first() + 40f)
        rest()
        val down = film.take("strip goes") { draft().detach(draft().files.single().id) }
        assertTrue("The strip closed", down.top.last() < down.top.first() - 40f)
        rest()
        film.take("many words") { draft().setText(Long.repeat(12)) }
        film.take("words go") { draft().setText("") }

        // A finger in the field, and the keyboard with it.
        type("a"); type(""); rest()
        film.take("keyboard comes") { film.begin(true) }
        film.take("keyboard goes") { film.begin(false) }
        film.take("keyboard turns around", turns = 1, during = { if (it == 8) film.begin(false) }) { film.begin(true) }
        now.reading = true; now.line = working; rest()
        film.take("keyboard comes, slim with line") { film.begin(true) }
        film.take("keyboard goes, slim with line") { film.begin(false) }
        now.reading = false; now.line = null; rest()
        draft().setText(Long.repeat(14)); rest()
        film.take("keyboard comes, many words") { film.begin(true) }
        film.take("keyboard goes, many words") { film.begin(false) }
        film.take("keyboard turns over a long draft", turns = 1, during = { if (it == 6) film.begin(false) }) { film.begin(true) }
        frameTime = java.time.Duration.ofNanos(1_000_000_000L / 120)
        film.take("long draft at 120 Hz, keyboard opens", count = 88) { film.begin(true) }
        film.take("long draft at 120 Hz, keyboard closes", count = 88) { film.begin(false) }
        draft().setText(""); rest()

    }
}

/** Something to decide, and a question in place of the box. */
internal class CalmBoxAskedTest : CalmBox() {
    override fun Stage.play(film: Film, now: NowState) {
        type("a"); type(""); rest()
        film.take("approval comes") { mac.thread("t", Row, "{${StandInMac.Running},$Approval}"); until("it") { sees("git push origin main") } }
        film.take("approval, keyboard comes", turns = 1) { film.begin(true) }
        film.take("approval, keyboard goes", turns = 1) { film.begin(false) }
        film.take("approval goes") { mac.thread("t", Row, "{${StandInMac.Finished}}") }; rest()
        org.junit.Assert.assertFalse("the command has left the composer", sees("git push origin main"))
        film.take("question comes") { mac.thread("t", Row, "{${StandInMac.Running},$Question}"); until("it") { sees("Which design?") } }; rest()
        film.take("question goes") { mac.thread("t", Row, "{${StandInMac.Finished}}") }; rest()
        draft().setText(Long.repeat(6)); rest()
        film.take("question comes over words") { mac.thread("t", Row, "{${StandInMac.Running},$Question}"); until("it") { sees("Which design?") } }; rest()
        film.take("question goes over words") { mac.thread("t", Row, "{${StandInMac.Finished}}") }; rest()
        draft().setText(""); now.reading = true; rest()
        film.take("question comes while slim") { mac.thread("t", Row, "{${StandInMac.Running},$Question}"); until("it") { sees("Which design?") } }; rest()
        film.take("question goes while slim") { mac.thread("t", Row, "{${StandInMac.Finished}}") }; rest()
        now.reading = false; rest()

    }
}

/** Catch me up, on every way it has. */
internal class CalmBoxToldTest : CalmBox() {
    override fun Stage.play(film: Film, now: NowState) {
        type("a"); type(""); rest()
        fun about() = Help.of(draft(), smart, ThreadKey(host.id, "t")).catchUp!!
        fun key() = smart.asked.last { it.second == "catch up" }.first
        until("the offer") { canTap("Catch me up") || canTap("Help with writing") }
        film.take("told") { about().open("catchup:film") }; smart.asked.last()
        film.take("first words") { smart.writes(key(), Answer.take(60)) }
        film.take("more words") { smart.writes(key(), Answer.take(230)) }
        film.take("all words") { smart.finishes(key(), Answer) }
        film.take("folds") { about().fold() }
        film.take("unfolds") { about().unfold() }
        film.take("closes") { about().close() }
        film.take("opens again") { about().open(key()) }
        film.take("written again") { about().write() }
        film.take("again all words") { smart.finishes(key(), Answer) }
        film.take("told, keyboard comes") { film.begin(true) }
        film.take("told, keyboard goes") { film.begin(false) }
        film.take("folds as the keyboard comes", turns = 1, during = { if (it == 6) draft().setText("Yes") }) { film.begin(true) }
        film.take("unfolds with the keyboard") { about().unfold() }
        film.take("closes as the keyboard goes", turns = 1, during = { if (it == 5) about().close() }) { film.begin(false) }
        film.take("opens as the keyboard comes", turns = 1, during = { if (it == 5) about().open(key()) }) { film.begin(true) }
        film.take("closes with the keyboard") { about().close() }
        film.take("opens, turned around", turns = 1, during = { if (it == 7) about().close() }) { about().open(key()) }
        draft().setText(""); film.begin(false); film.take("rest") {}; rest()

        // Everything at once.
        about().open(key()); draft().setText(Long.repeat(14)); about().unfold(); rest()
        film.take("told over many words, keyboard comes") { film.begin(true) }
        film.take("told over many words, keyboard goes") { film.begin(false) }
        about().close(); rest()
        film.take("two lines more") { draft().setText("One\nTwo\nThree") }
    }
}

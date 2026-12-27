package dev.mako.vita.code.composer

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.text.TextRange
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private val longText = (1..24).joinToString("\n") { "Line $it of the message." }

internal class ComposerDraftTest : WritingTest() {
    @Test fun `a focused draft comes to rest with the keyboard up and after it leaves`() = with(stage) {
        thread(host, "t")
        until("the box") { sees("Reply") }
        val words = "Check on small phones and tablets"
        type(words)
        for (shown in listOf(true, false)) {
            keyboard(shown)
            turn(1_000)
            assertEquals(words, writesIn())
            val before = changes
            repeat(30) { turn(16) }
            // A cursor blink or an answer from the computer can update the screen. A focused
            // field must never schedule a fresh composition on every frame all by itself.
            assertTrue("keyboard=$shown, ${changes - before} changes in 30 frames", changes - before < 10)
        }
    }

    @Test fun `folding keeps the selection and attached picture and never sends`() = with(stage) {
        thread(host, "t")
        until("the box") { sees("Reply") }
        type("short")
        assertFalse(sees("Collapse draft"))
        attach("sample.png", bytes = ByteArrayOutputStream().also {
            Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 90, it)
        }.toByteArray())
        type(longText); keyboard(true)
        val range = TextRange(191, 200)
        draft().text.edit { selection = range }
        turn(800); shot("draft-long")
        assertTrue(whole("Collapse draft"))
        val top = place("Collapse draft").top
        tap("Collapse draft"); turn(700); shot("draft-short")
        assertTrue("freed room", place("Expand draft").top > top)
        assertTrue(whole("Send"))
        assertFalse(sees("Remove sample.png"))
        tap("Expand draft"); turn(700); shot("draft-restored")
        assertEquals(range, draft().text.selection)
        assertEquals(longText, draft().string)
        assertTrue(canTap("Remove sample.png"))
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }

    @Test fun `a long new thread folds and the next short draft starts open`() = with(stage) {
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("a new thread") { sees("Project: ") }
        type(longText); turn(700); shot("new-draft-long")
        tap("Collapse draft"); turn(600); shot("new-draft-short")
        assertTrue(whole("Expand draft"))
        type("New message"); turn(500)
        assertFalse(sees("Expand draft") || sees("Collapse draft"))
        assertTrue(mac.asked("orchestration.launchThread").isEmpty())
    }
}

@Config(qualifiers = "w640dp-h280dp-land-420dpi")
internal class ComposerLandscapeTest : WritingTest() {
    @Test fun `the draft controls and Send fit in a short window`() = with(stage) {
        thread(host, "t"); until("the field") { sees("Reply") }
        type(longText); turn(700); shot("landscape-expanded")
        assertTrue(whole("Collapse draft") && whole("Send"))
        tap("Collapse draft"); turn(700); shot("landscape-folded")
        assertTrue(whole("Expand draft") && whole("Send"))
    }
}

internal class ComposerLargeTextTest : WritingTest(look = "+w320dp-h640dp,2.0") {
    @Test fun `large text has room to fold and unfold`() = with(stage) {
        thread(host, "t"); until("the field") { sees("Reply") }
        type(longText); keyboard(true); turn(700); shot("large-expanded")
        assertTrue(whole("Collapse draft"))
        tap("Collapse draft"); turn(700); shot("large-folded")
        assertTrue(whole("Expand draft") && whole("Send"))
    }
}

internal class UploadActionsTest : StandInTest() {
    @Test fun `retry all ignores rejected files and individual retry has a single target`() = with(stage) {
        thread(host, "t"); until("the field") { sees("Reply") }
        for ((name, status) in listOf("large.txt" to 413, "a.txt" to 503, "b.txt" to 429, "c.txt" to 503)) {
            mac.uploadAnswers += status
            attach(name)
            until("failed $name") { state(draft().files.last()) is Upload.Failed }
        }
        turn(500); shot("attachments-mixed")
        assertEquals(4, mac.uploadTries.get())
        assertTrue(sees("Server unavailable · a.txt") && sees("Too many requests · b.txt"))
        assertTrue(sees("large.txt is too large.") && canTap("Replace"))
        assertTrue(canTap("Retry all") && !canTap("Send"))
        tap("Retry")
        until("one transfer") { draft().files.count { state(it) is Upload.Done } == 1 }
        assertEquals(5, mac.uploadTries.get())
        tap("Retry all")
        until("retryable files sent") { draft().files.count { state(it) is Upload.Done } == 3 }
        assertEquals(7, mac.uploadTries.get())
        assertFalse(canTap("Send"))
        tap("Remove large.txt")
        until("ready to send") { canTap("Send") }
    }

    @Test fun `a rejected file stays until a valid replacement can take over its chips`() = with(stage) {
        thread(host, "t"); until("the field") { sees("Reply") }
        mac.uploadAnswers += 413
        attach("old.txt")
        val old = draft().files.single()
        until("rejected") { state(old) is Upload.Failed }
        val chip = draft().string
        type("Between $chip and $chip thanks")
        val errors = mutableListOf<String>()
        val attacher = Attacher(graph, draft(), { host.id }, errors::add)
        attacher.replace(old.id, Uri.fromFile(File(folder, "missing.txt")))
        until("invalid replacement") { errors.isNotEmpty() && draft().importing == 0 }
        assertEquals(old, draft().files.single())
        assertTrue(canTap("Replace"))
        val activity = picker()
        tap("Replace")
        val picker = activity.nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)
        activity.receiveResult(picker, Activity.RESULT_CANCELED, null)
        turn(200)
        assertEquals(old, draft().files.single())
        tap("Replace")
        val nextFile = Uri.fromFile(File(folder, "new.txt").also { it.writeText("new") })
        activity.receiveResult(activity.nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(nextFile))
        until("uploaded replacement") { state(draft().files.single()) is Upload.Done }
        val next = draft().files.single()
        assertEquals("new.txt", next.name)
        assertEquals(1, draft().liveRecords().size)
        assertEquals(next.id, draft().liveRecords().single()["attachmentId"].str())
        assertTrue(draft().string.startsWith("Between ") && draft().string.endsWith(" thanks"))
        assertNull("the old upload is dropped before starting its replacement", state(old))
        // The worker can finish after this frame's semantics were built.
        until("Send is enabled after uploading the replacement") { canTap("Send") }
    }
}

internal class LargeUploadTest : StandInTest(look = "+w320dp-h640dp,2.0") {
    @Test fun `attachment recovery fits a narrow window at large text sizes`() = with(stage) {
        thread(host, "t"); until("the field") { sees("Reply") }
        for (name in listOf("Design notes.txt", "A very long filename with spaces.md")) {
            mac.uploadAnswers += 503
            attach(name)
            until("failed $name") { state(draft().files.last()) is Upload.Failed }
        }
        turn(700); shot("attachments-large")
        assertTrue(whole("Retry all") && whole("Remove Design notes.txt"))
        tap("Retry all")
        until("both uploaded") { draft().files.all { state(it) is Upload.Done } }
    }
}

@Config(qualifiers = "w640dp-h280dp-land-420dpi")
internal class ShortUploadTest : StandInTest() {
    @Test fun `a failed upload leaves the keyboard and recovery controls usable in landscape`() = with(stage) {
        thread(host, "t"); until("the field") { sees("Reply") }
        type("Please check the design")
        keyboard(true)
        mac.uploadAnswers += 503
        attach("design.txt")
        until("the retry action") { canTap("Retry") }
        turn(700); shot("attachments-landscape")
        assertTrue("Remove", whole("Remove design.txt"))
        assertTrue("Send", whole("Send"))
        tap("Retry")
        until("ready to send") { canTap("Send") }
    }
}

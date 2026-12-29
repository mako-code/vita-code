package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Then = StandInMac.Then

/** Files go up early, survive trouble, and are never sent twice or lost. C-98 to C-104. */
internal class UploadsTest : StandInTest() {
    @Test
    fun `replacing one file in a frame starts the new upload even though the count never changes`() = with(stage) {
        thread(host, "t")
        until("the box") { sees("Reply") || sees("Ask anything") }
        val visible = draft()
        attach("first.txt")
        val first = visible.files.single()
        until("first upload") { state(first) is Upload.Done }
        // Import on another draft so the picker can hand over the replacement in one UI frame.
        val other = draft("other")
        attach("next.txt", other)
        val next = other.files.single()
        other.detach(next.id)
        graph.uploads.drop(host.id, first)
        visible.detach(first.id)
        assertEquals(0, visible.attach(listOf(next)))
        until("replacement upload") { state(next) is Upload.Done }
        val id = (state(next) as Upload.Done).attachmentId
        assertEquals("next.txt", String(mac.stored.getValue(id).bytes))
        assertEquals(2, mac.uploadTries.get())
    }

    @Test
    fun `uploads that are refused, lost, interrupted or taken back`() = with(stage) {
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }

        // A refusal stays on the file, blocks sending and can be tried again.
        mac.uploadAnswers += 413
        attach("a.txt")
        until("it is refused") { state(draft().files.single()) is Upload.Failed }
        type("Read ${draft().string}"); assertFalse("sending waits for a decision", canTap("Send"))
        turn(900); shot("upload-refused")
        val first = draft().files.single()
        assertEquals(1, mac.uploadTries.get())
        graph.uploads.start(host.id, first)
        until("it is up") { state(first) is Upload.Done }
        tap("Send"); until("sent") { mac.asked("message.dispatch").size == 1 }
        assertEquals((attachmentsOf(mac.asked("message.dispatch").single()).single())["id"].str(), mac.stored.keys.single())
        assertEquals("a.txt", String(mac.stored.values.single().bytes))

        // Taken out, it is deleted there too.
        attach("b.txt"); val second = draft().files.single()
        until("it is up") { state(second) is Upload.Done }
        val id = (state(second) as Upload.Done).attachmentId
        graph.uploads.drop(host.id, second); draft().detach(second.id)
        until("it is gone there") { !mac.stored.containsKey(id) }

        // One the computer threw away meanwhile goes up again on sending.
        draft().clear(); attach("c.txt"); val third = draft().files.single()
        until("it is up") { state(third) is Upload.Done }
        val lost = (state(third) as Upload.Done).attachmentId
        mac.stored.remove(lost)
        type("Again ${draft().string}"); tap("Send"); until("sent") { mac.asked("message.dispatch").size == 2 }
        val again = attachmentsOf(mac.asked("message.dispatch").last()).single()["id"].str()!!
        assertFalse(again == lost); assertEquals("c.txt", String(mac.stored.getValue(again).bytes))

        // Sent while it is still going up, the message waits for that same transfer.
        val tries = mac.uploadTries.get()
        val up = holdUpload()
        attach("d.txt"); type("Slow ${draft().string}"); until("it runs") { state(draft().files.single()) is Upload.Running }
        tap("Queue"); assertTrue("the box is free", draft().string.isBlank())
        assertEquals(1, graph.outbox.entries.value.size); up.countDown()
        until("sent") { mac.asked("message.dispatch").size == 3 }
        assertEquals("one transfer", tries + 1, mac.uploadTries.get())

        // Trouble that passes keeps the message. A refusal gives it back.
        attach("e.txt"); until("it is up") { state(draft().files.single()) is Upload.Done }
        mac.stored.clear(); mac.uploadAnswers += listOf(503, 429, 530)
        type("Kept ${draft().string}"); tap("Send")
        until("sent after all", 40_000) { mac.asked("message.dispatch").size == 4 }
        attach("f.txt"); until("it is up") { state(draft().files.single()) is Upload.Done }
        mac.stored.clear(); mac.uploadAnswers += 415
        type("Refused ${draft().string}"); tap("Send")
        until("it comes back") { "Refused" in draft().string && draft().notice != null }
        assertEquals(1, draft().files.size); assertTrue(graph.outbox.entries.value.isEmpty())
        assertEquals(4, mac.asked("message.dispatch").size)
    }
}

/** A message whose chat was left before the computer showed it there. */
internal class PassedMessageTest : StandInTest() {
    @Test
    fun `a receipt with the same message ID in another chat is still pending there`() = with(stage) {
        mac.thread("other", """{"title":"Another conversation"}""")
        val box = graph.outbox
        val message = OutgoingMessage(messageId = "shared", text = "Check here", model = ModelSelection("codex", "m"))
        wait { box.send(host.id, "other", message) }
        wait { box.send(host.id, "t", message) }
        until("both messages accepted") { box.entries.value.isEmpty() && box.delivered.value.size == 2 }
        thread(host, "t")
        until("the box") { sees("Reply") || sees("Ask anything") }
        mac.thread("t", parts = """{"messages":[{"id":"shared","role":"user","text":"Check here","createdAt":"$Then","updatedAt":"$Then"}]}""")
        until("the open chat saw its message") { box.delivered.value.none { it.threadId == "t" } }
        assertEquals(listOf("other"), box.delivered.value.map { it.threadId })
    }

    @Test
    fun `a message that the thread has long gone on from stands in no chat any more`() = with(stage) {
        wait { graph.outbox.send(host.id, "t", OutgoingMessage(text = "Long ago", model = ModelSelection("codex", "m"))) }
        until("the computer has it") { graph.outbox.entries.value.isEmpty() && graph.outbox.delivered.value.size == 1 }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }; turn(800)
        assertEquals("a thread that is here as a whole may still show it", 1, graph.outbox.delivered.value.size)
        // Only the newest part of a long thread is sent, and that begins after it.
        val later = java.time.Instant.ofEpochMilli(System.currentTimeMillis() + 3_600_000).toString()
        mac.thread("t", parts = """{"runs":[{"id":"r9","ordinal":9,"status":"completed","userMessageId":"u9","requestedAt":"$later","startedAt":"$later","completedAt":"$later"}],"messages":[{"id":"u9","role":"user","text":"Much later","createdAt":"$later","updatedAt":"$later"}]}""", more = """{"hasMoreHistory":true,"historyCursor":"before"}""")
        until("it is let go") { graph.outbox.delivered.value.isEmpty() }

        // The answer to the message that began it was lost, and on the next try the thread was there already.
        wait { graph.outbox.send(host.id, "t", OutgoingMessage(text = "The very first", model = ModelSelection("codex", "m"), place = TaskPlace(host.id, "p"))) }
        until("the computer has had it") { graph.outbox.entries.value.isEmpty() }
        mac.thread("t", parts = """{"runs":[],"messages":[]}""", more = """{"hasMoreHistory":true,"historyCursor":"before"}""")
        until("it is let go too") { graph.outbox.delivered.value.isEmpty() }
    }
}

/** Servers from before uploads, and chips that move between threads. C-47 to C-49, C-107. */
internal class OldServerTest : StandInTest() {
    @Test
    fun `pictures go inside the message and copies bring their file`() = with(stage) {
        mac.thread("u", parts = "{${StandInMac.Finished}}")
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        type("See "); attach("note.txt"); val file = draft().files.single()
        until("it is up") { state(file) is Upload.Done }
        copyAll()
        turn(1_000)
        thread(host, "u"); paste(); 
        until("the file comes along") { draft("u").files.size == 1 && draft("u").importing == 0 }
        val copy = draft("u").files.single()
        assertFalse("a copy of its own", copy.id == file.id)
        assertEquals("note.txt", graph.drafts.files.of(copy).readText())
        assertTrue("See" in draft("u").string)

        // The original can no longer be read anywhere.
        until("the copy is up") { state(copy) is Upload.Done }
        thread(host, "t"); copyAll()
        graph.drafts.files.of(file).delete(); mac.stored.clear()
        draft("u").clear(); thread(host, "u"); type(""); paste()
        until("it says so") { toasts.isNotEmpty() || draft("u").notice != null }

        draft("u").clear()
        pretend<dev.mako.vita.protocol.EnvironmentDescriptor?>(host, "_descriptor") { it!!.copy(capabilities = JsonObject(it.capabilities + ("attachmentUploads" to JsonPrimitive(false)))) }
        mac.answers["assets.persistChatAttachments"] = { asked ->
            JsonObject(mapOf("attachments" to JsonArray(asked["attachments"].arr()!!.map { JsonObject(it.obj()!! - "dataUrl" + ("id" to JsonPrimitive("inline-1"))) })))
        }
        val picture = java.io.ByteArrayOutputStream().also { out -> android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }.toByteArray()
        attach("p.png", draft("u"), picture)
        tap("Send"); until("sent") { mac.asked("message.dispatch").isNotEmpty() }
        val sent = mac.asked("assets.persistChatAttachments").single()["attachments"].arr()!!.single().obj()!!
        assertTrue(sent["dataUrl"].str()!!.startsWith("data:image/"))
        assertEquals("inline-1", attachmentsOf(mac.asked("message.dispatch").single()).single()["id"].str())
        assertTrue("a picture alone still says something", !mac.asked("message.dispatch").single()["text"].str().isNullOrBlank())
    }
}

/** Something with a pasted key, on a computer that keeps keys out of the chat or on one that cannot. */
internal abstract class KeyTest(keeps: Boolean = true) : StandInTest(make = { StandInMac(if (keeps) """{"attachmentUploads":true,"pastedSecretFiles":true,"pastedSecretReferences":true}""" else """{"attachmentUploads":true}""") }) {
    protected val key = "sk-" + "ant-api03-" + "aB3dE5gH7jK9mN2pQ4rS6tUXvW".repeat(4).take(93) + "AA"
}

/** Keys stay out of the chat. C-111 to C-115. */
internal class SecretsTest : KeyTest() {
    @Test
    fun `keys are kept, refused, answered and referred to`() = with(stage) {
        mac.config = JsonObject(mac.config + ("settings" to json("""{"secretProviders":{"vault":{"label":"Team vault"}}}""")))
        mac.answers["secrets.storePasted"] = { json("""{"file":"/private/key-file"}""") }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        type("Use this\n$key"); until("the question") { sees("Keep 1 key private?") }
        assertFalse(key in draft().string)
        shot("keep-private")
        tap("Keep private"); until("the reference") { "/private/key-file" in draft().string }
        assertEquals(key, mac.asked("secrets.storePasted").single()["value"].str())
        assertFalse(key in draft().string)

        // What could not be stored is still not shown.
        draft().clear(); turn(200)
        mac.answers["secrets.storePasted"] = { throw Refusal("SecretStoreError", "The disk is full") }
        type("Use this\n$key"); until("the question") { sees("Keep 1 key private?") }; tap("Keep private")
        until("it says so") { toasts.any { "Paste it again" in it || "paste it again" in it } || draft().notice != null || sees("The disk is full") }
        assertFalse(key in draft().string)

        // A provider's reference instead of a value.
        draft().clear(); turn(700); closeSheets()
        mac.answers["secrets.storePasted"] = { json("""{"file":"/private/other"}""") }
        type("/sec"); until("the command") { sees("/secret") }; tap("/secret"); until("the sheet") { sees("Team vault") }
        tap("Team vault"); type("op://team/api/key", into = "Reference"); type("API_KEY")
        tap("Add to message"); until("the reference") { "API_KEY" in draft().string }
        assertEquals(json("""{"provider":"vault","reference":"op://team/api/key"}"""), mac.asked("secrets.storePasted").last()["reference"])

        // While the agent waits for a secret, a pasted key is meant for it.
        draft().clear(); turn(200); type("Unsent words")
        mac.answers["secrets.answerRequest"] = { JsonObject(emptyMap()) }
        mac.thread("t", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"s1","item":{"id":"s1","type":"secret_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"$Then","label":"Deploy key","reason":"To deploy","secretStatus":"pending"}}]}""")
        until("the card") { sees("Deploy key") }
        draft().clear(); type(key)
        until("it is in the card") { canTap("Save") }
        tap("Save"); until("answered") { mac.asked("secrets.answerRequest").isNotEmpty() }
        assertEquals(key, mac.asked("secrets.answerRequest").single()["answer"].obj()!!["secret"].str())
        assertFalse(key in draft().string)
    }
}

/** A slow line, or a phone that shows no animations: the question is gone before the key is stored. */
internal class LateSecretTest : KeyTest() {
    @Test
    fun `a key is kept though the computer answers after the question is gone`() = with(stage) {
        val gone = java.util.concurrent.CountDownLatch(1)
        mac.answers["secrets.storePasted"] = { gone.await(20, java.util.concurrent.TimeUnit.SECONDS); json("""{"file":"/private/key-file"}""") }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        type("Use this\n$key"); until("the question") { sees("Keep 1 key private?") }
        tap("Keep private"); until("the question is gone") { !sheets.open }
        gone.countDown()
        until("the reference", 5_000) { "/private/key-file" in draft().string }
        assertFalse(key in draft().string)
    }
}

/** Somebody wants the key in the message after all. */
internal class ShownSecretTest : KeyTest() {
    @Test
    fun `a key shown as text stays where it was written`() = with(stage) {
        val words = "Use this\n$key\nand that"
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }

        // From a keyboard's own clipboard.
        type(words); until("the question") { sees("Keep 1 key private?") }
        assertEquals("Use this\nand that", draft().string)
        tap("Paste as text"); turn(700)
        assertEquals(words, draft().string)
        assertFalse("it is asked once", sheets.open)

        // Asked for again, it is the same question.
        draft().clear(); turn(200)
        clip(android.content.ClipData.newPlainText("", words)); paste(); until("the question") { sees("Keep 1 key private?") }
        assertEquals("Use this\nand that", draft().string)
        tap("Paste as text"); turn(700)
        assertEquals(words, draft().string)
        assertFalse("it is asked once", sheets.open)

        // A key and nothing else.
        draft().clear(); turn(200)
        type(key); until("the question") { sees("Keep 1 key private?") }
        assertEquals("", draft().string)
        tap("Paste as text"); turn(700)
        assertEquals(key, draft().string)
        assertFalse("it is asked once", sheets.open)
        assertTrue(mac.asked("secrets.storePasted").isEmpty())
    }
}

/** A computer that keeps no keys, as a new chat has none yet. */
internal class NoSecretsTest : KeyTest(keeps = false) {
    @Test
    fun `lines with a key stand in the message once`() = with(stage) {
        val lines = "DB=1\n$key\nPORT=2"
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        val box = draft()
        // Text that grows without end would never let this test end either.
        val guard = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { _, _ -> if (box.text.text.length > 20 * lines.length) throw AssertionError("The message grows without end") }
        try {
            type(lines); turn(500)
            assertEquals(lines, box.string)
            box.clear(); turn(200)
            clip(android.content.ClipData.newPlainText("", lines)); paste(); turn(500)
            assertEquals(lines, box.string)
            assertFalse(sheets.open)
        } finally {
            guard.dispose()
        }
    }
}

/** Files on an answer, and what becomes of them when somebody else answers. C-108, C-109. */
internal class QuestionFilesTest : StandInTest() {
    private fun ask(request: String, status: String) = """{${StandInMac.Running},
        "runtimeRequests":[{"id":"$request","kind":"user_input","status":"$status","createdAt":"$Then","responseCapability":{"type":"live"}}],
        "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i-$request","item":{"id":"i-$request","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"$Then","requestId":"$request","questions":[
            {"id":"q1","header":"Design","question":"Which design?","options":[{"label":"Plain"},{"label":"Loud"}]},{"id":"q2","header":"Notes","question":"Anything else?","options":[]}]}}]}"""

    @Test
    fun `answers carry files and leftovers move to the message`() = with(stage) {
        mac.thread("t", parts = ask("a", "pending"))
        thread(host, "t"); until("the question") { sees("Which design?") }
        fun answer(request: String, question: String) = graph.drafts.open(Drafts.question(host.id, "t", request, question))
        tap("Plain"); until("the second") { sees("Anything else?") }
        answer("a", "q2").setText("See the note"); attach("note.txt", answer("a", "q2")); turn(300)
        assertTrue(canTap("Send answer") || sees("Send answer"))
        tap("Send answer"); until("answered") { mac.asked("runtime-request.respond").isNotEmpty() }
        val said = mac.asked("runtime-request.respond").single()
        assertEquals("the file goes apart", "See the note note.txt", said["answers"].obj()!!["q2"].str())
        val files = said["attachmentsByQuestionId"].obj()!!
        assertEquals(setOf("q2"), files.keys)
        assertEquals("note.txt", files["q2"].arr()!!.single().obj()!!["name"].str())
        mac.thread("t", parts = "{${StandInMac.Running}}"); turn(600)
        assertTrue("nothing is left over", draft().string.isBlank() && draft().files.isEmpty())

        mac.thread("t", parts = ask("b", "pending")); until("the question") { sees("Which design?") }
        attach("pick.txt", answer("b", "q1")); turn(300)
        tap("Loud"); assertEquals("a choice keeps the file", 1, answer("b", "q1").liveFiles().size)
        answer("b", "q1").clear(); answer("b", "q2").setText("Half an answer"); attach("late.txt", answer("b", "q2")); turn(300)
        mac.thread("t", parts = "{${StandInMac.Running}}")
        until("it moves into the message") { "Half an answer" in draft().string && draft().files.size == 1 }
        assertEquals("late.txt", draft().files.single().name)
    }
}

/** A question that is dismissed was never answered, so what was typed for it is not lost. */
internal class DismissedQuestionTest : StandInTest() {
    @Test
    fun `dismissing gives the words back, and answering does not`() = with(stage) {
        fun ask(id: String, status: String, more: String = "") = """{${StandInMac.Finished},
            "runtimeRequests":[{"id":"$id","kind":"user_input","status":"$status","createdAt":"$Then","responseCapability":{"type":"message"}$more}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i-$id","item":{"id":"i-$id","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"waiting","updatedAt":"$Then","requestId":"$id","responseMode":"message","questions":[
                {"id":"q1","header":"Color","question":"Which color?","options":[{"label":"Red"}]}]}}]}"""
        mac.thread("t", parts = ask("a", "pending"))
        thread(host, "t"); until("the question") { sees("Which color?") }
        graph.drafts.open(Drafts.question(host.id, "t", "a", "q1")).setText("A dark green, like the logo"); turn(400); shot("question-typed")
        mac.answers["thread.user-input.dismiss"] = { mac.thread("t", parts = ask("a", "resolved")); json("""{"sequence":9}""") }
        tap("Dismiss"); until("the words are back") { draft().string == "A dark green, like the logo" }
        until("the card is gone") { !sees("Which color?") }; turn(900); shot("question-dismissed")
        assertTrue("nothing was answered", mac.asked("runtime-request.respond").isEmpty())

        draft().clear(); mac.thread("t", parts = ask("b", "pending")); until("the next") { sees("Which color?") }
        graph.drafts.open(Drafts.question(host.id, "t", "b", "q1")).setText("Blue")
        val shown = android.os.SystemClock.uptimeMillis()
        until("the new question has passed the double-tap guard") { canTap("Send answer") && android.os.SystemClock.uptimeMillis() - shown > 610 }
        // The computer says so before its answer to the call arrives.
        mac.answers["runtime-request.respond"] = { mac.thread("t", parts = ask("b", "resolved", ""","answers":{"q1":"Blue"}""")); Thread.sleep(500); json("""{"sequence":10}""") }
        tap("Send answer"); until("answered") { !sees("Which color?") }; turn(900)
        assertEquals("", draft().string)
    }
}

/** The computer started the side chat, and its answer never arrived. */
internal class LostSideChatTest : StandInTest() {
    @Test
    fun `trying a side chat again does not make a second one`() = with(stage) {
        thread(host, "t"); until("the box") { sees("Reply") }
        // The lid closes in the middle of it and opens again at once.
        mac.answers["thread.fork"] = { mac.away = true; Thread.sleep(300); mac.away = false; json("""{"sequence":9}""") }
        type("/side What is this?"); tap("Send")
        until("the words are back", 30_000) { "What is this?" in draft().string }
        until("the line is back", 40_000) { host.link.value == dev.mako.vita.code.data.Link.Online }
        mac.answers.remove("thread.fork"); turn(500)
        tap("Send"); until("it opens", 30_000) { opened.any { it is Route.Thread } }
        val (lost, again) = mac.asked("thread.fork")
        assertEquals("the same try, which the computer knows", lost["commandId"].str() to lost["targetThreadId"].str(), again["commandId"].str() to again["targetThreadId"].str())
    }
}

/** What only some computers and accounts say. C-08, C-60, C-62, C-63, C-67, C-68, C-123, C-129, C-136, C-137, C-139, C-155, C-170, C-172, C-174, C-215. */
internal class AccountsTest : StandInTest() {
    private fun codex(more: String) = JsonObject(mac.config + ("providers" to JsonArray(listOf(json(StandInMac.provider("codex", "codex", "Codex", more)), json(StandInMac.provider("other", "claudeAgent", "Claude"))))))

    @Test
    fun `limits, goals, feedback, policies and rights`() = with(stage) {
        mac.answers["orchestration.subscribePromptSuggestion"] = { json("""{"runId":"r1","text":"Now write the tests"}""") }
        mac.config = JsonObject(mac.config + ("settings" to json("""{"promptSuggestionsEnabled":true}""")))
        thread(host, "t"); until("the prediction") { sees("Now write the tests") }
        

        // Usage and saved resets.
        mac.config = codex(""""slashCommands":[{"name":"usage-limits","description":"Shows the limits"}],"usageLimits":{"windows":[{"id":"w","label":"Weekly","usedPercent":97,"resetsAt":"2030-03-05T13:00:00Z"}],"resetCredits":{"availableCount":2}}""")
        turn(300); type("/usage"); until("the command") { sees("/usage-limits") }; tap("/usage-limits", first = true)
        until("the limits") { sees("3% left") }
        turn(900); shot("usage")
        mac.answers["provider.consumeResetCredit"] = { json("""{"outcome":"reset"}""") }
        tap("Use"); until("it asks") { sees("Use a saved reset?") }; assertTrue(mac.asked("provider.consumeResetCredit").isEmpty())
        tap("Use it"); until("done") { sees("Done. The limits are cleared.") }
        assertEquals("codex", mac.asked("provider.consumeResetCredit").single()["instanceId"].str())
        closeSheets()

        // Feedback goes nowhere but this stand-in.
        val heard = java.util.concurrent.CountDownLatch(1)
        mac.answers["provider.uploadFeedback"] = { heard.await(20, java.util.concurrent.TimeUnit.SECONDS); json("""{"feedbackId":"fb-7"}""") }
        type("/feedback It forgot the tests"); tap("Send")
        until("sending") { sees("Sending feedback to OpenAI") }; heard.countDown(); until("sent") { sees("fb-7") }
        assertEquals("It forgot the tests", mac.asked("provider.uploadFeedback").single()["reason"].str())
        assertTrue("it is no message", mac.asked("message.dispatch").isEmpty()); tap("Dismiss")
        mac.answers["provider.uploadFeedback"] = { throw Refusal("ProviderError", "The service is down") }
        type("/feedback It lost my notes"); tap("Send"); until("failed") { sees("Feedback was not sent. The service is down") }
        assertEquals("what was written is back", "/feedback It lost my notes", draft().string); tap("Dismiss"); type("")

        // An account that ran dry.
        mac.thread("t", """{"usageLimitResetAt":"2030-03-05T13:00:00.000Z"}""", """{"runs":[{"id":"r1","ordinal":1,"status":"failed","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then","completedAt":"$Then"}],"messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"}],"turnItems":[{"id":"e1","type":"error","threadId":"t","runId":"r1","ordinal":3,"status":"failed","updatedAt":"$Then","failure":{"class":"usage_limit","message":"Limit reached"}}]}""")
        until("the card") { sees("Resume when it resets") }; turn(900); shot("limit")
        tap("Resume when it resets"); until("asked") { mac.asked("thread.metadata.update").size == 1 }
        tap("Snooze until then"); until("asked") { mac.asked("thread.metadata.update").size == 2 }
        val (resume, snooze) = mac.asked("thread.metadata.update").map { it["limitRecovery"].obj()!! }
        assertEquals("r1", resume["runId"].str()); assertEquals("true", resume["autoResume"].toString()); assertEquals("true", snooze["snooze"].toString())
        assertEquals("2030-03-05T13:00:00.000Z", resume["resetAt"].str())

        // A goal is steered without touching the draft.
        mac.thread("t", """{"activeProviderThreadId":"n1"}""", """{${StandInMac.Finished},"providerThreads":[{"id":"n1","appThreadId":"t","goal":{"objective":"All tests pass","status":"paused","tokensUsed":12000,"tokenBudget":50000}}]}""")
        until("the goal") { sees("All tests pass") }; type("Half a thought")
        tap("Goal"); until("its sheet") { sees("Resume goal") }; shot("goal")
        tap("Resume goal"); until("sent") { mac.asked("message.dispatch").any { it["text"].str() == "/goal resume" } }
        turn(700); tap("Goal"); until("its sheet") { sees("Clear goal") }; tap("Clear goal")
        until("sent") { mac.asked("message.dispatch").any { it["text"].str() == "/goal clear" } }
        assertEquals("Half a thought", draft().string.trim())
        turn(700); type("")

        // Declining with a reason, where the agent takes one.
        mac.thread("t", parts = """{${StandInMac.Running},"runtimeRequests":[{"id":"q","kind":"command","status":"pending","createdAt":"$Then","responseCapability":{"type":"live","supportsFeedback":true}}],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i","item":{"id":"i","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"$Then","requestId":"q","requestKind":"command","prompt":"rm -rf build"}}]}""")
        until("the request") { sees("rm -rf build") }
        tap("Approval"); turn(500)
        val sent = mac.asked("message.dispatch").size
        attach("no.txt"); type("Use clean ${draft().string}"); until("it is up") { state(draft().files.single()) is Upload.Done }
        tap("Send"); until("text only") { toasts.any { "text only" in it } || sees("Feedback on a request is text only.") }
        assertTrue(mac.asked("runtime-request.respond").isEmpty())
        draft().clear(); turn(200); type("Use clean instead"); tap("Send")
        until("declined") { mac.asked("runtime-request.respond").isNotEmpty() }
        val declined = mac.asked("runtime-request.respond").single()
        assertEquals("decline", declined["decision"].str()); assertEquals("Use clean instead", declined["feedback"].str())
        turn(300); assertEquals("nothing else is sent", sent, mac.asked("message.dispatch").size); assertTrue(draft().string.isBlank())

        // A guest's message can be removed and not edited.
        mac.thread("t", parts = """{"runs":[{"id":"r1","ordinal":1,"status":"running","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then"},{"id":"r2","ordinal":2,"status":"queued","userMessageId":"u2","queuePosition":0,"requestedAt":"$Then"}],"messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"},{"id":"u2","role":"user","text":"From outside","createdAt":"$Then","updatedAt":"$Then","context":{"guest":{"name":"Robin"}}}]}""")
        until("it waits") { sees("1 queued") }
        tap("1 queued"); until("the queue") { sees("From outside") && sees("Robin") }
        tap("From outside"); until("why not") { toasts.any { "but not edited" in it } }
        closeSheets()

        // An organization that lowers what agents may do.
        mac.thread("t", parts = "{${StandInMac.Finished}}")
        mac.config = JsonObject(mac.config + ("managedPolicy" to json("""{"organization":"Acme","limits":{"maxRuntimeMode":"auto"}}""")))
        until("the notice") { sees("“Full access” is no longer allowed here.") }; turn(900); shot("managed")
        tap("Use “Decide by itself”"); until("settled") { !sees("is no longer allowed here") }
        type("Go on"); tap("Send"); until("sent") { mac.asked("thread.runtime-mode.set").isNotEmpty() }
        assertEquals("auto", mac.asked("thread.runtime-mode.set").single()["runtimeMode"].str())

        // A shared plan, and accounts a running thread can't move to.
        mac.config = codex(""""auth":{"status":"authenticated","subscriptionSharing":true,"email":"sam@example.com"},"continuation":{"groupKey":"a"}""")
        turn(300); tap("Model:", exact = false); tap("All models"); until("the plan") { sees("Uses your ChatGPT plan") }
        shot("plan"); tap("Uses your ChatGPT plan"); until("whose") { sees("sam@example.com") }
        pressBack(); pressBack()

        // A phone that may only look.
        pretend<Set<String>?>(host, "_scopes") { setOf("orchestration:read") }
        until("no") { sees("This phone may read this thread but not write in it.") }
        type("A draft all the same"); assertFalse(canTap("Send"))
        show { AddProjectScreen(Route.AddProject(host.id)) }
        until("no") { sees("This phone may not add projects on") }
    }
}

/** Skills as text, a side chat that can't start, and a long idle conversation. C-67, C-68, C-125, C-126, C-129. */
internal class SendingTest : StandInTest() {
    private fun idleClaude(vararg otherAccounts: Pair<String, String>) {
        val providers = (listOf("codex" to "Claude") + otherAccounts).map { (id, name) ->
            json(StandInMac.provider(id, "claudeAgent", name, """"slashCommands":[{"name":"compact"}]"""))
        }
        mac.config = JsonObject(mac.config + mapOf(
            "providers" to JsonArray(providers),
            "settings" to json("""{"idleCompaction":"onReturn"}"""),
        ))
        mac.thread("t", """{"activeProviderThreadId":"n1"}""", """{${StandInMac.Finished},"providerThreads":[{"id":"n1","appThreadId":"t"}],"providerTurns":[{"id":"pt","providerThreadId":"n1","tokenUsage":{"usedTokens":300000,"maxTokens":1000000,"updatedAt":"$Then"}}]}""")
    }

    @Test fun `switching Claude accounts hides the idle choice and sends only the draft to the new account`() = with(stage) {
        idleClaude("work" to "Work Claude")
        thread(host, "t")
        type("Continue")
        until("the idle choice") { canTap("Summary") && canTap("All 300K") }
        tap("Model:", exact = false)
        tap("Model One, Work Claude")
        assertEquals("work", draft().model?.instanceId)
        tap("Close")
        until("the choice is gone") { !sees("All models") && !sees("Summary") && !sees("All 300K") }
        tap("Send")
        until("delivery") { graph.outbox.delivered.value.isNotEmpty() }
        assertFalse(graph.outbox.delivered.value.single().message!!.compactFirst)
        val sent = mac.asked("message.dispatch").single()
        assertEquals("Continue", sent["text"].str())
        assertEquals("work", sent["modelSelection"].obj()!!["instanceId"].str())
        assertNull(sent["idleCompaction"])
        assertEquals("start_immediately", sent["dispatchMode"].obj()?.get("type").str())
    }

    private fun manualSummary(expected: String, write: Stage.() -> Unit) = with(stage) {
        idleClaude()
        thread(host, "t")
        type("Explain /compact to me")
        until("the idle choice") { canTap("Summary") && canTap("All 300K") }
        write()
        until("the choice goes away") { !sees("Summary") && !sees("All 300K") }
        tap("Send")
        until("the command arrived") { graph.outbox.delivered.value.isNotEmpty() }
        assertFalse(graph.outbox.delivered.value.single().message!!.compactFirst)
        val sent = mac.asked("message.dispatch").single()
        assertEquals(expected, sent["text"].str())
        assertNull(sent["idleCompaction"])
        assertEquals("start_immediately", sent["dispatchMode"].obj()?.get("type").str())
    }

    @Test fun `a typed compact command keeps its instructions and runs once`() = manualSummary("/Compact keep the plan") {
        type("/Compact keep the plan")
    }

    @Test fun `a completed compact command runs once`() = manualSummary("/compact") {
        type("/comp")
        tap("/compact")
        assertEquals("/compact ", draft().string)
    }

    @Test fun `a pending compact command with an old automatic summary flag resumes once`() = with(stage) {
        val message = OutgoingMessage(text = "/compact keep the tests", compactFirst = true)
        val entry = wait { graph.outbox.send(host.id, "t", message, held = true) }
        wait { graph.outbox.hold(entry.id, false) }
        until("delivery") { graph.outbox.idle }
        val sent = mac.asked("message.dispatch").single()
        assertEquals(message.messageId, sent["messageId"].str())
        assertNull(sent["idleCompaction"])
        assertEquals("start_immediately", sent["dispatchMode"].obj()?.get("type").str())
    }

    @Test
    fun `skills, side chats and summaries`() = with(stage) {
        mac.config = JsonObject(mac.config + ("providers" to JsonArray(listOf(json(StandInMac.provider("codex", "codex", "Codex", """"skills":[{"name":"stage","displayName":"Stage skill","description":"Says hello","path":"/s/SKILL.md","enabled":true,"userInvocable":true},{"name":"broken","path":"/s/none.md","enabled":true,"userInvocable":true},{"name":"long","path":"/s/long.md","enabled":true,"userInvocable":true}]"""))))))
        mac.answers["projects.readFile"] = { asked ->
            if ("none" in asked.toString()) throw Refusal("ProjectReadFileError", "No such file")
            json("""{"contents":"---\nname: stage\n---\nAlways say hello first.\n","byteLength":44,"truncated":${"long" in asked.toString()}}""")
        }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        type("\$sta"); until("the skill") { sees("Stage skill") }; tap("Stage skill"); assertEquals("\$stage ", draft().string)
        type(":sta"); until("the skill") { sees("Stage skill") }; tap("Stage skill")
        until("its text") { draft().string.trim() == "Always say hello first." }
        type(":bro"); until("the other") { sees("broken") }; tap("broken"); until("it can’t") { toasts.any { "can’t be read" in it } }
        assertEquals(":bro", draft().string)
        toasts.clear(); type(":lon"); until("the long one") { sees("long") }; tap("long", first = true); until("it can’t") { toasts.isNotEmpty() }
        println("cut off: $toasts"); assertEquals(":lon", draft().string)

        // The fork worked and its message was refused: the words come back and nothing empty stays.
        mac.answers["thread.fork"] = { asked -> mac.thread(asked["targetThreadId"].str()!!, """{"lineage":{"sideChat":true,"parentThreadId":"t"}}""", "{${StandInMac.Finished}}"); json("""{"sequence":9}""") }
        mac.answers["message.dispatch"] = { throw Refusal("DispatchError", "This model is gone") }
        opened.clear(); type("/side What is this?"); tap("Send")
        until("it comes back", 30_000) { "What is this?" in draft().string && draft().notice != null }
        until("it is deleted") { mac.asked("thread.delete").isNotEmpty() }
        assertEquals("true", mac.asked("thread.delete").single()["onlyIfUnused"].toString())
        assertTrue(opened.isEmpty())

        // An answer that never came: the next try is the same one and starts nothing twice.
        mac.answers.remove("message.dispatch")
        mac.answers["thread.fork"] = { asked -> mac.thread(asked["targetThreadId"].str()!!, """{"lineage":{"sideChat":true,"parentThreadId":"t"}}""", "{${StandInMac.Finished}}"); json("""{"sequence":9}""") }
        draft().notice = null; tap("Send"); until("it opens", 30_000) { opened.any { it is Route.Thread } }
        val forks = mac.asked("thread.fork")
        assertEquals(2, forks.size); assertFalse("a settled one starts anew", forks[0]["commandId"] == forks[1]["commandId"])
        assertTrue(graph.prefs[ComposerPrefs.unsureSideChats].isEmpty())

        // Long idle: a summary goes first, unless the user wants to keep everything.
        val before = mac.asked("message.dispatch").size
        idleClaude()
        turn(700); assertFalse("whoever only reads is not asked", sees("Summary"))
        type("Go on"); until("the choice") { canTap("Summary") && canTap("All 300K") }; turn(900); shot("idle"); tap("Send"); until("both") { mac.asked("message.dispatch").size == before + 2 }
        val (first, second) = mac.asked("message.dispatch").takeLast(2)
        assertEquals("/compact", first["text"].str()); assertEquals("onReturn", first["idleCompaction"].str()); assertEquals("Go on", second["text"].str())
        // Until the computer has the last one, the next one queues.
        val sentAt = System.currentTimeMillis(); until("both have arrived", 30_000) { graph.outbox.entries.value.isEmpty() }; println("arrived after ${System.currentTimeMillis() - sentAt} ms")
        type("Everything"); until("the choice") { canTap("All 300K") }; tap("All 300K"); turn(400); tap("Send"); until("one") { mac.asked("message.dispatch").size == before + 3 }; turn(500)
        assertEquals("Everything", mac.asked("message.dispatch").last()["text"].str())
        assertEquals(before + 3, mac.asked("message.dispatch").size)

        // Side chats need a conversation to start from, and a computer that knows them.
        toasts.clear(); mac.thread("t"); type("/side Early"); turn(300); tap("Send"); until("too early") { toasts.isNotEmpty() || draft().notice != null }
        mac.thread("t", parts = "{${StandInMac.Finished}}")
        pretend<dev.mako.vita.protocol.EnvironmentDescriptor?>(host, "_descriptor") { it!!.copy(capabilities = JsonObject(it.capabilities - "sideChats")) }
        tap("Send"); until("too old") { toasts.any { "to use side chats." in it } }
        println("side chats refused: $toasts"); assertEquals(2, mac.asked("thread.fork").size); assertTrue("Early" in draft().string)

        // A message to a thread that was deleted meanwhile is a new task from then on.
        mac.answers["orchestration.getThreadLinkMetadata"] = { JsonObject(emptyMap()) }
        draft().clear(); mac.remove("t"); turn(300); mac.answers["message.dispatch"] = { throw Refusal("OrchestrationDispatchError", "Thread not found") }
        wait { graph.outbox.send(host.id, "t", dev.mako.vita.code.data.OutgoingMessage(text = "Nobody there", model = dev.mako.vita.protocol.ModelSelection("codex", "m"))) }
        until("it has left the outbox") { graph.outbox.entries.value.isEmpty() }; turn(300); assertEquals("", draft().string)
        assertEquals(listOf("Nobody there"), wait { graph.drafts.tasks.first { it.isNotEmpty() } }.map { it.second.text })
    }
}

/** Speech that a computer or a service behind it turns into text. C-253, C-261 to C-267. */
internal class VoiceWarmupTest : StandInTest() {
    @Test
    fun `each selected computer can warm up and switching back does not start it twice`() = with(stage) {
        undrawn()
        microphone()
        val status = "/api/voice/status"
        val prepare = "/api/voice/models/prepare"
        fun ready(computer: StandInMac) {
            computer.pages[status] = { MockResponse.Builder().code(200).body("""{"supported":true,"supportsConcurrentPreparation":true}""").build() }
            computer.pages[prepare] = { MockResponse.Builder().code(200).body("{}").build() }
        }
        StandInMac(id = "stand-in-2").use { other ->
            ready(mac)
            ready(other)
            val second = connect(other)
            wait { graph.voice.choose(VoiceDestination(host.id)) }
            show { rememberCanDictate() }
            until("the first computer warms up") { mac.visits.any { it.url.encodedPath == prepare } }
            wait { graph.voice.choose(VoiceDestination(second.id)) }
            until("the second computer warms up too") { other.visits.any { it.url.encodedPath == prepare } }
            wait { graph.voice.choose(VoiceDestination(host.id)) }
            turn(800)
            assertEquals(1, mac.visits.count { it.url.encodedPath == status })
            assertEquals(1, mac.visits.count { it.url.encodedPath == prepare })
            assertEquals(1, other.visits.count { it.url.encodedPath == prepare })
        }
    }
}

internal class MachineVoiceTest : StandInTest(PlayedSmart(), { StandInMac("""{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":50000000},"voiceTranscription":true}""") }) {
    private fun say(text: String, code: Int = 200): MockResponse = MockResponse.Builder().code(code).body(text).build()

    @Test
    fun `recordings go to the chosen computer and nowhere else`() = with(stage) {
        undrawn()
        val recorded = microphone()
        fun finish() {
            val start = recorded.get()
            until("enough speech to finish") { recorded.get() - start >= SampleRate * 2 }
            tap("Finish recording")
        }
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready","supportsConcurrentPreparation":true}""") }
        mac.pages["/api/voice/models/prepare"] = { say("{}") }
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"fix the login and then test it"}""") }
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        // The choice needs both halves to count.
        val other = dev.mako.vita.code.data.VoiceChoice(graph.vault, graph.prefs); wait { other.load() }; assertEquals(host.id, other.destination.value?.environmentId)

        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        until("it is warmed up") { mac.visits.any { it.url.encodedPath == "/api/voice/models/prepare" } }
        type("Please "); tap("Dictate"); until("it listens") { sees("Recording") }; finish()
        until("the text") { "fix the login" in draft().string }
        until("what was said can be made clear") { sees("Turn it into a clear message?") }; type("${draft().string} now"); until("typing ends the offer") { !sees("Turn it into a clear message?") }
        val body = mac.visits.last { it.url.encodedPath == "/api/voice/transcribe" }.body!!.toByteArray()
        fun check(body: ByteArray, bytesEach: Int) {
            val head = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).int
            val length = head and 0xffff
            assertTrue(String(body, 4, length).startsWith("{"))
            assertTrue("sound follows", body.size - 4 - length > 8_000 * bytesEach / 2)
        }
        check(body, 4)
        pretend<dev.mako.vita.protocol.EnvironmentDescriptor?>(host, "_descriptor") { it!!.copy(capabilities = JsonObject(it.capabilities + ("voicePcm16" to JsonPrimitive(true)))) }

        // What was said is there to be read before it is sent.
        draft().clear(); turn(200); tap("Dictate"); until("it listens") { sees("Recording") && sees("Speech to text") }; turn(900)
        assertFalse(canTap("Send")); tap("Finish recording"); until("the text") { "fix the login" in draft().string }; turn(500)
        assertTrue(mac.asked("message.dispatch").isEmpty()); tap("Send")
        until("sent") { mac.asked("message.dispatch").any { "fix the login" in it["text"].str().orEmpty() } }
        check(mac.visits.last { it.url.encodedPath == "/api/voice/transcribe" }.body!!.toByteArray(), 2)

        // Trouble there is said, and no other way is tried.
        val tries = mac.visits.size
        mac.pages["/api/voice/transcribe"] = { say("""{"message":"The model stopped"}""", 500) }
        tap("Dictate"); until("it listens") { sees("Recording") }; finish()
        until("why") { sees("The model stopped") }; assertTrue(draft().string.isBlank()); tap("Dismiss")
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"missing-model"}""") }
        tap("Dictate"); until("no model") { sees("has no speech model yet") }; tap("Dismiss")
        assertTrue(mac.visits.size > tries)

        // A service behind that computer's key.
        mac.pages["/api/voice/cloud/keys"] = { say("""{"openai":true,"xai":false}""") }
        mac.pages["/api/voice/cloud/openai/transcribe"] = { say("""{"text":"from the service"}""") }
        wait { graph.voice.choose(VoiceDestination(host.id, "openai", "whisper")) }
        turn(300); tap("Dictate"); until("it listens") { sees("Recording") }; finish()
        until("the text") { "from the service" in draft().string }
        assertEquals("whisper", mac.visits.last().url.queryParameter("model"))
        wait { graph.voice.choose(VoiceDestination(host.id, "xai")) }
        turn(300); tap("Dictate"); until("no key") { sees("has no key") || sees("no xAI key") }; tap("Dismiss")

        // A model that listens gets the recording itself, after one hint.
        draft().clear()
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready"}""") }
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"as text"}""") }
        mac.config = JsonObject(mac.config + ("providers" to JsonArray(listOf(json(StandInMac.provider("codex", "codex", "Codex").replace("\"isDefault\":true", "\"isDefault\":true,\"supportsAudioInput\":true"))))))
        turn(300); tap("Dictate"); until("the hint") { sees("This model can listen") }; tap("Dictate as text")
        until("it listens") { sees("Recording") }; tap("Discard recording"); turn(300)
        graph.prefs[DevicePrefs.rawAudio] = true; turn(300)
        tap("Dictate"); until("it listens") { sees("Recording") }
        val start = recorded.get()
        until("enough raw audio") { recorded.get() - start >= SampleRate * 2 }
        var filesAtSend: Int? = null
        Dictation.of(graph).finish { filesAtSend = draft().files.size }
        until("the send callback ran") { filesAtSend != null }
        assertEquals(1, filesAtSend)
        val sound = draft().files.single()
        assertEquals("audio/wav", sound.mimeType)
        assertEquals("RIFF", String(graph.drafts.files.of(sound).readBytes().copyOf(4)))
        assertFalse("the hint is shown once", sees("This model can listen"))

        // Another choice ends a recording that runs, and the app leaving the front does too.
        tap("Dictate"); until("it listens") { sees("Recording") }
        wait { graph.voice.choose(null) }; turn(500)
        assertFalse("it was meant for the other place", Dictation.of(graph).busy)
        assertNull(graph.voice.destination.value)
    }
}

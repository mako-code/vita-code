package dev.mako.vita.code.data

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.TaskPlace
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import androidx.compose.ui.text.TextRange
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.ContextMaxRecords
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.review.ContentMatch
import dev.mako.vita.protocol.review.asFileSelection
import dev.mako.vita.protocol.review.reviewCommentRecord
import dev.mako.vita.protocol.threadRecord
import dev.mako.vita.protocol.readGaps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What is written outlives the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DraftsTest {
    @Test fun `discarding a preview respects newer live edits, attachments and chat preferences`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("drafts").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope)
            store.awaitLoaded()
            val key = Drafts.thread("a", "t")
            val reply = store.open(key)
            reply.plan = true
            reply.runtimeMode = "approval-required"
            reply.freshSession = true
            reply.setText("Check totals\nToday")
            val task = store.open(Drafts.task("one"))
            task.setText("Keep report")
            assertTrue(store.saveBeforeUpdate())
            val shown = checkNotNull(store.preview(key))
            val taskShown = checkNotNull(store.preview(task.key))
            reply.setText("Check totals\nTomorrow")
            assertFalse(store.discardIfUnchanged(key, shown))
            assertTrue(store.saveBeforeUpdate())
            val later = checkNotNull(store.preview(key))
            reply.underway = "sending"
            assertFalse(store.discardIfUnchanged(key, later))
            reply.underway = null
            reply.importing++
            assertFalse(store.discardIfUnchanged(key, later))
            reply.importing--
            val photo = DraftFile(name = "photo.jpg", mimeType = "image/jpeg", sizeBytes = 40, file = "local", image = true)
            reply.adopt(listOf(photo))
            assertFalse(store.discardIfUnchanged(key, later))
            assertEquals(listOf(photo), reply.liveFiles())
            assertTrue(store.saveBeforeUpdate())
            assertTrue(store.discardIfUnchanged(key, checkNotNull(store.preview(key))))
            assertTrue(reply === store.open(key))
            assertTrue(reply.blank && reply.plan == true && reply.freshSession)
            assertEquals("approval-required", reply.runtimeMode)
            assertEquals("Keep report", task.string)
            assertTrue(store.discardIfUnchanged(task.key, taskShown))
            assertFalse(store.discardIfUnchanged(task.key, taskShown))
            assertTrue(store.open(task.key).blank)
        } finally {
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    @Test fun `a search appends every line together even when earlier text is selected`() {
        val draft = Draft("search", SavedDraft("Read this"))
        val chat = threadRecord("mac", "existing", "Background")
        draft.mention(chat)
        val before = draft.string
        draft.text.edit { selection = TextRange(0, length) }
        val lines = listOf("a", "b").map { reviewCommentRecord(ContentMatch(it, 3, "price").asFileSelection("")!!, "", it) }
        assertTrue(draft.appendExcerpts(lines, "Investigate"))
        assertTrue(draft.string.startsWith(before + "\n\nInvestigate\n"))
        assertEquals(listOf(chat) + lines, draft.liveRecords())
    }

    @Test fun `if a search selection does not fit no records or words are left behind`() {
        val draft = Draft("search", SavedDraft("Keep"))
        assertTrue(draft.mention(threadRecord("mac", "existing", "Background")))
        val before = draft.string
        val records = draft.records
        val additions = (1..ContextMaxRecords).map { threadRecord("mac", "t$it", "Note") }
        assertFalse(draft.appendExcerpts(additions, "Investigate"))
        assertEquals(before, draft.string)
        assertEquals(records, draft.records)
        draft.setText("x".repeat(MessageMaxChars))
        assertFalse(draft.appendExcerpts(additions.take(2), "Investigate"))
        assertEquals(MessageMaxChars, draft.string.length)
        assertEquals(records, draft.records)
    }

    @Test fun `a note about a page goes on without its picture`() {
        fun picture(id: String) = DraftFile(id = id, name = "$id.png", mimeType = "image/png", sizeBytes = 4, file = id, image = true)
        fun note(id: String, picture: DraftFile) = buildJsonObject { put("contextId", id); put("kind", "preview-annotation"); put("screenshotContextId", picture.record["contextId"]!!) }
        val one = picture("one")
        val two = picture("two")
        val draft = Draft("page", SavedDraft("Move this", records = listOf(note("a", one), note("b", two)), files = listOf(one, two)))
        draft.detach("one")
        assertEquals(listOf("two"), draft.files.map { it.id })
        assertEquals("both notes stay", listOf("a", "b"), draft.records.map { (it["contextId"] as JsonPrimitive).content })
        assertEquals("only the one without a picture stops naming it", listOf(null, two.record["contextId"]), draft.records.map { it["screenshotContextId"] })
        assertEquals("Move this", draft.string)
    }

    @Test fun `returning files to a full draft preserves all of them until the user chooses`() {
        fun picture(index: Int) = DraftFile(id = "photo-$index", name = "$index.png",
            mimeType = "image/png", sizeBytes = 4, file = "photo-$index", image = true)
        val current = Draft("current", SavedDraft("New"))
        val returned = Draft("returned", SavedDraft("Earlier"))
        current.adopt((1..MaxAttachments).map(::picture))
        returned.adopt(listOf(picture(1), picture(0)))
        current.takeIn(returned)
        assertEquals("New\n\nEarlier", current.string)
        assertEquals((1..MaxAttachments).map(::picture) + picture(0), current.liveFiles())
    }

    /** A relaunch has just one writer, even if the previous process had another save pending. */
    private suspend fun CoroutineScope.endProcess() = coroutineContext.job.cancelAndJoin()

    /** Waits until the saved drafts in [folder] are [so], as the next start of the app would find them. */
    private suspend fun kept(folder: File, so: (Map<String, SavedDraft>) -> Boolean) = withTimeout(5_000) {
        val vault = Vault(folder)
        val format = MapSerializer(String.serializer(), SavedDraft.serializer())
        while (vault.read("drafts", format)?.let(so) != true) delay(10)
    }

    private fun document(id: String, origin: String = "content://$id") = DraftFile(id = id, name = "$id.txt", mimeType = "text/plain", sizeBytes = 4, file = id, origin = origin)

    @Test fun `a document whose chip was deleted can be attached again`() {
        val draft = Draft("again", SavedDraft())
        assertEquals(0, draft.attach(listOf(document("first", "content://plan"))))
        assertEquals("the same one twice is one", 0, draft.attach(listOf(document("twice", "content://plan"))))
        assertEquals(listOf("first"), draft.liveFiles().map { it.id })
        draft.setText("Read ")
        assertTrue(draft.liveFiles().isEmpty())
        assertEquals(0, draft.attach(listOf(document("second", "content://plan"))))
        assertEquals(listOf("second"), draft.liveFiles().map { it.id })
        assertEquals(1, contextReferences(draft.string).size)
        assertEquals(1, draft.liveRecords().size)
    }

    @Test fun `the same file put back after its chip was deleted is there once`() {
        val draft = Draft("back", SavedDraft())
        val file = document("plan")
        draft.attach(listOf(file)); draft.setText("Read "); draft.attach(listOf(file))
        assertEquals(listOf(file), draft.files)
        assertEquals(listOf(file), draft.liveFiles())
    }

    @Test fun `deleted documents leave room for others and never block a replacement`() {
        val draft = Draft("room", SavedDraft())
        draft.adopt((1..MaxAttachments).map { document("old-$it") })
        assertTrue(draft.liveFiles().isEmpty())
        assertEquals(0, draft.attach(listOf(document("new"))))
        assertEquals(listOf("new"), draft.liveFiles().map { it.id })
        assertTrue(draft.replaceFile("new", document("next", "content://old-1")))
        assertEquals(listOf("next"), draft.liveFiles().map { it.id })
        // One that is in the message still counts.
        draft.attach(listOf(document("other")))
        assertTrue(!draft.replaceFile("other", document("copy", "content://old-1")))
    }

    private fun checkout(machine: String, id: String) = ProjectMember(machine, ProjectShell(id, "Garden", workspaceRoot = "/work/$id", createdAt = 1L))

    @Test
    fun `removal follows the current computer and project even between saves`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("remove-drafts").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val next = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val drafts = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope)
            drafts.awaitLoaded()
            val elsewhere = drafts.open(Drafts.thread("other-mac", "t"))
            elsewhere.setText("Keep this")
            val moved = drafts.open(Drafts.task("moved"))
            moved.place = TaskPlace("mac", "project")
            moved.setText("A moved task")
            assertTrue(drafts.saveBeforeUpdate())
            Snapshot.withMutableSnapshot {
                moved.place = TaskPlace("other-mac", "project")
                val task = drafts.open(Drafts.task("remove"))
                task.place = TaskPlace("mac", "project")
                task.setText("A new task")
                val question = drafts.open(Drafts.question("mac", "t", "q", "r"))
                question.setText("A new answer")
                val removed = listOf(checkout("mac", "project"))
                drafts.removeCheckouts(removed, removed)
                assertTrue("the new task was discarded", task.blank)
                assertEquals("unrelated answer", "A new answer", question.string)
                assertEquals("the moved task is kept", "A moved task", moved.string)
                drafts.forget("mac")
                assertTrue("the unanswered request was discarded", question.blank)
                assertEquals("Keep this", elsewhere.string)
            }
            assertTrue(drafts.saveBeforeUpdate())
            scope.endProcess()
            val reopened = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), next)
            reopened.awaitLoaded()
            assertTrue(reopened.open(Drafts.task("remove")).blank)
            assertTrue(reopened.open(Drafts.question("mac", "t", "q", "r")).blank)
            assertEquals("A moved task", reopened.open(moved.key).string)
            assertEquals("Keep this", reopened.open(elsewhere.key).string)
        } finally {
            scope.cancel()
            next.cancel()
            folder.deleteRecursively()
        }
    }

    @Test
    fun `a side question is available before its first save and disappears as soon as it is discarded`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("asides").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val drafts = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope)
            drafts.awaitLoaded()
            val key = Drafts.aside("a", "t", "1")
            val question = drafts.open(key)
            // The background observer cannot see a change in this snapshot until it is applied.
            Snapshot.withMutableSnapshot {
                question.setText("/side Where?")
                drafts.open(Drafts.aside("a", "two", "1")).setText("/side Other thread")
                drafts.open(Drafts.aside("b", "t", "1")).setText("/side Other computer")
                drafts.open(Drafts.aside("a", "t", "empty"))
                assertEquals(listOf(question), drafts.asides("a", "t"))
            }
            assertTrue(drafts.saveBeforeUpdate())
            assertEquals("only once after a save", listOf(question), drafts.asides("a", "t"))
            drafts.discard(key)
            assertTrue(drafts.asides("a", "t").isEmpty())
        } finally {
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    @Test
    fun `package replacement saves every draft even before the next frame`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("drafts").toFile()
        val scopes = List(2) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
        suspend fun open(at: Int) = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scopes[at]).also { it.awaitLoaded() }
        val keys = listOf(Drafts.task(), Drafts.thread("a", "t"), Drafts.question("a", "t", "q", "1"))
        try {
            val drafts = open(0)
            for (key in keys) drafts.open(key).setText("last word $key")
            drafts.open(keys.first()).importing++
            assertTrue(!drafts.saveBeforeUpdate())
            drafts.open(keys.first()).importing--
            assertTrue(drafts.saveBeforeUpdate())
            scopes.first().endProcess()
            val next = open(1)
            for (key in keys) assertEquals("last word $key", next.open(key).string)
        } finally {
            scopes.forEach { it.cancel() }
            folder.deleteRecursively()
        }
    }

    /** What an app before the gaps knew of a draft. */
    @kotlinx.serialization.Serializable
    private data class Before(val text: String = "", val notes: List<DraftNote> = emptyList(), val updatedAt: Long = 0)

    @Test
    fun `what is left to the user outlives the app, and so does an answer`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("drafts").toFile()
        val scopes = List(3) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
        suspend fun open(run: Int): Draft {
            if (run > 0) scopes[run - 1].endProcess()
            val drafts = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scopes[run])
            drafts.awaitLoaded()
            return drafts.open("thread:mac/t")
        }
        suspend fun saved(draft: Draft) {
            Snapshot.sendApplyNotifications()
            val expected = draft.string to draft.gaps
            kept(folder) { it[draft.key]?.run { text to gaps } == expected }
        }
        fun Draft.stand() = gaps.map { string.substring(it.start, it.end) }
        try {
            val first = open(0)
            first.setText(readGaps("Go with [CSV | Which format? | JSON] for [which customer? | Miller | Novak]."))
            assertEquals("Go with CSV for which customer?.", first.string)
            first.fill(1, "Novak & Sons"); first.insert("Thanks"); saved(first)

            val second = open(1)
            assertEquals("Go with CSV for Novak & Sons. Thanks ", second.string)
            assertEquals(listOf("CSV", "Novak & Sons"), second.stand())
            assertEquals(listOf("Which format?" to listOf("CSV", "JSON"), "which customer?" to listOf("Miller", "Novak")), second.gaps.map { it.question to it.answers })
            second.settle(); assertEquals("one is still to be answered", 2, second.gaps.size)
            second.fill(0, "JSON"); second.settle(); assertEquals(emptyList<Any>(), second.gaps); saved(second)
            assertEquals("Go with JSON for Novak & Sons. Thanks " to 0, open(2).let { it.string to it.gaps.size })
        } finally {
            scopes.forEach { it.cancel() }; folder.deleteRecursively()
        }
    }

    @Test
    fun `an app that knows no gaps reads the words, and nothing else`() {
        val draft = Draft("thread:mac/t", SavedDraft())
        draft.setText(readGaps("Send it to [which customer? | Miller | Novak]."))
        val file = WireJson.encodeToString(SavedDraft.serializer(), draft.snapshot())
        assertEquals("Send it to which customer?.", WireJson.decodeFromString(Before.serializer(), file).text)
        // What it wrote itself has none, and one that points beside the text is none either.
        assertEquals(emptyList<Any>(), Draft("a", WireJson.decodeFromString(SavedDraft.serializer(), """{"text":"Send it"}""")).gaps)
        assertEquals(emptyList<Any>(), Draft("a", SavedDraft("Send", gaps = draft.gaps)).gaps)
    }

    @Test
    fun `gaps go along with everything that is put into the message`() {
        val draft = Draft("thread:mac/t", SavedDraft())
        fun Draft.stand() = gaps.map { string.substring(it.start, it.end) }
        draft.setText(readGaps("Go with [CSV | Which format? | JSON] now."))
        draft.text.edit { selection = TextRange(0) }; draft.insert("Hello."); draft.setText(draft.string + " And push it.")
        assertEquals("Hello. Go with CSV now. And push it." to listOf("CSV"), draft.string to draft.stand())
        // Taken into another message, and given back in front of one.
        val other = Draft("b", SavedDraft("First words")); other.takeIn(draft); assertEquals("First words\n\n${draft.string}" to listOf("CSV"), other.string to other.stand())
        val given = Draft("c", SavedDraft("Since then")); given.giveBack(draft.string, emptyList(), emptyList(), null, draft.gaps); assertEquals("${draft.string}\n\nSince then" to listOf("CSV"), given.string to given.stand())
        // Taking an answer back brings what stood there before.
        draft.fill(0, "a table"); assertEquals("Hello. Go with a table now. And push it.", draft.string); assertTrue(draft.gaps.single().answered)
        draft.fill(0, null); assertEquals(listOf("CSV"), draft.stand()); assertTrue(!draft.gaps.single().answered)
        // An answer that was taken over from before counts, and stays open to change until it is given here.
        draft.fill(0, "JSON", taken = true); draft.settle(); assertEquals(listOf("JSON"), draft.stand()); assertTrue(draft.gaps.single().run { answered && marked && !open })
        assertTrue("tomorrow too", Draft("d", WireJson.decodeFromString(SavedDraft.serializer(), WireJson.encodeToString(SavedDraft.serializer(), draft.snapshot()))).gaps.single().taken)
        draft.fill(0, "JSON"); assertTrue(!draft.gaps.single().marked); draft.settle(); assertEquals(emptyList<Any>(), draft.gaps)
        draft.clear(); assertEquals(emptyList<Any>(), draft.gaps)
    }

    @Test
    fun `changes to a queued message and ticks in a question are still there after the app was ended`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("drafts").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reading = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun drafts(owner: CoroutineScope) = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), owner)
        try {
            val picture = Attachment("image", "a1", "one.png", "image/png")
            drafts(scope).also { it.awaitLoaded() }.run {
                // One without words has only the picture that stays.
                open(Drafts.edit("mac", "t", "r1")).change = QueuedChange("Old words", listOf(picture))
                open(Drafts.edit("mac", "other", "r2")).change = QueuedChange("Elsewhere", emptyList())
                open(Drafts.question("mac", "t", "q", "q1")).run { chosen = listOf("Loud"); page = 1 }
            }
            Snapshot.sendApplyNotifications()
            kept(folder) { it.size == 3 && it[Drafts.question("mac", "t", "q", "q1")]?.run { chosen to page } == listOf("Loud") to 1 }
            scope.endProcess()
            val again = drafts(reading).also { it.awaitLoaded() }
            val left = again.edits("mac", "t").single()
            assertEquals(QueuedChange("Old words", listOf(picture)), left.change)
            assertTrue("the words are gone from it", left.rewritten)
            again.open(Drafts.question("mac", "t", "q", "q1")).run { assertEquals(listOf("Loud"), chosen); assertEquals(1, page) }
        } finally {
            scope.cancel()
            reading.cancel()
            folder.deleteRecursively()
        }
    }

    @Test
    fun `a draft that cannot be read costs only itself`() {
        val all = mapOf("one" to buildJsonObject { put("text", "Kept") }, "two" to buildJsonObject { put("text", buildJsonObject { }) }, "three" to JsonPrimitive(7))
        assertEquals(mapOf("one" to "Kept"), Drafts.readable(all).mapValues { it.value.text })
    }

    @Test
    fun `the first edit of every new reply reaches Home and the next app launch`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("replies").toFile()
        val writing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reading = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun drafts(scope: CoroutineScope) = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope)
        try {
            val current = drafts(writing)
            current.awaitLoaded()
            val expected = (1..48).associate { Drafts.thread("mac", "chat-$it") to "First reply $it" }
            val opened = expected.map { (key, text) -> current.open(key).also { it.setText(text) } }
            Snapshot.sendApplyNotifications()
            withTimeoutOrNull(4_000) { current.replies.first { it == expected } }
            val shown = current.replies.first()
            assertEquals("missing replies", emptySet<String>(), expected.keys - shown.keys)
            assertEquals(expected, shown)
            assertTrue(opened.all { it.string == expected[it.key] })
            kept(folder) { it.size == expected.size }
            writing.endProcess()
            val restored = drafts(reading)
            restored.awaitLoaded()
            assertEquals(expected, restored.replies.first())
        } finally {
            writing.cancel()
            reading.cancel()
            folder.deleteRecursively()
        }
    }

    @Test
    fun `a file follows its current draft but its upload id belongs only to the original computer`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("draft-uploads").toFile()
        val writing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reading = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val files = AttachmentFiles(File(folder, "files"))
            val original = DraftFile(
                id = "phone", name = "frame.png", mimeType = "image/png", sizeBytes = 4,
                file = "frame", image = true, uploadedTo = "first", uploadedId = "shared",
            )
            files.of(original).writeText("data")
            val drafts = Drafts(Vault(folder), files, writing)
            drafts.awaitLoaded()
            val task = drafts.open(Drafts.task("moved"))
            task.place = TaskPlace("first", "project")
            task.attach(listOf(original))
            assertTrue(drafts.saveBeforeUpdate())
            assertEquals(original, drafts.findFile("first", "shared"))
            assertEquals(null, drafts.findFile("second", "shared"))
            writing.endProcess()
            val restored = Drafts(Vault(folder), files, reading)
            restored.awaitLoaded()
            assertEquals(original, restored.findFile("first", "shared"))
            assertEquals(null, restored.findFile("second", "phone"))
            val live = restored.open(task.key)
            Snapshot.withMutableSnapshot {
                live.place = TaskPlace("second", "elsewhere")
                assertEquals(original, restored.findFile("second", "phone"))
                assertEquals(null, restored.findFile("first", "phone"))
                assertEquals(null, restored.findFile("first", "shared"))
                assertEquals(null, restored.findFile("second", "shared"))
            }
            restored.release(task.key)
            assertEquals(null, restored.findFile("second", "phone"))
        } finally {
            writing.cancel()
            reading.cancel()
            folder.deleteRecursively()
        }
    }

    @Test
    fun `the last remaining checkout receives the files and PR without old paths or upload ids`() = runBlocking {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("checkout-transfer").toFile()
        val writing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reading = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val again = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val files = AttachmentFiles(File(folder, "files"))
            suspend fun load(scope: CoroutineScope) = Drafts(Vault(folder), files, scope).also { it.awaitLoaded() }
            val drafts = load(writing)
            val photo = DraftFile(
                id = "phone", name = "frame.png", mimeType = "image/png", sizeBytes = 4,
                file = "frame", image = true, uploadedTo = "first", uploadedId = "upload",
            )
            files.of(photo).writeText("data")
            val local = checkout("first", "local")
            val other = checkout("second", "other")
            val spare = checkout("first", "spare")
            val all = listOf(other, local, spare)
            val source = TaskPlace("first", "local", newWorktree = true, branch = "orchard", branchChosen = true,
                switchTo = "before", worktreePath = "/work/local", fromRemote = true, repositories = listOf("/work/local/site"))
            val draft = drafts.open(Drafts.task("design"))
            draft.place = source
            draft.setText("Keep this")
            draft.model = ModelSelection("codex", "local-model")
            draft.attach(listOf(photo))
            val originalText = draft.string
            val originalRecords = draft.records
            drafts.removeCheckouts(all, listOf(local))
            assertEquals(source.copy(projectId = "spare", switchTo = null, worktreePath = null, repositories = null), draft.place)
            assertEquals(photo, draft.files.single())
            assertEquals("local-model", draft.model?.model)
            val pr = drafts.open(Drafts.task("pull"))
            pr.place = source.copy(projectId = "spare", pullRequest = "42")
            pr.setText("Review the changes")
            assertTrue(drafts.saveBeforeUpdate())
            writing.endProcess()
            val restored = load(reading)
            // One draft is only in the vault. The other is being typed in another window.
            val live = restored.open(pr.key)
            restored.removeCheckouts(all, listOf(local, spare))
            assertEquals(TaskPlace("second", "other", newWorktree = true, branch = "orchard", fromRemote = true,
                pullRequest = "42", branchChosen = true), live.place)
            assertEquals("Review the changes", live.string)
            assertTrue(restored.saveBeforeUpdate())
            reading.endProcess()
            val moved = load(again).open(draft.key)
            assertEquals(originalText, moved.string)
            assertEquals(originalRecords, moved.records)
            assertEquals(TaskPlace("second", "other"), moved.place)
            assertEquals(null, moved.model)
            assertEquals(photo.copy(uploadedTo = null, uploadedId = null), moved.files.single())
            assertEquals("data", files.of(moved.files.single()).readText())
        } finally {
            writing.cancel()
            reading.cancel()
            again.cancel()
            folder.deleteRecursively()
        }
    }
}

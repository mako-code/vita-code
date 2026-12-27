package dev.mako.vita.code.review

import dev.mako.vita.code.data.AttachmentFiles
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Vault
import dev.mako.vita.code.review.code.Written
import dev.mako.vita.code.review.file.attachCopy
import dev.mako.vita.code.review.pull.takeTask
import dev.mako.vita.code.review.work.addNote
import dev.mako.vita.code.review.work.lostNotes
import dev.mako.vita.code.review.work.moveNotes
import dev.mako.vita.code.review.work.notes
import dev.mako.vita.code.review.work.removeNote
import dev.mako.vita.protocol.ContextMaxRecords
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.FileNotice
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.LineSelection
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.agentPrompt
import dev.mako.vita.protocol.review.parsePatch
import dev.mako.vita.protocol.str
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the screens here leave in a message, read back the way it is sent. */
class HandOverTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var draft: Draft

    @Before
    fun open() {
        draft = Drafts(Vault(folder.newFolder()), AttachmentFiles(folder.newFolder()), scope).open(Drafts.thread("env", "thread"))
    }

    @After
    fun close() = scope.cancel()

    private fun file(vararg lines: String): DiffFile = parsePatch("diff --git a/a.kt b/a.kt\n--- a/a.kt\n+++ b/a.kt\n@@ -1,${lines.count { it[0] != '+' }} +1,${lines.count { it[0] != '-' }} @@\n${lines.joinToString("\n")}\n").files.single()

    private fun select(file: DiffFile, from: Int, to: Int = from) = LineSelection("working-tree", "Uncommitted", file.path, file.lines, from, to)

    private val pull = WireJson.decodeFromString(PullDetail.serializer(), Pull)

    @Test
    fun `a comment goes behind what is written, with its lines`() {
        draft.setText("Please look")
        assertTrue(draft.addNote(select(file(" one", "-two", "+three"), 2), "Rename this"))
        val sent = draft.liveRecords().single()
        assertEquals("review-comment", sent["kind"].str())
        assertEquals("a.kt", sent["filePath"].str())
        assertEquals("Rename this", sent["text"].str())
        assertTrue(sent["diff"].str()!!.contains("+three"))
        assertTrue(draft.string.startsWith("Please look "))
        assertEquals(sent["contextId"].str(), contextReferences(draft.string).single().id)
    }

    @Test
    fun `comments show under their lines, quotes do not, and one can be taken out`() {
        val file = file(" one", "-two", "+three")
        draft.addNote(select(file, 2), "Rename this")
        draft.addNote(select(file, 0), "")
        assertEquals(2, draft.liveRecords().size)
        val note = draft.notes("working-tree", listOf(file)).single()
        assertEquals(2, note.line)
        assertTrue(draft.notes("branch-range", listOf(file)).isEmpty())
        draft.removeNote(note.id)
        assertEquals(1, draft.liveRecords().size)
        assertEquals("", draft.liveRecords().single()["text"].str().orEmpty())
    }

    @Test
    fun `a comment follows its line when the code changes`() {
        draft.addNote(select(file(" one", "+three"), 1), "Rename this")
        val changed = file(" zero", " half", " one", "+three")
        draft.moveNotes("working-tree", listOf(changed))
        assertEquals(1, draft.liveRecords().size)
        assertEquals(3, draft.notes("working-tree", listOf(changed)).single().line)
        assertEquals(1, contextReferences(draft.string).size)
    }

    @Test
    fun `a comment whose lines are gone says so, and is not lost with its file`() {
        val file = file(" one", "-two", "+three")
        draft.addNote(select(file, 2), "Rename this")
        assertFalse(draft.notes("working-tree", listOf(file)).single().outdated)
        assertTrue(draft.lostNotes("working-tree", listOf(file)).isEmpty())

        val changed = file(" zero", "+half", "+other", "+more")
        val moved = draft.notes("working-tree", listOf(changed)).single()
        assertTrue(moved.outdated)
        assertEquals("near where it was", 2, moved.line)
        assertTrue("it is shown already", draft.lostNotes("working-tree", listOf(changed)).isEmpty())

        for (left in listOf(emptyList(), listOf(file(" zero")))) {
            val lost = draft.lostNotes("working-tree", left).single()
            assertEquals("a.kt" to "Rename this", lost.path to lost.text)
        }
        val coming = DiffFile.placeholder("a.kt", null, FileChange.Modified, 1, 1, FileNotice.Loading, false)
        assertTrue("its lines are still to come", draft.lostNotes("working-tree", listOf(coming)).isEmpty())
        assertTrue("another comparison", draft.lostNotes("branch-range", emptyList()).isEmpty())
    }

    @Test
    fun `a full message takes nothing more and stays as it was`() {
        val file = file(" one", "+three")
        repeat(ContextMaxRecords) { assertTrue(draft.addNote(select(file, 1), "$it")) }
        val before = draft.string
        assertFalse(draft.addNote(select(file, 1), "one too many"))
        assertFalse(draft.takeTask("explain", pull, Forge.of("github"), null))
        assertEquals(before, draft.string)
    }

    @Test
    fun `a task brings its pull request and keeps the user's words`() {
        val forge = Forge.of("github")
        draft.setText("Mind the tests.")
        assertTrue(draft.takeTask("explain", pull, forge, "a.kt"))
        val sent = draft.liveRecords().single()
        assertEquals("https://github.com/acme/app/pull/7", sent["pullRequest"].obj()!!["url"].str())
        assertEquals("a.kt", sent["filePath"].str())
        assertTrue(draft.string.startsWith("Mind the tests."))
        assertTrue(draft.string.endsWith(agentPrompt("explain", forge)))
    }

    @Test
    fun `a second task replaces the first and attaches nothing twice`() {
        val forge = Forge.of("github")
        draft.takeTask("explain", pull, forge, null)
        draft.setText(draft.string + "\n\nBe brief.")
        draft.takeTask("feedback", pull, forge, null)
        assertEquals(1, draft.liveRecords().size)
        assertFalse(draft.string.contains(agentPrompt("explain", forge)))
        assertTrue(draft.string.contains("Be brief."))
        assertTrue(draft.string.endsWith(agentPrompt("feedback", forge)))
        val once = draft.string
        draft.takeTask("feedback", pull, forge, null)
        assertEquals(once, draft.string)
    }

    @Test
    fun `pictures beside the words about a line come and go without a trace in the words`() {
        val written = Written { draft }
        val (one, two) = listOf("one", "two").map { DraftFile(name = "$it.png", mimeType = "image/png", sizeBytes = 5, file = "$it.png", image = true) }
        written.text = "Like this"
        written.pictures += one
        written.pictures += two
        written.pictures -= one
        assertEquals("Like this" to listOf(two), written.text to written.pictures)
        written.clear()
        assertEquals("" to emptyList<DraftFile>(), written.text to written.pictures)
    }

    @Test
    fun `a file from a ZIP becomes an attachment of the message`() {
        val copy = File(folder.root, "copy.txt").apply { writeText("words") }
        assertTrue(draft.attachCopy(copy, "notes.txt", "text/plain"))
        val file = draft.liveFiles().single()
        assertEquals(listOf("notes.txt", "copy.txt", 5L), listOf(file.name, file.file, file.sizeBytes))
        assertFalse(file.image)
    }
}

private const val Pull = """{"projectId":"p","projectTitle":"App","provider":"github","repository":"acme/app","number":7,"title":"Add it","url":"https://github.com/acme/app/pull/7","state":"open","isDraft":false,"headBranch":"feature","baseBranch":"main","body":"","updatedAt":"2026-12-01T00:00:00Z","createdAt":"2026-12-01T00:00:00Z","workspaceRoot":"/a"}"""

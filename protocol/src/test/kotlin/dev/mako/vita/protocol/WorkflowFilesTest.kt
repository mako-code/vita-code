package dev.mako.vita.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowFilesTest {
    private val file = WorkflowFile("one.ts", "original")
    private val folder = WorkflowFiles("/workflows", false, listOf(file))
    private val edit = WorkflowEdit(folder.directory, file, file.name, "new source")

    private fun changes(before: String, after: String) = workflowChanges(before, after).map { "${it.change.marker}${it.number} ${it.text}" }

    @Test fun `line numbers follow each side across repeated lines, additions and removals`() {
        val original = "head\nold\nsame\nsame\nremove\ntail\n"
        assertEquals(
            listOf("-2 old", "+2 new", "+3 extra", "-5 remove"),
            changes(original, "head\nnew\nextra\nsame\nsame\ntail\n"),
        )
        assertEquals(listOf("+3 remote"), changes(original, "head\nold\nremote\nsame\nsame\nremove\ntail\n"))
        assertTrue(changes(original, original).isEmpty())
    }

    @Test fun `a new or deleted file and changes to whitespace stay visible`() {
        assertEquals(listOf("+1 first", "+2 ", "+3 last"), changes("", "first\n\nlast\n"))
        assertEquals(listOf("-1 first", "-2 last"), changes("first\nlast\n", ""))
        assertEquals(listOf("-2 "), changes("x\n", "x"))
        assertEquals(listOf("-1 x\r", "+1 x"), changes("x\r\n", "x\n"))
        assertEquals(listOf("-1 x", "+1  x"), changes("x", " x"))
    }

    @Test fun `large rewrites keep the complete changed span between shared lines`() {
        fun text(word: String) = "same\n" + "$word\n".repeat(4_000) + "tail"
        val diff = changes(text("removed"), text("added"))
        assertEquals(8_000, diff.size)
        assertEquals("-2 removed", diff.first())
        assertEquals("+4001 added", diff.last())
    }

    @Test fun `a file may define several workflows and carry errors of its own`() {
        val raw = """{"directory":"/workflows","single":false,"revision":42,
            "files":[{"name":"one.ts","source":"broken","workflows":["first@1","second@2"],"problems":[{"message":"Syntax","line":2}]},
                     {"name":"one.ts","source":"same name"}],
            "problem":"The last good version still runs","problems":[{"file":"another.ts","message":"Duplicate"}]}"""
        val files = WireJson.decodeFromString(WorkflowFiles.serializer(), raw)
        assertEquals("broken", files.files.single().source)
        assertEquals(listOf("first@1", "second@2"), files.files.single().workflows)
        assertEquals(2, files.files.single().problems.single().line)
        assertEquals("another.ts", files.problems.single().file)
    }

    @Test fun `the file name follows the computer's rules, and naming leaves authored code alone`() {
        for (name in listOf("plan.ts", "a-01.mts", "_job.js", "1.2.mjs")) assertTrue(name, isWorkflowFile(name))
        for (name in listOf("", "a", ".ts", "dir/a.ts", "../run.ts", "a\\b.ts", ".ignore.ts", "-bad.ts", "a.ts\n", "π.js", "foo.py")) assertFalse(name, isWorkflowFile(name))
        val next = folder.copy(files = listOf(WorkflowFile("Workflow.ts", ""), WorkflowFile("workflow-2.ts", ""))).newName()
        assertEquals("workflow-3.ts", next)
        assertEquals("workflow-3.ts", folder.newName(listOf("WORKFLOW.ts", "workflow-2.ts")))
        val example = WorkflowEdit(folder.directory, null, next, workflowExample(next))
        assertTrue("name becomes the workflow name", "\"review\"" in example.named("review.mjs").source)
        assertEquals("handwritten", example.copy(source = "handwritten").named(next).source)
        assertEquals(WorkflowEdit.Problem.Taken, example.named("One.ts").problem(folder))
        assertEquals(WorkflowEdit.Problem.Empty, edit.copy(source = "  ").problem(folder))
        assertEquals(WorkflowEdit.Problem.Folder, example.problem(folder.copy(single = true)))
        assertEquals(null, edit.problem(folder.copy(single = true)))
    }

    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private fun store(current: WorkflowFiles, answer: String = """{"changed":true,"problems":[]}""") =
        WorkflowFileStore { method, payload ->
            calls += method to payload
            when (method) {
                "workflows.getDefinition" -> WireJson.encodeToJsonElement(WorkflowFiles.serializer(), current)
                "workflows.saveDefinition" -> WireJson.parseToJsonElement(answer)
                else -> error(method)
            }
        }

    @Test fun `an edit, deletion, name collision or different folder is never overwritten`() = runTest {
        val moved = folder.copy(directory = "/other")
        val gone = folder.copy(files = emptyList())
        val changed = folder.copy(files = listOf(file.copy(source = "from the computer")))
        for ((target, current) in listOf(edit to moved, edit to gone, edit to changed, edit.copy(original = null) to folder)) {
            val (received, answer) = store(current).save(target)
            assertEquals(current, received)
            assertEquals(null, answer)
        }
        assertEquals(List(4) { "workflows.getDefinition" }, calls.map { it.first })
        val alreadySaved = folder.copy(files = listOf(file.copy(source = edit.source)))
        assertTrue(store(alreadySaved).save(edit).second!!.changed)
        assertEquals("a lost acknowledgement never causes another write", "workflows.getDefinition", calls.last().first)
    }

    @Test fun `a new file is checked then written using only name and source, and load problems differ from a refusal`() = runTest {
        val added = edit.copy(original = null, name = "new.ts")
        val checked = store(folder, """{"changed":true,"problems":[{"message":"Did not load"}]}""").save(added).second!!
        assertTrue(checked.changed)
        assertEquals("Did not load", checked.problems.single().message)
        assertEquals(listOf("workflows.getDefinition", "workflows.saveDefinition"), calls.map { it.first })
        assertEquals(buildJsonObject { put("name", added.name); put("source", added.source) }, calls.last().second)
        val more = folder.copy(files = folder.files + WorkflowFile("elsewhere.ts", "different"))
        val refused = store(more, """{"changed":false,"problems":[{"line":8,"message":"Bad code"}]}""").save(edit).second!!
        assertFalse(refused.changed)
        assertEquals(8, refused.problems.single().line)
    }
}

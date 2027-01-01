package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.WorkflowDraft
import dev.mako.vita.code.data.pairing
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WorkflowEdit
import dev.mako.vita.protocol.WorkflowFile
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.workflowExample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkflowEditorTest {
    @Test fun `merging changes only the draft and a second computer edit still needs review and confirmation`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val machine = stage.host.connection
            val line = PlayedLine(machine)
            val read = "workflows.getDefinition"
            val save = "workflows.saveDefinition"
            fun code(retries: Int, timeout: Int, last: String) =
                "const retries = $retries\nconst quiet = true\nconst timeout = $timeout\nbuild()\n$last()"
            val before = WorkflowFile("demo.ts", code(1, 60, "publish"))
            val first = code(1, 60, "publishRelease")
            val second = code(1, 90, "publishRelease")
            val merged = code(2, 120, "publishRelease")
            val pairing = machine.saved.pairing
            val original = WorkflowEdit("/workflows", before, before.name, code(2, 120, "publish"))
            val drafts = stage.graph.workflowDrafts
            assertTrue(stage.waitFor { drafts.all.value != null })
            drafts.keep(WorkflowDraft(pairing, "merge", original))
            fun edit() = drafts.all.value!!.single().edit
            fun answer(at: Int, code: String) {
                assertTrue(stage.waitFor { line.asked(read).size == at })
                line.answer(line.asked(read).last(), json("""{"directory":"/workflows","single":false,"files":[{"name":"demo.ts","source":"${code.replace("\n", "\\n")}"}]}"""))
                stage.turn(450)
            }
            val compare = say(R.string.thread_workflow_compare)
            val merge = say(R.string.thread_workflow_merge)
            val action = say(R.string.thread_save)
            val confirm = say(R.string.thread_save_2, before.name)
            stage.sheet { close -> WorkflowDraftSheet(pairing, "merge", close) }
            answer(1, first)
            stage.tap(compare)
            assertTrue(stage.sees(say(R.string.thread_workflow_compatible)))
            assertEquals(original, edit())
            stage.tap(merge)
            assertEquals(merged, edit().source)
            assertEquals(first, edit().original?.source)
            assertTrue(stage.sees(say(R.string.thread_workflow_local)))
            assertTrue(line.asked(save).isEmpty())
            stage.tap(action)
            assertEquals(1, line.asked(read).size)
            stage.tap(action, pane = confirm)
            answer(2, second)
            assertTrue(line.asked(save).isEmpty())
            stage.tap(compare)
            assertTrue(stage.sees(say(R.string.thread_workflow_overlap)))
            assertTrue(stage.sees(say(R.string.thread_workflow_lines, "3")))
            assertTrue(stage.sees("! "))
            val all = Scope.entries.mapTo(HashSet()) { it.wire }
            stage.permissions(all - Scope.TerminalOperate.wire)
            assertTrue(stage.sees(say(R.string.thread_workflow_read_only)))
            assertFalse(merge in stage.words())
            stage.permissions(all)
            assertTrue(stage.sees(merge))
            stage.tap(say(R.string.thread_workflow_computer))
            if (System.getenv("VITA_PICTURES") != null) {
                stage.scroll(50000f, inside = merge)
                stage.shot("workflow-merge")
            }
            assertEquals(merged, edit().source)
            stage.tap(merge)
            assertEquals(code(2, 90, "publishRelease"), edit().source)
            stage.tap(say(R.string.thread_undo))
            assertEquals(merged, edit().source)
            assertEquals(first, edit().original?.source)
            assertTrue(stage.sees(say(R.string.thread_workflow_phone)))
            stage.tap(say(R.string.thread_workflow_phone))
            stage.tap(merge)
            assertEquals(second, edit().original?.source)
            stage.tap(action)
            assertTrue(line.asked(save).isEmpty())
            stage.tap(action, pane = confirm)
            answer(3, second)
            assertTrue(stage.waitFor { line.asked(save).size == 1 })
            val write = line.asked(save).single()
            assertEquals(merged, write.payload["source"].str())
            line.answer(write, json("""{"changed":true,"problems":[]}"""))
            assertTrue(stage.waitFor { drafts.all.value!!.isEmpty() })
        } finally {
            stage.end()
        }
    }

    @Test fun `the editor checks access and disk before saving and keeps rejected code`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val machine = stage.host.connection
            val line = PlayedLine(machine)
            val read = "workflows.getDefinition"
            val save = "workflows.saveDefinition"
            val folder = json("""{"directory":"/workflows","single":false,"files":[{"name":"demo.ts","source":"before","workflows":["demo@1"]}]}""")
            fun answer(at: Int) {
                assertTrue("read $at", stage.waitFor { line.asked(read).size == at })
                line.answer(line.asked(read).last(), folder)
                stage.turn(450)
            }
            val all = Scope.entries.mapTo(HashSet()) { it.wire }
            stage.permissions(all - Scope.TerminalOperate.wire)
            stage.workflowFiles(listOf(machine))
            answer(1)
            assertTrue(stage.sees("demo.ts"))
            assertFalse(say(R.string.thread_workflow_new) in stage.words())
            stage.permissions(all)
            assertTrue(stage.sees(say(R.string.thread_workflow_new)))
            stage.tap(say(R.string.thread_workflow_new))
            assertTrue(stage.sees(say(R.string.thread_workflow_source)))
            stage.shot("workflow-editor")
            val confirm = say(R.string.thread_save_2, "workflow.ts")
            val action = say(R.string.thread_save)
            stage.tap(action)
            assertTrue(stage.sees(confirm))
            assertTrue(line.asked(save).isEmpty())
            stage.tap(action, pane = confirm)
            answer(2)
            assertTrue(stage.waitFor { line.asked(save).size == 1 })
            val sent = line.asked(save).single()
            assertEquals("workflow.ts", sent.payload["name"].str())
            assertEquals(workflowExample("workflow.ts"), sent.payload["source"].str())
            line.answer(sent, json("""{"changed":false,"problems":[{"line":4,"message":"Invalid definition"}]}"""))
            assertTrue(stage.sees { "Invalid definition" in it && "4" in it })
            assertEquals(workflowExample("workflow.ts"), stage.graph.workflowDrafts.all.value!!.single().edit.source)
            stage.tap(action)
            stage.permissions(all - Scope.TerminalOperate.wire)
            stage.turn(150)
            stage.tap(action, pane = confirm)
            assertEquals(2, line.asked(read).size)
            assertEquals("write access revoked during confirmation", 1, line.asked(save).size)
            assertTrue(stage.sees(say(R.string.thread_workflow_read_only)))
            stage.tap(say(R.string.thread_workflow_discard))
            assertTrue(stage.sees(say(R.string.thread_workflow_discard_title)))
            stage.tap(say(R.string.thread_workflow_discard), pane = say(R.string.thread_workflow_discard_title))
            assertTrue(stage.sees(say(R.string.thread_workflow_files)))
            assertTrue(stage.graph.workflowDrafts.all.value!!.isEmpty())
            answer(3)
            stage.permissions(all)
            stage.turn(150)
            stage.tap("demo.ts")
            stage.tap(say(R.string.thread_workflow_source))
            val edited = workflowExample("demo.ts")
            stage.typeInFocusedField(edited)
            stage.turn(180)
            stage.tap(say(R.string.thread_workflow_review))
            assertTrue(stage.sees(say(R.string.thread_workflow_local)))
            assertTrue(stage.sees("- 1"))
            assertTrue(stage.sees("+ 1"))
            assertEquals(1, line.asked(save).size)
            stage.tap(action)
            val update = say(R.string.thread_save_2, "demo.ts")
            stage.tap(action, pane = update)
            assertTrue(stage.waitFor { line.asked(read).size == 4 })
            val changed = json("""{"directory":"/workflows","single":false,"files":[{"name":"demo.ts","source":"after"}]}""")
            line.answer(line.asked(read).last(), changed)
            assertTrue(stage.sees(say(R.string.thread_workflow_conflict)))
            assertEquals(1, line.asked(save).size)
            stage.tap(say(R.string.thread_workflow_compare))
            assertTrue(stage.sees(say(R.string.thread_workflow_local)))
            assertTrue(stage.sees(say(R.string.thread_workflow_remote)))
            assertTrue(stage.sees("after"))
            stage.tap(say(R.string.thread_workflow_replace))
            assertTrue(stage.sees(say(R.string.thread_workflow_local)))
            assertTrue(stage.sees("after"))
            assertEquals(1, line.asked(save).size)
            stage.tap(action)
            stage.tap(action, pane = update)
            assertTrue(stage.waitFor { line.asked(read).size == 5 })
            line.answer(line.asked(read).last(), changed)
            assertTrue(stage.waitFor { line.asked(save).size == 2 })
            val write = line.asked(save).last()
            assertEquals("demo.ts", write.payload["name"].str())
            assertEquals(edited, write.payload["source"].str())
            line.answer(write, json("""{"changed":true,"problems":[]}"""))
            assertTrue(stage.waitFor { say(R.string.thread_saved_2, "demo.ts") in stage.toasts })
            assertTrue(stage.graph.workflowDrafts.all.value!!.isEmpty())
        } finally {
            stage.end()
        }
    }

    @Test fun `the draft shortcut checks the pairing and returns to its caller without opening the file list`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val machine = stage.host.connection
            stage.link(Link.Off)
            val pairing = machine.saved.pairing
            val file = WorkflowFile("demo.ts", "original")
            val draft = WorkflowDraft(pairing, "first", WorkflowEdit("/workflows", file, file.name, "unfinished"))
            val drafts = stage.graph.workflowDrafts
            assertTrue(stage.waitFor { drafts.all.value != null })
            drafts.keep(draft)
            var closed = 0
            fun open(owner: String, id: String) = stage.sheet { close ->
                WorkflowDraftSheet(owner, id) { closed++; close() }
            }
            open("previous pairing", "first")
            assertTrue(stage.waitFor { closed == 1 })
            open(pairing, "removed")
            assertTrue(stage.waitFor { closed == 2 })
            open(pairing, "first")
            assertTrue(stage.sees(say(R.string.thread_workflow_source)))
            assertTrue(stage.sees(say(R.string.thread_is_offline_2, machine.saved.label)))
            stage.tap(say(R.string.thread_workflow_review))
            assertTrue(stage.sees("unfinished"))
            assertTrue(stage.sees("original"))
            stage.tap(say(R.string.thread_workflow_keep))
            assertTrue(stage.waitFor { closed == 3 })
            assertFalse(say(R.string.thread_workflow_files) in stage.words())
            assertEquals(draft, drafts.all.value!!.single())
        } finally {
            stage.end()
        }
    }

    @Test fun `closing offline keeps edits and reconnecting compares against the original without running code`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val machine = stage.host.connection
            val line = PlayedLine(machine)
            val read = "workflows.getDefinition"
            fun answer(at: Int, source: String) {
                assertTrue(stage.waitFor { line.asked(read).size == at })
                line.answer(line.asked(read).last(), json("""{"directory":"/workflows","single":false,"files":[{"name":"demo.ts","source":"$source"}]}"""))
            }
            stage.workflowFiles(listOf(machine))
            answer(1, "before")
            assertTrue(stage.sees("demo.ts"))
            stage.tap("demo.ts")
            stage.tap(say(R.string.thread_workflow_source))
            stage.typeInFocusedField("my work")
            stage.link(Link.Off)
            assertTrue(stage.sees(say(R.string.thread_is_offline_2, machine.saved.label)))
            stage.reopen()
            stage.workflowFiles(listOf(machine))
            assertTrue(stage.sees(say(R.string.thread_workflow_drafts)))
            stage.tap("demo.ts")
            assertTrue(stage.sees(say(R.string.thread_workflow_source)))
            assertEquals(1, line.asked(read).size)
            stage.link(Link.Online)
            answer(2, "another edit")
            assertTrue(stage.sees(say(R.string.thread_workflow_conflict)))
            stage.tap(say(R.string.thread_workflow_compare))
            assertTrue(stage.sees("another edit"))
            stage.tap(say(R.string.thread_workflow_keep))
            answer(3, "another edit")
            assertTrue(stage.sees(say(R.string.thread_workflow_new)))
            stage.tap(say(R.string.thread_workflow_new))
            stage.tap(say(R.string.thread_workflow_name))
            stage.typeInFocusedField("other.ts")
            stage.turn(150)
            stage.tap(say(R.string.thread_workflow_keep))
            answer(4, "another edit")
            assertTrue(stage.sees("other.ts"))
            val drafts = stage.graph.workflowDrafts.all.value!!.map { it.edit }
            assertEquals(listOf("other.ts", "demo.ts"), drafts.map { it.name })
            assertEquals(workflowExample("other.ts"), drafts.first().source)
            assertEquals("my work", drafts.last().source)
            assertEquals("before", drafts.last().original!!.source)
            stage.permissions(Scope.entries.mapTo(HashSet()) { it.wire } - Scope.FilesystemRead.wire)
            assertTrue(stage.sees(say(R.string.thread_workflow_cannot_read, machine.saved.label)))
            assertFalse("other.ts" in stage.words())
            assertTrue(line.asked("workflows.saveDefinition").isEmpty())
        } finally {
            stage.end()
        }
    }
}

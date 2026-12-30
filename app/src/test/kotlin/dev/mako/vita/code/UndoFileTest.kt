package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.review.fileRevision
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One file goes back to what it was before the agent, and nothing else does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UndoFileTest {
    private val disk = linkedMapOf("price.kt" to "one\nnew price\nthree\n", "tax.kt" to "one\nnew tax\nthree\n")

    private fun patch(name: String) = "diff --git a/$name.kt b/$name.kt\nindex 1111111..2222222 100644\n--- a/$name.kt\n+++ b/$name.kt\n@@ -1,3 +1,3 @@\n one\n-old $name\n+new $name\n three\n"
    private val fresh = "diff --git a/fresh.kt b/fresh.kt\nnew file mode 100644\n--- /dev/null\n+++ b/fresh.kt\n@@ -0,0 +1,1 @@\n+brand new\n"

    /** A computer with files on it, which writes over no other text than the one it is told. */
    private fun mac() = StandInMac("""{"attachmentUploads":true}""").apply {
        answers["subscribeVcsStatus"] = { json("""{"local":{"files":3}}""") }
        answers["review.getDiffPreview"] = {
            val changed = listOf("price", "tax").filter { "old $it" !in disk.getValue("$it.kt") }
            val stats = changed.joinToString("") { """{"path":"$it.kt","changeType":"change","additions":1,"deletions":1,"fingerprint":"$it"},""" }
            json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(changed.joinToString("", transform = ::patch) + fresh)},"diffHash":"${changed.size}","truncated":false,"files":[$stats{"path":"fresh.kt","changeType":"new","additions":1,"deletions":0,"fingerprint":"f"}]}]}""")
        }
        answers["projects.readFile"] = { asked -> buildJsonObject { put("relativePath", asked["relativePath"].str()); put("contents", disk.getValue(asked["relativePath"].str()!!)); put("truncated", false) } }
        answers["projects.writeFile"] = { asked ->
            val path = asked["relativePath"].str()!!
            if (asked["ifRevisions"].arr().orEmpty().none { it.str() == fileRevision(disk.getValue(path)) }) throw Refusal("ProjectWriteFileError", "The file has changed")
            disk[path] = asked["contents"].str()!!
            json("""{"relativePath":"$path"}""")
        }
        thread("work", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
    }

    private fun Phone.undo(file: String) {
        hold(file); until("its menu") { sees("Undo changes") }
        tap("Undo changes"); until("it asks first") { sees("Undo the changes to this file?") }
    }

    @Test fun `one file is undone, the others stay, and it can be put back`() = mac().use { mac ->
        with(Phone()) {
            val before = LinkedHashMap(disk)
            val host = join(mac)
            changesOf(host); until("the changes") { sees("new price") && sees("new tax") }; turn(600)
            undo("price.kt"); shot("undo-file")
            assertEquals("nothing happens before the answer", before, disk)
            tap("Undo"); until("it is undone") { disk["price.kt"] == "one\nold price\nthree\n" }
            assertEquals(before["tax.kt"], disk["tax.kt"])
            until("it says so") { sees("Put back") }; shot("undo-file-done")
            until("the page follows, though the computer has not said that anything changed") { !sees("new price") && sees("new tax") }
            tap("Put back"); until("it is there again") { disk == before && sees("new price") }
            end()
        }
    }

    @Test fun `later edits stay, and changed lines are left to the agent`() = mac().use { mac ->
        with(Phone()) {
            val host = join(mac)
            changesOf(host); until("the changes") { sees("new price") }; turn(600)
            disk["price.kt"] = "zero\none\nnew price\nthree\nmy own line\n"
            undo("price.kt"); tap("Undo")
            until("only the change is gone") { disk["price.kt"] == "zero\none\nold price\nthree\nmy own line\n" }

            disk["tax.kt"] = "one\nmy better tax\nthree\n"
            undo("tax.kt"); tap("Undo")
            until("it says why not") { sees("These lines have changed since") }
            assertEquals("one\nmy better tax\nthree\n", disk["tax.kt"])
            tap("Ask the agent"); turn(600)
            val draft = graph.drafts.open(Drafts.thread(host.id, "work"))
            assertTrue(draft.string, "tax.kt" in draft.string)
            assertTrue("the user sends it", mac.calls.none { it.method.startsWith("message") || it.method.startsWith("run") })
            end()
        }
    }

    @Test fun `a new file is left to the agent`() = mac().use { mac ->
        with(Phone()) {
            val host = join(mac)
            changesOf(host); until("the changes") { sees("brand new") }; turn(600)
            hold("fresh.kt"); until("its menu") { sees("Ask the agent to undo") }
            assertFalse(sees("Undo changes"))
            tap("Ask the agent to undo"); turn(600)
            assertTrue("fresh.kt" in graph.drafts.open(Drafts.thread(host.id, "work")).string)
            assertTrue(mac.asked("projects.writeFile").isEmpty())
            end()
        }
    }
}

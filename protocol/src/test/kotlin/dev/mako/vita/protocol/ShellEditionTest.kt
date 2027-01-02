package dev.mako.vita.protocol

import java.io.ByteArrayOutputStream
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** When there is something else to save than before. */
class ShellEditionTest {
    private val at = "2026-12-22T10:00:00.000Z"
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!
    private fun row(id: String, more: String = "") = """{"id":"$id","projectId":"p","title":"T","modelSelection":{"instanceId":"i","model":"m"},"createdAt":"$at"$more}"""
    private fun project(title: String = "P") = """{"id":"p","title":"$title","workspaceRoot":"/p","createdAt":"$at"}"""
    private fun snapshot(sequence: Int = 5, log: String = "one", threads: String = "${row("a")},${row("b")}", project: String = project(), more: String = "") =
        """{"snapshotSequence":$sequence,"eventLogId":"$log","serverVersion":"1","projects":[$project],"threads":[$threads]$more}"""

    private val list = ShellReducer().apply { restore(json(snapshot())); ask("1") }
    private fun saved(from: ShellReducer = list) = ByteArrayOutputStream().also { from.save(it) }.toString()

    private fun same(what: String, change: () -> Unit) {
        val edition = list.edition
        val text = saved()
        change()
        assertEquals(what, text, saved())
        assertSame(what, edition, list.edition)
    }

    private fun other(what: String, change: () -> Unit) {
        val edition = list.edition
        change()
        assertNotSame(what, edition, list.edition)
    }

    private fun say(item: String) { list.apply(json(item)) }

    @Test
    fun `older removals apply until a thread returns or a fresh snapshot replaces the list`() {
        val snapshot = snapshot(more = ""","olderSettled":{"before":"$at","counts":[]}""")
        list.replace(json(snapshot))
        say("""{"kind":"thread.removed","sequence":6,"threadId":"unlisted"}""")
        say("""{"kind":"thread.patched","sequence":7,"location":"archived","threadId":"a"}""")
        assertEquals(setOf("unlisted", "a"), list.shell.olderSettled?.removed)
        say("""{"kind":"thread.updated","sequence":8,"location":"active","thread":${row("a")}}""")
        assertEquals(setOf("unlisted"), list.shell.olderSettled?.removed)
        list.replace(json(snapshot))
        assertTrue(list.shell.olderSettled!!.removed.isEmpty())
    }

    @Test
    fun `a computer that has nothing new leaves nothing to save`() {
        same("the same log") { say("""{"kind":"synchronized"}""") }
        assertTrue(list.shell.live)
        same("the connection ends and comes back") { list.markStale(); list.ask("1"); say("""{"kind":"synchronized","eventLogId":"one"}""") }
        same("said before") { say("""{"kind":"thread.removed","sequence":5,"threadId":"a"}""") }
        same("the whole list again") { say("""{"kind":"snapshot","snapshot":${snapshot()}}""") }
    }

    @Test
    fun `every place and everything in the list is something to save`() {
        other("a place") { say("""{"kind":"cursor","sequence":6}""") }
        other("a row") { say("""{"kind":"thread.patched","sequence":7,"location":"active","threadId":"a","patch":{"title":"New"}}""") }
        other("what this app does not know, without a place") { say("""{"kind":"thread.patched","location":"active","threadId":"a","patch":{"later":1}}""") }
        other("a thread is gone, without a place") { say("""{"kind":"thread.removed","threadId":"a"}""") }
        other("a project") { say("""{"kind":"project.updated","project":${project("Q")}}""") }
        other("a new log") { say("""{"kind":"synchronized","eventLogId":"two"}""") }
        list.ask("2")
        other("the version that named the log") { say("""{"kind":"synchronized","eventLogId":"two"}""") }
        other("the folder without a project") { list.scratch("/p") }
        same("the same folder") { list.scratch("/p") }
    }

    @Test
    fun `a malformed progress message does not consume its sequence or corrupt a pending row`() {
        list.replace(json(snapshot(threads = row("a", ""","activeRunId":"run""""))))
        say("""{"kind":"thread.patched","sequence":6,"threadId":"a","location":"active","patch":{"itemCount":1}}""")
        val before = list.shell
        val edition = list.edition
        val progress = """"kind":"thread.patched","sequence":7,"threadId":"a","location":"active""""
        assertThrows(SerializationException::class.java) {
            say("""{$progress,"patch":{"itemCount":2,"latestVisibleMessage":{"text":"missing id"}}}""")
        }
        assertSame(edition, list.edition)
        assertSame(before, list.shell)
        val stored = ShellReducer().apply { replace(json(saved())) }
        assertEquals(6L, stored.shell.sequence)
        assertEquals(1, stored.shell.threads.getValue("a").itemCount)
        say("""{$progress,"patch":{"itemCount":2}}""")
        assertEquals(7L, list.shell.sequence)
        assertEquals(2, list.shell.threads.getValue("a").itemCount)
    }

    @Test
    fun `interleaved progress has the same rows and offline bytes as decoding every update`() {
        val ids = List(24) { "chat-$it" }
        val helper = row("helper", ""","activeRunId":"run","tags":["vita-code:polish"]""")
        val rows = ids.joinToString(",", postfix = ",$helper") { row(it, ""","activeRunId":"run","later":{"unknown":true}""") }
        val start = json(snapshot(threads = rows))
        list.replace(start)
        val first = list.shell
        val reference = ShellReducer().apply { replace(start) }
        var serial = first.sequence
        fun patch(id: String, fields: String) {
            val event = """"kind":"thread.patched","threadId":"$id","location":"active","patch":{$fields}"""
            say("""{$event,"sequence":${++serial}}""")
            // Unsequenced patches always decode the complete row, including default values.
            reference.apply(json("""{$event}"""))
            reference.apply(json("""{"kind":"cursor","sequence":$serial}"""))
            assertEquals(reference.shell, list.shell)
        }
        for ((i, id) in ids.withIndex()) {
            patch(id, """"itemCount":$i,"updatedAt":"2026-12-22T10:01:00Z"""")
            patch(id, """"latestVisibleMessage":{"id":"a","text":"ok","role":"assistant","updatedAt":"$at","future":42}""")
        }
        assertTrue(first.threads.values.all { it.itemCount == 0 && it.latestVisibleMessage == null })
        assertEquals(ids, list.shell.threads.keys.toList())
        patch("helper", """"itemCount":4""")
        assertEquals(4, list.shell.helpers.getValue("helper").itemCount)
        patch(ids[9], """"latestVisibleMessage":null""")
        patch(ids[10], """"updatedAt":null,"itemCount":null""")
        patch(ids[11], """"activeRunId":null,"title":"Finished"""")
        val remove = json("""{"kind":"thread.removed","sequence":${++serial},"threadId":"${ids[12]}"}""")
        val replace = json("""{"kind":"thread.updated","sequence":${++serial},"location":"active","thread":${row(ids[13])}}""")
        val add = json("""{"kind":"thread.updated","sequence":${++serial},"location":"active","thread":${row(ids[12])}}""")
        for (reducer in listOf(list, reference)) {
            reducer.apply(remove)
            reducer.apply(replace)
            reducer.apply(add)
        }
        assertEquals(ids - ids[12] + ids[12], list.shell.threads.keys.toList())
        assertEquals(0, list.shell.threads.getValue(ids[12]).itemCount)
        assertEquals(saved(reference), saved())
        same("repeat the stored list") { list.replace(json(saved())) }
        assertEquals(reference.shell, list.shell)
    }

    @Test
    fun `a whole list differs by any part of it`() {
        fun whole(what: String, text: String) = other(what) { say("""{"kind":"snapshot","snapshot":$text}""") }
        whole("a row", snapshot(threads = "${row("a")},${row("b", ""","itemCount":2""")}"))
        whole("the order", snapshot(threads = "${row("b", ""","itemCount":2""")},${row("a")}"))
        whole("a row less", snapshot(threads = row("a")))
        whole("the place", snapshot(sequence = 4, threads = row("a")))
        whole("the log", snapshot(sequence = 4, log = "two", threads = row("a")))
        whole("the older ones", snapshot(sequence = 4, log = "two", threads = row("a"), more = ""","olderSettled":{"before":"$at","counts":[]}"""))
    }

    @Test
    fun `what is written stands for the edition it was taken from`() {
        val before = list.edition
        val written = list.save(object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, from: Int, count: Int) {
                if (size() == 0) say("""{"kind":"cursor","sequence":6}""")
                super.write(bytes, from, count)
            }
        })
        assertSame(before, written)
        assertNotSame("what came meanwhile is still to be saved", written, list.edition)
    }

    @Test
    fun `a saved list with another folder than the known one is not the same`() {
        val text = json(snapshot())
        assertNotNull(ShellReducer().restore(text))
        assertNull(ShellReducer().apply { scratch("/p") }.restore(text))
        val marked = json(saved(ShellReducer().apply { restore(text); scratch("/p") }))
        assertNotNull(ShellReducer().apply { scratch("/p") }.restore(marked))
    }
}

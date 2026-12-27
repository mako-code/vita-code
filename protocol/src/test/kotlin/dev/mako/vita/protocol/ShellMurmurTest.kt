package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which news of the thread list may wait a moment, because nothing that is shown depends on them. */
class ShellMurmurTest {
    private val at = "2026-12-22T10:00:00.000Z"
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!
    private fun row(id: String, more: String = "") = """{"id":"$id","projectId":"p","title":"T","modelSelection":{"instanceId":"i","model":"m"},"createdAt":"$at"$more}"""
    private var sequence = 1
    private val list = ShellReducer().apply { replace(json("""{"snapshotSequence":1,"projects":[],"threads":[${row("works", ""","activeRunId":"r","status":"running"""")},${row("rests")}]}""")) }

    private fun murmurs(item: String): Boolean {
        list.apply(json("""{"sequence":${++sequence},$item}"""))
        assertEquals("whoever connects again goes on from here", sequence.toLong(), list.shell.sequence)
        return list.murmur
    }
    private fun patch(id: String, fields: String) = murmurs(""""kind":"thread.patched","location":"active","threadId":"$id","patch":{$fields}""")

    @Test
    fun `an agent that goes on writing can wait`() {
        assertTrue(patch("works", """"latestVisibleMessage":{"id":"m","role":"assistant","text":"Reading","updatedAt":"$at"},"updatedAt":"2026-12-22T10:00:01.000Z""""))
        assertTrue(patch("works", """"itemCount":7"""))
        assertTrue(murmurs(""""kind":"cursor""""))
        assertEquals(7, list.shell.threads.getValue("works").itemCount)
    }

    @Test
    fun `whatever a row shows is told at once`() {
        assertFalse(patch("works", """"title":"Better""""))
        assertFalse(patch("works", """"status":"waiting","itemCount":8"""))
        assertFalse("a new message in a thread that rests", patch("rests", """"latestVisibleMessage":{"id":"m","role":"assistant","text":"Done","updatedAt":"$at"}"""))
        assertFalse("its turn ends", patch("works", """"activeRunId":null"""))
        assertFalse(murmurs(""""kind":"thread.updated","location":"active","thread":${row("new", ""","activeRunId":"r"""")}"""))
        assertFalse(murmurs(""""kind":"thread.removed","threadId":"rests""""))
    }

    @Test
    fun `what somebody decided about the list is told once, and only while the list is whole`() {
        fun decides(item: String): Boolean { murmurs(item); return list.decided() }
        fun decides(id: String, fields: String) = decides(""""kind":"thread.patched","location":"active","threadId":"$id","patch":{$fields}""")
        fun gone(id: String) = decides(""""kind":"thread.updated","location":"archived","thread":${row(id)}""")
        assertFalse("still catching up", decides("rests", """"title":"Caught up""""))
        list.apply(json("""{"kind":"synchronized"}"""))
        assertTrue("and then it is told", list.decided())
        for (choice in listOf(
            """"title":"Better"""", """"pinnedAt":"$at"""", """"pinOrderKey":"b"""", """"activeOrderKey":"c"""", """"settledOverride":"settled","settledAt":"$at"""",
            """"snoozedUntil":"$at"""", """"group":{"id":"g","name":"Shop"}""", """"tags":["later"]""",
        )) {
            assertTrue(choice, decides("rests", choice))
            assertFalse("only once", list.decided())
        }
        assertFalse("an agent works", decides("works", """"itemCount":9"""))
        assertFalse("an agent stops", decides("works", """"activeRunId":null,"status":"completed""""))
        assertTrue("a thread is put away", gone("rests"))
        assertFalse("it was not there", gone("rests"))
        assertTrue("a new one", decides(""""kind":"thread.updated","location":"active","thread":${row("new")}"""))
        assertFalse("a helper of an agent", decides(""""kind":"thread.updated","location":"active","thread":${row("sub", ""","lineage":{"parentThreadId":"works","relationshipToParent":"subagent"}""")}"""))
        assertTrue("deleted", decides(""""kind":"thread.removed","threadId":"new""""))
        assertTrue("a project", decides(""""kind":"project.updated","project":{"id":"p","title":"Shop","workspaceRoot":"/shop","createdAt":"$at"}"""))
    }

    @Test
    fun `only a fresh permanent deletion discards saved history`() {
        fun remove(fields: String) = list.apply(json("""{"kind":"thread.removed","threadId":"rests",$fields}"""))
        assertEquals(ShellReducer.Outcome.Applied, remove(""""sequence":2"""))
        assertEquals(ShellReducer.Outcome.Applied, remove(""""sequence":3,"deleted":false"""))
        assertEquals(ShellReducer.Outcome.Applied, remove(""""sequence":4,"deleted":"true""""))
        assertEquals(ShellReducer.Outcome.Applied, remove(""""deleted":true"""))
        assertEquals(ShellReducer.Outcome.Applied, remove(""""sequence":4,"deleted":true"""))
        assertEquals(ShellReducer.Outcome.ThreadDeleted, remove(""""sequence":5,"deleted":true"""))
        assertEquals(ShellReducer.Outcome.Applied, remove(""""sequence":5,"deleted":true"""))
    }
}

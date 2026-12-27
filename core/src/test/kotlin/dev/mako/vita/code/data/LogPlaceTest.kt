package dev.mako.vita.code.data

import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.placeIn
import dev.mako.vita.protocol.putPlace
import dev.mako.vita.protocol.reached
import dev.mako.vita.protocol.reduce
import dev.mako.vita.protocol.saveTo
import dev.mako.vita.protocol.savedThread
import dev.mako.vita.protocol.threadStateOf
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a phone holds of a computer, without any network, so that thousands of histories can be tried. */
class LogPlaceTest {
    /** A phone with the list and one thread open. It asks and reads as the connection and an open thread do. */
    private class Phone(val computer: EventLogs) {
        var list = ShellReducer()
        var thread = ThreadState()
        val asked = ArrayList<JsonObject>()
        var snapshots = 0

        private fun ask(place: dev.mako.vita.protocol.LogPlace?) = buildJsonObject { putPlace(place) }.also { asked += it }

        /** Reads the list, all of it or only the first [most] items. True when it is current. */
        fun list(most: Int = Int.MAX_VALUE): Boolean {
            list.markStale()
            while (true) {
                val answer = computer.list(ask(list.ask(computer.version)))
                if (answer.first()["snapshot"] != null) snapshots++
                if (answer.take(most).none { list.apply(it) == ShellReducer.Outcome.SnapshotRequired }) return most >= answer.size
            }
        }

        fun thread(id: String, most: Int = Int.MAX_VALUE, web: Boolean = false): Boolean {
            val log = list.shell.eventLogId
            if (web && thread.placeIn(log) == null) computer.page(id)?.let { thread = threadStateOf(it) }
            val answer = computer.thread(id, ask(thread.placeIn(log))) ?: return false.also { thread = ThreadState() }
            if (answer.first()["projection"] != null) snapshots++
            for (item in answer.take(most)) thread = thread.reduce(item).let { if (it.eventLogId == null) it.copy(eventLogId = log) else it }
            return most >= answer.size
        }

        /** The app ends and begins again with what it saved. */
        fun restart() {
            if (list.place != null) list = ShellReducer().also { next -> next.replace(WireJson.parseToJsonElement(ByteArrayOutputStream().also(list::save).toString()).obj()!!) }
            if (thread.sequence >= 0) thread = savedThread(ByteArrayOutputStream().also(thread::saveTo).toByteArray().inputStream())
        }

        fun titles() = list.shell.threads.mapValues { it.value.title }
        fun words() = thread.messages.map { it.text }
    }

    private fun EventLogs.titles() = threads().mapValues { it.value.joinToString("|") }

    private fun Phone.checked(why: String) {
        assertTrue(why, list())
        assertEquals(why, computer.titles(), titles())
        if (thread("a")) assertEquals(why, computer.texts("a"), words()) else assertTrue(why, computer.texts("a").isEmpty())
    }

    @Test
    fun `whatever is restored and whenever it is cut off, the phone ends with what the computer has`() {
        repeat(6_000) { seed ->
            val random = Random(seed)
            val computer = EventLogs().apply { start() }
            val phone = Phone(computer)
            val backups = mutableListOf(computer.disk)
            val story = StringBuilder("seed $seed:")
            var word = 0
            repeat(4 + random.nextInt(22)) {
                when (random.nextInt(11)) {
                    0, 1, 2, 3 -> { val thread = "abc"[random.nextInt(3)].toString(); val text = if (random.nextInt(9) == 0) null else "w${word++}"; if (computer.disk.events.none { it.thread == thread && it.text == null }) { computer.write(thread, text); story.append(" $thread=$text") } }
                    4 -> { backups += computer.disk; story.append(" backup") }
                    5 -> { val at = random.nextInt(backups.size); computer.disk = backups[at]; computer.start(); story.append(" restore$at") }
                    6 -> { computer.start(version = "2.${random.nextInt(2)}"); story.append(" start") }
                    7 -> { phone.restart(); story.append(" app") }
                    8 -> { val most = random.nextInt(3); val whole = phone.list(most); story.append(" list$most"); if (whole && random.nextBoolean()) phone.thread("a", random.nextInt(3), random.nextBoolean()) }
                    else -> { story.append(" look"); phone.checked("$story") }
                }
            }
            phone.checked("$story")
            assertTrue("$story", phone.asked.all { "afterSequence" !in it || "eventLogId" in it })
        }
    }

    private fun told() = EventLogs().apply { start(); write("a", "one"); write("b", "two") }

    @Test
    fun `a computer that only started again tells what was missed and nothing else`() {
        val computer = told()
        val phone = Phone(computer).apply { checked("first") }
        assertEquals(2, phone.snapshots)
        repeat(3) {
            computer.start(version = "2.$it")
            computer.write("a", "more $it")
            phone.restart()
            phone.checked("start $it")
        }
        assertEquals(2, phone.snapshots)
    }

    @Test
    fun `a computer that names no log is asked as ever`() {
        val computer = EventLogs().apply { start(names = false); write("a", "one") }
        val phone = Phone(computer).apply { checked("first") }
        for (version in listOf("1", "1.1")) {
            computer.start(names = false, version = version)
            computer.write("a", version)
            phone.restart()
            phone.checked(version)
        }
        assertEquals(2, phone.snapshots)
        assertTrue(phone.asked.none { "eventLogId" in it })
        assertEquals(listOf(null, null, "1", "1", "2", "2"), phone.asked.map { it["afterSequence"]?.toString() })
    }

    @Test
    fun `an older server after one that named its log is read anew, also when it was cut off`() {
        for (cut in listOf(false, true)) {
            val computer = told()
            val backup = computer.disk
            val phone = Phone(computer)
            repeat(3) { computer.write("a", "lost $it") }
            phone.checked("first")
            computer.disk = backup
            computer.start(names = false)
            repeat(6) { computer.write("a", "kept $it"); computer.write("c", "also $it") }
            if (cut) { phone.list(1); phone.restart() }
            phone.checked("older, cut $cut")
            assertNull(phone.list.shell.eventLogId)
            // And back again, with the new server on the disk the older one wrote.
            computer.start()
            computer.write("a", "newest")
            phone.checked("newer, cut $cut")
            assertEquals(computer.log, phone.list.shell.eventLogId)
            assertEquals(computer.log, phone.thread.eventLogId)
        }
    }

    @Test
    fun `an answer cut off by an older server leaves no place behind that a newer one would believe`() {
        val computer = told()
        val backup = computer.disk
        val phone = Phone(computer)
        repeat(3) { computer.write("a", "lost $it") }
        phone.checked("first")
        computer.disk = backup
        computer.start(names = false)
        repeat(6) { computer.write("b", "kept $it"); computer.write("c", "also $it") }
        phone.list(1)
        computer.start()
        // Only the list was asked for in between. A thread that never met the older server can't know of it, and the newer one takes its place for a good one.
        assertTrue(phone.list())
        assertEquals(computer.titles(), phone.titles())
    }

    @Test
    fun `what a phone saved before there were names is read anew once`() {
        val computer = EventLogs().apply { start(names = false); write("a", "one"); write("a", "lost") }
        val phone = Phone(computer).apply { checked("first") }
        val before = computer.disk
        computer.disk = before.copy(events = before.events.dropLast(1))
        computer.start()
        repeat(4) { computer.write("a", "new $it") }
        phone.restart()
        phone.checked("named now")
        val snapshots = phone.snapshots
        computer.write("a", "more")
        phone.checked("later")
        assertEquals(snapshots, phone.snapshots)
    }

    @Test
    fun `a change counts as said once its number or a new log is reached`() {
        val computer = told()
        val phone = Phone(computer).apply { checked("first") }
        val log = computer.log
        assertTrue(phone.list.shell.reached(2, log))
        assertFalse(phone.list.shell.reached(3, log))
        computer.disk = computer.disk.copy(events = computer.disk.events.take(1), runs = emptyList())
        computer.start()
        phone.list.markStale()
        assertFalse("not while it is unknown", phone.list.shell.reached(3, log))
        phone.checked("restored")
        assertTrue(phone.list.shell.reached(3, log))
        // A server without names: only the number counts.
        assertFalse(dev.mako.vita.protocol.Shell(sequence = 2, live = true).reached(3, null))
    }
}

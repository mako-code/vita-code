package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.DeferredWork
import dev.mako.vita.protocol.ExecutionNode
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.str
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** One open thread, with the way to its older parts and with nobody who looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ThreadSessionTest {
    private val folder = Files.createTempDirectory("session").toFile()
    private val cache = ThreadCache(RuntimeEnvironment.getApplication())
    private val computer = LogComputer()
    private val phone = LogPhone(computer, folder).also { it.connection.start() }
    private val session = ThreadSession(phone.connection, "a", cache)

    @After
    fun close() {
        phone.close()
        computer.close()
        folder.deleteRecursively()
    }

    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default, block)

    @Test
    fun `a provider child reports only live endings and drops them on a restart or removal`() = run {
        phone.online()
        val connection = phone.connection
        phone.until("the thread list") { connection.shell.value.live }
        val root = ExecutionNode("root", rootNodeId = "root", kind = "root_turn", status = "completed", completedAt = 20)
        val end = ThreadState(live = true, nodes = listOf(root), eventLogId = connection.eventLogId)
        connection.rememberChild(session.source, end.copy(live = false))
        connection.rememberChild(session.source, end.copy(eventLogId = "different-log"))
        assertTrue(connection.childOutcomes.value.isEmpty())
        connection.rememberChild(session.source, end)
        assertEquals(root, connection.childOutcomes.value["a"])
        connection.rememberChild(session.source, end.copy(nodes = listOf(root, root.copy(id = "next", status = "running", completedAt = null))))
        assertTrue(connection.childOutcomes.value.isEmpty())
        repeat(40) { connection.rememberChild(ThreadRead(connection, "child-$it"), end) }
        assertEquals(32, connection.childOutcomes.value.size)
        assertFalse("child-0" in connection.childOutcomes.value)
        assertTrue("child-39" in connection.childOutcomes.value)
        connection.forget()
        connection.rememberChild(session.source, end)
        assertTrue(connection.childOutcomes.value.isEmpty())
    }

    private fun row(ordinal: Long, from: String = "a", deferred: DeferredWork? = null) =
        TurnItem("$from$ordinal", "command_execution", from, "run-$from", ordinal = ordinal, status = "completed", updatedAt = ordinal, deferredWork = deferred).let { TimelineRow(0, if (from == "a") "local" else "inherited", from, it.id, it) }

    private fun json(rows: List<TimelineRow>) = JsonArray(rows.map { WireJson.encodeToJsonElement(TimelineRow.serializer(), it) })

    private fun page(rows: List<TimelineRow>, next: String? = null, turn: Boolean = false) = buildJsonObject {
        put("items", json(rows)); put("hasMoreHistory", next != null); put("deferredTurn", turn)
        if (next != null) put("nextCursor", next)
    }

    /** The thread is there with its newest [rows], and says the older ones when it is asked. */
    private suspend fun open(rows: List<TimelineRow>, cursor: String?, all: Int = rows.size, older: (HttpUrl) -> JsonObject) {
        computer.write("a", "said")
        computer.window = { page ->
            val projection = page.getValue("projection").jsonObject
            JsonObject(page + ("projection" to JsonObject(projection + ("visibleTurnItems" to json(rows)))) + buildJsonObject {
                put("turnItemsOmitLocalVisible", true); put("hasMoreHistory", cursor != null)
                if (cursor != null) put("historyCursor", cursor)
            })
        }
        computer.history = older
        phone.online()
        phone.scope.launch { session.run() }
        phone.until("the thread") { session.phase.value == ThreadPhase.Live && session.state.value.rows.size == all }
    }

    @Test
    fun `retry a missing chat while the connection stays online`() = run {
        phone.online()
        phone.scope.launch { session.run() }
        phone.until("not found") { session.phase.value == ThreadPhase.Missing }
        val count = computer.lists.get()
        computer.write("a", "Here it is")
        session.retry()
        phone.until("a fresh read") { session.phase.value == ThreadPhase.Live }
        assertEquals("Here it is", session.state.value.messages.single().text)
        assertEquals("the computer itself never needed a reconnect", count, computer.lists.get())

        // The retry was consumed. Moving a live subscription to a faster route
        // must not briefly tell the reader that this is only an offline copy.
        val leftLive = phone.scope.async(Dispatchers.Unconfined) { session.phase.first { it != ThreadPhase.Live } }
        try {
            val better = SavedRoute.paired(computer.url.replace("127.0.0.1", "localhost").toHttpUrl(), Credential.Bearer("token"))
            phone.connection.setRoutes(listOf(better) + phone.connection.saved.routes)
            phone.until("subscribed on the new route") { phone.connection.route.value?.id == better.id && computer.ways == 1 }
            computer.write("a", "still live")
            phone.until("received the next message") { session.state.value.messages.lastOrNull()?.text == "still live" }
            assertFalse(leftLive.isCompleted)
        } finally { leftLive.cancel() }
    }

    @Test
    fun `a permission error waits for a new attempt without losing the saved messages`() = run {
        computer.write("a", "still readable")
        computer.threadFailure = "EnvironmentScopeRequiredError"
        phone.online()
        phone.scope.launch { session.run() }
        phone.until("the refusal") { session.error.value == ThreadReadError.Permission }
        assertFalse(session.state.value.live)
        assertEquals("still readable", session.state.value.messages.single().text)
        computer.threadFailure = null
        computer.write("a", "after permission changed")
        session.retry()
        phone.until("the new message") { session.state.value.live && session.error.value == null }
        assertEquals("after permission changed", session.state.value.messages.last().text)
    }

    @Test
    fun `typed not found is recognized without English and needs no server text`() = run {
        computer.web200 = false
        computer.threadFailure = "EnvironmentResourceNotFoundError"
        phone.online()
        phone.scope.launch { session.run() }
        phone.until("the missing thread") { session.phase.value == ThreadPhase.Missing }
        assertEquals(null, session.error.value)
    }

    @Test
    fun `a missing RPC method does not mark a saved conversation for deletion`() = run {
        computer.write("a", "kept here")
        computer.threadFailure = "RpcMethodNotFoundError"
        phone.online()
        val job = phone.scope.launch { session.run() }
        phone.until("recovery, not deletion") { session.error.value == ThreadReadError.Sync }
        job.cancel()
        job.join()
        assertEquals("kept here", cache.load(phone.connection.id, "a")?.messages?.single()?.text)
    }

    @Test
    fun `a temporary read problem recovers without a tap`() = run {
        computer.web200 = false
        computer.write("a", "newest")
        computer.trouble = 2
        phone.online()
        phone.scope.launch { session.run() }
        phone.until("the interruption") { session.error.value == ThreadReadError.Sync }
        phone.until("the messages") { session.state.value.live && session.error.value == null }
        assertEquals("newest", session.state.value.messages.single().text)
    }

    private fun shown() = session.state.value.rows.map { it.sourceItemId }

    @Test
    fun `an entry is found although an older page is on its way`() = run {
        val gate = CountDownLatch(1)
        open(listOf(row(20), row(21)), "top") { url ->
            when (url.queryParameter("cursor")) {
                "top" -> page(listOf(row(10), row(11)), "older").also { gate.await(5, TimeUnit.SECONDS) }
                else -> page(listOf(row(1), row(2)))
            }
        }
        session.loadEarlier(phone.scope)
        phone.until("a page on its way") { session.history.value.loading }
        val found = async { session.reveal("a2") }
        delay(200)
        gate.countDown()
        assertTrue("it is there", found.await())
        assertEquals(listOf("a1", "a2", "a10", "a11", "a20", "a21"), shown())
    }

    @Test
    fun `an entry is found in a turn that is being unfolded`() = run {
        val gate = CountDownLatch(1)
        open(listOf(row(1, deferred = DeferredWork("work", 2, 3, deferredTurn = true)), row(9)), null) { page(listOf(row(2), row(3)), turn = true).also { gate.await(5, TimeUnit.SECONDS) } }
        phone.scope.launch { session.loadWork("a1") }
        phone.until("the turn on its way") { session.history.value.work.isNotEmpty() }
        val found = async { session.reveal("a3") }
        delay(200)
        gate.countDown()
        assertTrue("it is there", found.await())
        assertEquals(listOf("a1", "a2", "a3", "a9"), shown())
    }

    @Test
    fun `the newest part of a long thread comes with all from where somebody wants to read on`() = run {
        session.reading = "a10"
        computer.write("a", "said")
        val sizes = java.util.concurrent.CopyOnWriteArrayList<Int>()
        phone.scope.launch { session.state.collect { sizes += it.rows.size } }
        open(listOf(row(20), row(21)), "top", all = 4) { url ->
            when (url.queryParameter("cursor")) {
                "top" -> page(listOf(row(10), row(11)), "older")
                else -> page(listOf(row(1), row(2)))
            }
        }
        assertEquals(listOf("a10", "a11", "a20", "a21"), shown())
        assertTrue("never without it: $sizes", sizes.none { it in 1..3 })
        assertEquals("the way further back is still there", "older", session.state.value.historyCursor)
    }

    @Test
    fun `what a fork took over stays above its own`() = run {
        open(listOf(row(300), row(1_500)), "top") { url ->
            when (url.queryParameter("cursor")) {
                "top" -> page(listOf(row(2_000, "parent"), row(4_000, "parent"), row(100), row(200)), "older")
                else -> page(listOf(row(400, "parent"), row(1_000, "parent")))
            }
        }
        assertTrue(session.reveal("parent1000"))
        assertEquals(listOf("parent400", "parent1000", "parent2000", "parent4000", "a100", "a200", "a300", "a1500"), shown())
    }

    @Test
    fun `nobody follows a thread for long that nobody looks at, and what was missed comes at once`() = run {
        session.lingerMs = 300
        open(listOf(row(1)), null) { page(emptyList()) }
        fun words() = session.state.value.messages.map { it.text }
        phone.connection.alertness = Alertness.Listening
        delay(100)
        assertTrue("somebody can be back in a moment", computer.followed("a"))
        phone.until("it rests") { !computer.followed("a") }
        // The computer hears of it first, on a thread of its own.
        phone.until("it no longer says that this is how things are") { !session.state.value.live }
        phone.until("whoever fetches ended threads may have it") { !cache.isOpen(phone.connection.id, "a") }
        val pages = computer.pages.get()
        computer.write("a", "meanwhile")
        delay(300)
        assertEquals(listOf("said"), words())
        phone.connection.alertness = Alertness.Awake
        phone.until("the news") { session.state.value.live && words() == listOf("said", "meanwhile") }
        assertEquals("only what was missed", pages, computer.pages.get())
        // Whoever is back before that has never been away.
        phone.connection.alertness = Alertness.Listening
        delay(100)
        phone.connection.alertness = Alertness.Awake
        delay(500)
        assertTrue(computer.followed("a") && session.state.value.live)
    }

    @Test
    fun `what was saved while nobody looked is there without a connection`() = run {
        session.lingerMs = 50
        open(listOf(row(1)), null) { page(emptyList()) }
        phone.connection.alertness = Alertness.Listening
        phone.until("it rests") { !cache.isOpen(phone.connection.id, "a") }
        computer.write("a", "meanwhile")
        cache.save(phone.connection.id, "a", latestPage(phone.connection, "a")!!)
        computer.stop()
        phone.connection.alertness = Alertness.Asleep
        phone.until("no connection") { phone.connection.link.value != Link.Online }
        phone.connection.alertness = Alertness.Awake
        phone.until("what was saved") { session.state.value.messages.map { it.text } == listOf("said", "meanwhile") }
        assertFalse(session.state.value.live)
    }

    private fun asks() = computer.asked.filter { it["threadId"].str() == "a" }
    private fun JsonObject.wantsDeltas() = "acceptTextDeltas" in this

    @Test
    fun `a stream that ends without an error is followed again for what came since`() = run {
        open(listOf(row(1)), null) { page(emptyList()) }
        val pages = computer.pages.get()
        val lists = computer.lists.get()
        repeat(2) { at ->
            val before = asks().size
            computer.finish("a")
            computer.write("a", "after end $at")
            phone.until("the news after end $at") { session.state.value.live && session.state.value.messages.lastOrNull()?.text == "after end $at" }
            assertEquals("asked once more", before + 1, asks().size)
        }
        assertEquals("only what was missed", pages, computer.pages.get())
        assertEquals("on the same connection", lists, computer.lists.get())
        assertEquals(null, session.error.value)
    }

    @Test
    fun `whoever only watches a thread also goes on after such an end`() = run {
        computer.write("a", "said")
        phone.online()
        val seen = java.util.concurrent.atomic.AtomicReference(ThreadState())
        phone.scope.launch { phone.connection.thread("a").collect { seen.set(it) } }
        phone.until("the thread") { seen.get().live }
        computer.finish("a")
        computer.write("a", "after the end")
        phone.until("the news") { seen.get().live && seen.get().messages.lastOrNull()?.text == "after the end" }
    }

    @Test
    fun `two gaps in the text ask for whole texts, and the next connection for its parts again`() = run {
        open(listOf(row(1)), null) { page(emptyList()) }
        assertTrue(asks().last().wantsDeltas())
        repeat(2) { at ->
            val before = asks().size
            computer.skipText("a")
            phone.until("read again after gap $at") { asks().size == before + 1 && session.state.value.live }
            assertEquals("after gap ${at + 1}", at == 0, asks().last().wantsDeltas())
        }
        computer.write("a", "in one piece")
        phone.until("updates without parts") { session.state.value.messages.last().text == "in one piece" }

        val before = asks().size
        computer.stop()
        phone.until("no connection") { phone.connection.link.value != Link.Online }
        computer.away = false
        phone.until("the next connection") { asks().size > before && session.state.value.live }
        assertTrue("its text comes by its parts again", asks().last().wantsDeltas())
    }
}

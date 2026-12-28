package dev.mako.vita.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Time = "2026-06-20T00:00:00.000Z"

private fun json(text: String): JsonObject = WireJson.parseToJsonElement(text).obj()!!

private fun message(id: String, text: String, streaming: Boolean = false) =
    """{"id":"$id","threadId":"t","runId":"r","nodeId":null,"role":"assistant","text":"$text","streaming":$streaming,"attachments":[],"createdBy":"agent","createdAt":"$Time","updatedAt":"$Time"}"""

private fun row(id: String, ordinal: Int, text: String, streaming: Boolean = false) =
    """{"position":$ordinal,"visibility":"local","sourceThreadId":"t","sourceItemId":"$id","item":{"id":"$id","type":"assistant_message","threadId":"t","runId":"r","ordinal":$ordinal,
       "status":"${if (streaming) "running" else "completed"}","updatedAt":"$Time","messageId":"m-$id","text":"$text","streaming":$streaming}}"""

private fun snapshot(sequence: Int, cursor: String? = null, title: String = "Plan", rows: List<String> = emptyList(), messages: List<String> = emptyList(), hash: String? = null) = json(
    """{"kind":"snapshot","snapshotSequence":$sequence,"historyCursor":${cursor?.let { "\"$it\"" }},"hasMoreHistory":${cursor != null},"turnItemsOmitLocalVisible":true,
       ${if (hash == null) "" else "\"snapshotHash\":\"$hash\","}
       "projection":{"thread":{"id":"t","title":"$title"},"messages":[${messages.joinToString()}],"turnItems":[],"visibleTurnItems":[${rows.joinToString()}]}}""",
)

private fun retitled(sequence: Int, title: String) =
    json("""{"kind":"event","sequence":$sequence,"event":{"type":"thread.metadata-updated","payload":{"id":"t","title":"$title"}}}""")

private fun page(sequence: Int, rows: List<String>, next: String? = null, messages: List<String> = emptyList()) =
    json("""{"snapshotSequence":$sequence,"items":[${rows.joinToString()}],"messages":[${messages.joinToString()}],"nextCursor":${next?.let { "\"$it\"" }},"hasMoreHistory":${next != null}}""")

private fun failure(reason: String) = RpcException("peerLinks.subscribeThread", "PeerLinkThreadReadError", "", json("""{"_tag":"PeerLinkThreadReadError","reason":"$reason","label":null}"""))

private val LinkedThreadView.title get() = state?.thread?.get("title").str()
private val LinkedThreadView.rowIds get() = state?.rows?.map { it.sourceItemId }

@OptIn(ExperimentalCoroutinesApi::class)
class LinkedThreadTest {
    private class Ask(val deltas: Boolean, val matches: String?, val items: Channel<JsonObject> = Channel(Channel.UNLIMITED)) {
        val closed = CompletableDeferred<Unit>()
    }

    private class Fake(val pages: (String) -> JsonObject = { error("unused") }) : LinkedThreadSource {
        val asks = ArrayList<Ask>()
        val cursors = ArrayList<String>()

        override fun items(acceptTextDeltas: Boolean, ifSnapshotMatches: String?): Flow<JsonObject> = flow {
            val ask = Ask(acceptTextDeltas, ifSnapshotMatches).also { asks += it }
            try {
                ask.items.consumeAsFlow().collect { emit(it) }
            } finally {
                ask.closed.complete(Unit)
            }
        }

        override suspend fun historyPage(cursor: String): JsonObject {
            cursors += cursor
            return pages(cursor)
        }
    }

    private class Watch(val follower: LinkedThreadFollower) {
        val views = ArrayList<LinkedThreadView>()
        var error: Throwable? = null
        val last get() = views.last()
    }

    private fun TestScope.watch(source: Fake, previous: LinkedThreadView? = null) = Watch(LinkedThreadFollower(source, previous)).also { watch ->
        backgroundScope.launch {
            try {
                watch.follower.views.collect { watch.views += it }
            } catch (error: RpcException) {
                watch.error = error
            }
        }
        runCurrent()
    }

    private fun TestScope.send(ask: Ask, vararg items: JsonObject) {
        items.forEach { ask.items.trySend(it) }
        runCurrent()
    }

    @Test
    fun `keeps what it read while the machine is out of reach, and asks it again`() = runTest {
        val source = Fake()
        val watch = watch(source)
        send(source.asks[0], snapshot(1), retitled(2, "Renamed"))
        assertEquals(listOf("Plan", "Renamed"), watch.views.map { it.title })
        source.asks[0].items.close(failure("unreachable"))
        runCurrent()
        assertEquals("Renamed", watch.last.title)
        assertTrue(linkedFailure(watch.last.error!!, "Mac", "Box").retryable)
        advanceTimeBy(LINKED_RETRY_MS - 1)
        assertEquals(1, source.asks.size)
        advanceTimeBy(2)
        send(source.asks[1], snapshot(5))
        assertEquals("Plan" to 5L, watch.last.title to watch.last.state!!.sequence)
        assertNull(watch.last.error)
        // A link that expired cannot come back by waiting.
        source.asks[1].items.close(failure("expired"))
        runCurrent()
        assertEquals("The link from Mac to Box expired", linkedFailure(watch.error!!, "Mac", "Box").title)
        assertEquals(2, source.asks.size)
    }

    @Test
    fun `loads the turns before a snapshot once per request`() = runTest {
        val source = Fake { page(1, listOf(row("a", 1, "Earlier"))) }
        val watch = watch(source)
        send(source.asks[0], snapshot(1, "c1", rows = listOf(row("b", 2, "Later"))))
        watch.follower.loadEarlier()
        watch.follower.loadEarlier()
        runCurrent()
        assertEquals(listOf("a", "b"), watch.last.rowIds)
        assertEquals(false to null, watch.last.loading to watch.last.state!!.historyCursor)
        watch.follower.loadEarlier()
        runCurrent()
        assertEquals(listOf("c1"), source.cursors)
    }

    @Test
    fun `says when a page could not be read, and tries it again`() = runTest {
        var broken = true
        val source = Fake { if (broken) throw failure("unreachable") else page(1, listOf(row("a", 1, "Earlier"))) }
        val watch = watch(source)
        send(source.asks[0], snapshot(1, "c1", rows = listOf(row("b", 2, "Later"))))
        watch.follower.loadEarlier()
        runCurrent()
        assertEquals(true to false, watch.last.historyFailed to watch.last.loading)
        broken = false
        watch.follower.loadEarlier()
        runCurrent()
        assertEquals(false to listOf("a", "b"), watch.last.historyFailed to watch.last.rowIds)
    }

    @Test
    fun `keeps earlier turns across a snapshot of the same moment`() = runTest {
        val source = Fake { page(1, emptyList(), messages = listOf(message("old", "Earlier reply"))) }
        val watch = watch(source)
        send(source.asks[0], snapshot(1, "c1"))
        watch.follower.loadEarlier()
        runCurrent()
        assertTrue(watch.last.state!!.messages.any { it.id == "old" })
        send(source.asks[0], snapshot(1, "c1"))
        assertTrue(watch.last.state!!.messages.any { it.id == "old" })
        assertNull(watch.last.state!!.historyCursor)
    }

    @Test
    fun `a machine restored from a backup brings back no turn it lost, also at the same number`() = runTest {
        val source = Fake { page(4, listOf(row("a", 1, "First"))) }
        val watch = watch(source)
        send(source.asks[0], snapshot(4, "c1", rows = listOf(row("b", 2, "Kept"), row("lost", 3, "Lost"))))
        watch.follower.loadEarlier()
        runCurrent()
        assertEquals(listOf("a", "b", "lost"), watch.last.rowIds)
        source.asks[0].items.close(SocketClosedException("closed"))
        advanceTimeBy(100)
        send(source.asks[1], snapshot(4, "c1", rows = listOf(row("b", 2, "Kept"), row("new", 3, "New"))))
        assertTrue("${watch.last.rowIds}", "lost" !in watch.last.rowIds!! && "new" in watch.last.rowIds!!)
    }

    @Test
    fun `reads back to where it was after the thread moved on`() = runTest {
        val source = Fake { cursor ->
            if (cursor == "n1") page(9, listOf(row("b", 2, "Middle")), "n2") else page(9, listOf(row("a", 1, "First")))
        }
        val before = LinkedThreadView(
            threadStateOf(snapshot(1, rows = listOf(row("a", 1, "First"), row("b", 2, "Middle")))),
            history = LinkedThreadView.History(1, "c1", null, null),
        )
        val watch = watch(source, before)
        assertEquals(listOf("a", "b"), watch.last.rowIds)
        send(source.asks[0], snapshot(9, "n1", rows = listOf(row("c", 3, "Last"))))
        assertEquals(listOf("n1", "n2"), source.cursors)
        assertEquals(listOf("a", "b", "c"), watch.last.rowIds)
        assertEquals(false, watch.last.loading)
    }

    @Test
    fun `asks for a snapshot it still has by name`() = runTest {
        val source = Fake()
        val watch = watch(source)
        send(source.asks[0], snapshot(1, hash = "abc"))
        source.asks[0].items.close(SocketClosedException("gone"))
        advanceTimeBy(100)
        assertEquals("abc", source.asks[1].matches)
        send(source.asks[1], json("""{"kind":"synchronized"}"""), retitled(2, "Next"))
        assertEquals("Next", watch.last.title)
    }

    @Test
    fun `streaming into a long history leaves earlier snapshots and neighboring messages intact`() {
        val rows = List(132) { row("i$it", it + 1, "Text $it", it == 95) }
        val messages = List(132) { message("m-i$it", "Text $it", it == 95) }
        val first = threadStateOf(snapshot(10, rows = rows, messages = messages))
        fun append(before: ThreadState, step: Int) = before.reduce(json(
            """{"kind":"text-delta","sequence":${10 + step},"target":"message","id":"m-i95","mirrorItemId":"i95",
               "offset":${6 + step},"chunk":"!","done":${step == 12},"occurredAt":"2026-06-20T00:00:02.321Z"}""",
        ))
        val second = append(first, 1)
        val last = (2..12).fold(second, ::append)
        assertEquals("Text 95", first.messages[95].text)
        assertEquals("Text 95!", second.rows[95].item.text)
        assertEquals("Text 95" + "!".repeat(12), last.messages[95].text)
        assertSame(last.messages[95].text, last.items[95].text)
        assertSame(last.items[95], last.rows[95].item)
        assertEquals(java.time.Instant.parse("2026-06-20T00:00:02.321Z").toEpochMilli(), last.items[95].updatedAt)
        assertEquals(false, last.messages[95].streaming)
        assertEquals(first.rows.filterIndexed { i, _ -> i != 95 }, last.rows.filterIndexed { i, _ -> i != 95 })
    }

    @Test
    fun `reads again when streamed text doesn't line up, and then without deltas`() = runTest {
        fun text(sequence: Int, text: String) = snapshot(sequence, rows = listOf(row("i", 1, text, true)), messages = listOf(message("m-i", text, true)))
        fun delta(sequence: Int, offset: Int, chunk: String) =
            json("""{"kind":"text-delta","sequence":$sequence,"target":"message","id":"m-i","mirrorItemId":"i","offset":$offset,"chunk":"$chunk","occurredAt":"$Time"}""")
        val source = Fake()
        val watch = watch(source)
        fun shown() = watch.last.state!!.rows[0].item.text
        send(source.asks[0], text(10, "Hel"), delta(11, 3, "lo"))
        assertEquals("Hello", shown())
        assertSame(watch.last.state!!.messages.single().text, shown())
        send(source.asks[0], delta(12, 99, "BAD"), retitled(13, "Stale"))
        advanceTimeBy(1)
        assertTrue(source.asks[0].closed.isCompleted)
        send(source.asks[1], text(15, "Hello again"))
        assertEquals("Hello again" to "Plan", shown() to watch.last.title)
        send(source.asks[1], delta(16, 99, "BAD"))
        advanceTimeBy(1)
        assertEquals(listOf(true, true, false), source.asks.map { it.deltas })
        send(source.asks[2], text(17, "Still going"), delta(18, 99, "BAD"))
        val since = currentTime
        advanceTimeBy(249)
        assertEquals(3, source.asks.size)
        advanceTimeBy(2)
        assertEquals(4, source.asks.size)
        assertTrue(currentTime > since)
    }

    @Test
    fun `its own connection wins over a link`() {
        assertEquals(LinkedOpen.Direct, linkedThreadOpen("a", "a", null, false))
        assertEquals(LinkedOpen.Direct, linkedThreadOpen("a", "b", true, true))
        assertEquals(LinkedOpen.Linked, linkedThreadOpen("a", "b", false, true))
        assertEquals(LinkedOpen.Direct, linkedThreadOpen("a", "b", false, false))
        assertEquals(LinkedOpen.Unavailable, linkedThreadOpen("a", "b", null, false))
    }

    @Test
    fun `pairs through the linking machine where it can`() = runTest {
        val lan = "http://192.168.1.20:3773"
        val tailnet = "https://vm.tail.ts.net"
        fun answer(type: String, urls: String = "\"$lan\",\"$tailnet\"") = json("""{"type":"$type","environmentId":"vm","label":"VM","urls":[$urls],"credential":"ONE-TIME"}""")
        val spent = ArrayList<Pair<String, String>>()
        suspend fun connect(pairing: JsonObject?, reachable: List<String>, paired: Boolean = true): LinkedPairing {
            spent.clear()
            return pairThroughLink("saved name", pairing, vpn = false, { urls -> urls.firstOrNull { it in reachable } }) { host, code -> spent += host to code; paired }
        }
        assertEquals(LinkedPairing.Connected, connect(answer("credential"), listOf(tailnet)))
        assertEquals(listOf(tailnet to "ONE-TIME"), spent)
        assertEquals(LinkedPairing.Unreachable("VM"), connect(answer("credential"), emptyList()))
        assertTrue(spent.isEmpty())
        assertEquals(LinkedPairing.Manual("VM", tailnet), connect(answer("unsupported"), listOf(tailnet)))
        assertEquals(LinkedPairing.Manual("VM", lan), connect(answer("unsupported"), emptyList()))
        assertEquals(LinkedPairing.Manual("VM", null), connect(answer("unsupported", ""), emptyList()))
        assertEquals(LinkedPairing.Manual("saved name", null), connect(null, listOf(lan)))
        assertEquals(LinkedPairing.Manual("VM", tailnet), connect(answer("credential"), listOf(tailnet), paired = false))
    }

    @Test
    fun `a code from the linking machine goes only where nobody else can read it or answer`() = runTest {
        val lan = "http://192.168.1.20:3773"
        val far = "http://203.0.113.9:3773"
        val secure = "https://vm.example.com"
        val overlay = "http://100.101.102.103:3773"
        val spent = ArrayList<Pair<String, String>>()
        val named = "http://vm.tail1.ts.net:3773"
        suspend fun connect(urls: List<String>, reachable: List<String> = urls, vpn: Boolean = true): LinkedPairing {
            spent.clear()
            val pairing = json("""{"type":"credential","label":"VM","urls":[${urls.joinToString(",") { "\"$it\"" }}],"credential":"ONE-TIME"}""")
            return pairThroughLink("saved name", pairing, vpn, { asked -> asked.firstOrNull { it in reachable } }) { host, code -> spent += host to code; true }
        }
        // Whoever answers at a plain address only says which machine it is, and would keep the code.
        assertEquals(LinkedPairing.Manual("VM", lan), connect(listOf(lan)))
        assertTrue("$spent", spent.isEmpty())
        assertEquals(LinkedPairing.Manual("VM", far), connect(listOf(far)))
        assertTrue("$spent", spent.isEmpty())
        assertEquals(LinkedPairing.Connected, connect(listOf(lan, secure)))
        assertEquals("the encrypted address gets the code, though the plain one was named first", listOf(secure to "ONE-TIME"), spent)
        assertEquals(LinkedPairing.Connected, connect(listOf(lan, overlay)))
        assertEquals("one touch inside the tailnet", listOf(overlay to "ONE-TIME"), spent)
        // With the VPN off, whatever network the phone is in answers for a tailnet's names and addresses.
        for (plain in listOf(overlay, named)) {
            assertEquals(LinkedPairing.Manual("VM", plain), connect(listOf(plain), vpn = false))
            assertTrue("$spent", spent.isEmpty())
        }
        assertEquals(LinkedPairing.Connected, connect(listOf(named)))
        assertEquals(LinkedPairing.Connected, connect(listOf(overlay, secure), vpn = false))
        assertEquals("encrypted needs no VPN", listOf(secure to "ONE-TIME"), spent)
        assertEquals("the page for a code opens at an address that answers", LinkedPairing.Manual("VM", lan), connect(listOf(lan, secure), reachable = listOf(lan)))
        assertTrue("$spent", spent.isEmpty())
        assertEquals(LinkedPairing.Unreachable("VM"), connect(listOf(lan, secure), reachable = emptyList()))
    }
}

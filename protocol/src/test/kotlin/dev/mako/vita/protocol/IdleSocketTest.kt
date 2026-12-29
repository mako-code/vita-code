package dev.mako.vita.protocol

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A connection nobody uses has to let the phone sleep. The lines are real, and only the time on them is made up. */
@OptIn(ExperimentalCoroutinesApi::class)
class IdleSocketTest {
    private val heard = CopyOnWriteArrayList<String>()

    /** The connection's own clock and waits. It stands still until a test moves it. */
    private val time = TestCoroutineScheduler()

    private fun socket(
        onPing: (WebSocket) -> Unit = { it.send("""{"_tag":"Pong"}""") },
        block: suspend CoroutineScope.(RpcSocket) -> Unit,
    ) {
        val web = MockWebServer()
        web.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                heard += text
                if ("Ping" in text) onPing(webSocket)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build())
        web.start()
        val scope = CoroutineScope(StandardTestDispatcher(time))
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build()
        val rpc = RpcSocket.open(client, Request.Builder().url(web.url("/ws")).build(), scope, clock = { time.currentTime })
        try {
            runBlocking {
                withTimeout(5_000) { rpc.awaitOpen() }
                block(rpc)
            }
        } finally {
            rpc.close()
            scope.cancel()
            web.close()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun pass(ms: Long) {
        time.advanceTimeBy(ms)
        time.runCurrent()
    }

    /** Waits for [count] messages at the server. What is due at this moment is done meanwhile, but no time passes. */
    private suspend fun messages(count: Int): List<String> {
        withTimeout(5_000) {
            while (heard.size < count) {
                time.runCurrent()
                delay(2)
            }
        }
        return heard.toList()
    }

    private fun asked(text: String, method: String) = """"tag":"$method"""" in text

    @Test
    fun `a delayed reply to an earlier request cannot confirm a network change`() = socket(
        // The last response arrives just after the phone asks whether this route still works.
        onPing = { it.send("""{"_tag":"Exit","requestId":"1","exit":{"_tag":"Success","value":"earlier"}}""") },
    ) { rpc ->
        val earlier = async { rpc.call("something.first") }
        messages(1)
        val probe = async(StandardTestDispatcher(time)) { rpc.answers(1_000) }
        messages(2)
        assertEquals("earlier", withTimeout(5_000) { earlier.await() }.str())
        pass(1_001)
        assertFalse("a Pong never came back", probe.await())
    }

    @Test
    fun `a latency measurement and a route check can share a Pong`() {
        var pings = 0
        socket(onPing = { if (++pings == 2) it.send("""{"_tag":"Pong"}""") }) { rpc ->
            val latency = async { rpc.roundTrip(3_000) }
            messages(1)
            val reachable = async { rpc.answers(3_000) }
            assertTrue(reachable.await())
            assertTrue("the route check did not replace the first listener", latency.await() != null)
        }
    }

    @Test
    fun `an idle connection says nothing for five seconds, and then asks once`() = socket { rpc ->
        // Messages stay in order on a line, so whatever had been said before a question would stand before it.
        pass(4_999)
        val first = launch(Dispatchers.Default) { runCatching { rpc.call("something.first") } }
        assertTrue("nothing was said in all that time", asked(messages(1).single(), "something.first"))
        pass(1)
        assertEquals("""{"_tag":"Ping"}""", messages(2)[1])
        pass(4_999)
        val second = launch(Dispatchers.Default) { runCatching { rpc.call("something.second") } }
        messages(3).let { all -> assertTrue("it asked once: $all", all.size == 3 && asked(all[2], "something.second")) }
        assertTrue("it is still open", !rpc.closed.isCompleted)
        first.cancelAndJoin()
        second.cancelAndJoin()
    }

    @Test
    fun `one that is left waits quietly for the last answer`() = socket { rpc ->
        val asking = launch(Dispatchers.Default) { runCatching { rpc.call("something.slow") } }
        assertTrue(asked(messages(1).single(), "something.slow"))
        rpc.retire()
        pass(4_000)
        val marker = launch(Dispatchers.Default) { runCatching { rpc.call("something.marker") } }
        messages(2).let { all -> assertTrue("only the question itself: $all", all.size == 2 && asked(all[1], "something.marker")) }
        assertTrue("it stays open for the answer", !rpc.closed.isCompleted)
        marker.cancelAndJoin()
        assertTrue("the first question is still open", !rpc.closed.isCompleted)
        asking.cancelAndJoin()
        assertTrue("and goes once nobody waits any more", rpc.closed.isCompleted)
    }

    @Test
    fun `retiring a socket with no outstanding requests closes it without a timer`() = socket { rpc ->
        rpc.retire()
        assertTrue(rpc.closed.isCompleted)
    }
}

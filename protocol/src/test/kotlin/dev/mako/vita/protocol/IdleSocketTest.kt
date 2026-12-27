package dev.mako.vita.protocol

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A connection nobody uses has to let the phone sleep. */
class IdleSocketTest {
    private val heard = CopyOnWriteArrayList<String>()

    private fun socket(block: suspend (RpcSocket) -> Unit) {
        val web = MockWebServer()
        web.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                heard += text
                if ("Ping" in text) webSocket.send("""{"_tag":"Pong"}""")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build())
        web.start()
        val scope = CoroutineScope(Dispatchers.Default)
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build()
        val rpc = RpcSocket.open(client, Request.Builder().url(web.url("/ws")).build(), scope)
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

    @Test
    fun `an idle connection says nothing for five seconds, and then asks once`() = socket { rpc ->
        delay(4_500)
        assertEquals("messages in four and a half seconds", 0, heard.size)
        delay(1_500)
        assertEquals(listOf("""{"_tag":"Ping"}"""), heard.toList())
        assertTrue("it is still open", !rpc.closed.isCompleted)
    }

    @Test
    fun `one that is left waits quietly for the last answer`() = socket { rpc ->
        val scope = CoroutineScope(Dispatchers.Default)
        val asking = scope.launch { runCatching { rpc.call("something.slow") } }
        delay(200)
        rpc.retire()
        delay(800)
        assertEquals("only the question itself", 1, heard.size)
        assertTrue("it stays open for the answer", !rpc.closed.isCompleted)
        asking.cancel()
    }
}

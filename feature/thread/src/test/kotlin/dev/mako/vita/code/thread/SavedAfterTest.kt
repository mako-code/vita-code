package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadSession
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Files that take longer to load than somebody stays in the chat. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedAfterTest {
    @Test fun `what was to be saved or added arrives after the chat was left`() {
        val stage = ThreadStage()
        val arrived = CountDownLatch(1)
        val door = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            while (!door.isClosed) {
                val line = runCatching { door.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    line.use {
                        val asks = it.getInputStream().bufferedReader()
                        while (!asks.readLine().isNullOrEmpty()) Unit
                        arrived.await()
                        it.getOutputStream().run { write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello".toByteArray()); flush() }
                    }
                }
            }
        }
        try {
            stage.show(Script.shell(), Script.working().state())
            val page = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val host = ThreadHost(ThreadSession(stage.host.connection, "t", ThreadCache.of(stage.graph.context)), stage.graph, stage, page, stage.root)
            fun file(name: String) = MediaTarget(name, "text/plain", url = "http://127.0.0.1:${door.localPort}/$name")
            host.save(file("log.txt"))
            host.addToChat(file("notes.txt"))
            stage.turn(300)
            page.cancel()
            stage.turn(200)
            assertEquals(emptyList<String>(), stage.toasts)
            arrived.countDown()
            val end = System.currentTimeMillis() + 8_000
            while (stage.toasts.size < 2 && System.currentTimeMillis() < end) stage.turn(50)
            assertTrue("${stage.toasts}", stage.toasts.any { it.startsWith("Saved to") })
            assertTrue("${stage.toasts}", "Added to your message" in stage.toasts)
            assertEquals(listOf("notes.txt"), stage.graph.drafts.open(Drafts.thread(host.environmentId, "t")).files.map { it.name })
        } finally {
            door.close()
            stage.end()
        }
    }
}

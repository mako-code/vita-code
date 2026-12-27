package dev.mako.vita.code.data

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A phone that sleeps for an hour comes back to lines that nobody answers on, and that nobody has closed either. */
class FreshLinesTest {
    private val computer = MockWebServer()
    private val cable = Cable()
    @Volatile private var now = 0L

    /** Leads to the computer. What is forgotten by the network stays open at both ends, and nothing gets through any more. */
    private inner class Cable {
        private inner class Line(val phone: Socket, val there: Socket) { @Volatile var forgotten = false }
        private val door = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val lines = CopyOnWriteArrayList<Line>()
        val port get() = door.localPort
        val count get() = lines.size

        fun open() = thread(isDaemon = true) {
            while (!door.isClosed) {
                val phone = try { door.accept() } catch (_: IOException) { return@thread }
                val line = Line(phone, Socket().apply { connect(InetSocketAddress(InetAddress.getLoopbackAddress(), computer.port)) })
                lines += line
                carry(line, line.phone, line.there)
                carry(line, line.there, line.phone)
            }
        }

        private fun carry(line: Line, from: Socket, to: Socket) = thread(isDaemon = true) {
            val some = ByteArray(8_192)
            try {
                while (true) {
                    val read = from.getInputStream().read(some)
                    if (read < 0) break
                    if (!line.forgotten) to.getOutputStream().apply { write(some, 0, read); flush() }
                }
            } catch (_: IOException) {
                // Closed at one end.
            }
        }

        fun forget() = lines.forEach { it.forgotten = true }
        fun close() { door.close(); lines.forEach { it.phone.close(); it.there.close() } }
    }

    @Before fun start() { computer.start(); repeat(9) { computer.enqueue(MockResponse(body = "here")) }; cable.open() }
    @After fun end() { cable.close(); computer.close() }

    private fun phone(fresh: Boolean): OkHttpClient {
        val lines = ConnectionPool()
        return OkHttpClient.Builder().readTimeout(1_500, TimeUnit.MILLISECONDS).connectionPool(lines).apply { if (fresh) addInterceptor(FreshLines(lines) { now }) }.build()
    }

    private fun OkHttpClient.ask(): String = newCall(Request.Builder().url("http://127.0.0.1:${cable.port}/").build()).execute().use { it.body.string() }

    @Test
    fun `after a sleep the first question already gets its answer`() {
        val phone = phone(fresh = true)
        assertEquals("here", phone.ask())
        now += 5_000
        assertEquals("here", phone.ask())
        assertEquals("while it is awake one line is enough", 1, cable.count)
        cable.forget()
        now += 3_600_000
        val asked = System.nanoTime()
        assertEquals("here", phone.ask())
        assertTrue("and at once", System.nanoTime() - asked < 1_000_000_000)
        assertEquals(2, cable.count)
    }

    @Test
    fun `without that it waits in vain until its time is up`() {
        val phone = phone(fresh = false)
        assertEquals("here", phone.ask())
        cable.forget()
        assertThrows(SocketTimeoutException::class.java) { phone.ask() }
    }
}

package dev.mako.vita.code.thread

import android.app.Application
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A transfer that ends early leaves nothing behind, however large it was going to be. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HalfFileTest {
    /** Promises a hundred bytes and sends four. With [stalls] the line stays open after them. */
    private fun halfAFile(stalls: Boolean, use: (ThreadStage, MediaTarget) -> Unit) {
        val stage = ThreadStage()
        val done = CountDownLatch(1)
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { line ->
                    val asked = line.getInputStream().bufferedReader()
                    while (!asked.readLine().isNullOrEmpty()) Unit
                    line.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nhalf".toByteArray())
                        flush()
                    }
                    if (stalls) done.await(60, TimeUnit.SECONDS)
                }
            }
        }
        try {
            use(stage, MediaTarget("film.mp4", "video/mp4", url = "http://127.0.0.1:${server.localPort}/film.mp4"))
        } finally {
            done.countDown()
            server.close()
            stage.end()
        }
    }

    private fun ThreadStage.kept(): List<File> = File(graph.context.cacheDir, "thread-files").listFiles().orEmpty().toList()

    @Test fun `a line that breaks leaves no half file`() = halfAFile(stalls = false) { stage, target ->
        assertThrows(IOException::class.java) { runBlocking { stage.graph.fetch(target) } }
        assertEquals(emptyList<File>(), stage.kept())
    }

    @Test fun `leaving ends a stalled transfer at once and removes what came`() = halfAFile(stalls = true) { stage, target ->
        runBlocking {
            val job = launch(Dispatchers.Default) { stage.graph.fetch(target) }
            withTimeout(10_000) { while (stage.kept().none { File(it, "film.mp4").length() == 4L }) delay(10) }
            job.cancel()
            // Without closing the line, the read would hold on until its own limit of 30 seconds.
            withTimeout(5_000) { job.join() }
        }
        assertEquals(emptyList<File>(), stage.kept())
    }
}

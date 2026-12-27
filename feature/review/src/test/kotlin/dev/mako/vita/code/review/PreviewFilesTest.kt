package dev.mako.vita.code.review

import dev.mako.vita.code.review.file.TooLargeException
import dev.mako.vita.code.review.file.download
import dev.mako.vita.code.review.file.downloadTo
import dev.mako.vita.code.review.file.withPreviewFile
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `known and unknown lengths stop before writing beyond the preview limit`() {
        val http = OkHttpClient()
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body("123456").build())
            server.enqueue(MockResponse.Builder().chunkedBody("123456", 2).build())
            server.enqueue(MockResponse.Builder().chunkedBody("12345", 2).build())
            server.start()
            val target = File(folder.root, "copy")
            val url = server.url("/archive").toString()
            for (known in listOf(true, false)) {
                val error = assertThrows(TooLargeException::class.java) {
                    runBlocking { downloadTo(http, url, target, limit = 5) }
                }
                assertEquals(known, error.exact)
                assertEquals(6L, error.bytes)
                assertTrue(target.length() <= 5)
            }
            runBlocking { downloadTo(http, url, target, limit = 5) }
            assertEquals("12345", target.readText())
        }
    }

    @Test fun `cancellation clears a partial preview and the next open cleans up a dead process`() = runBlocking {
        val old = File(folder.newFolder("review-files"), "1234.zip").apply { writeText("old") }
        val original = folder.newFile("1234.zip")
        val created = CompletableDeferred<File>()
        val first = launch {
            withPreviewFile(folder.root, "zip") { file ->
                file.writeText("one")
                created.complete(file)
                awaitCancellation()
            }
        }
        val partial = created.await()
        assertFalse(old.exists())
        withPreviewFile(folder.root, "zip") { second ->
            assertTrue(second != partial && second.exists())
            assertEquals("one", partial.readText())
            first.cancelAndJoin()
            assertFalse(partial.exists())
            assertTrue(second.exists())
        }
        assertTrue(original.exists())
        assertTrue(old.parentFile!!.listFiles()!!.isEmpty())
    }

    @Test fun `closing the viewer cancels the HTTP call even after the response body has started`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            for (disk in listOf(true, false)) {
                val started = CompletableDeferred<Unit>()
                val stopped = CountDownLatch(1)
                val http = OkHttpClient.Builder().eventListener(object : EventListener() {
                    override fun canceled(call: Call) = stopped.countDown()
                }).build()
                server.enqueue(MockResponse.Builder().body("a".repeat(256 * 1024)).build())
                val url = server.url("/download").toString()
                val progress: (Long, Long) -> Unit = { _, _ ->
                    // Keep the worker in the middle of the body while the reading page goes away.
                    started.complete(Unit)
                    stopped.await(5, TimeUnit.SECONDS)
                }
                val job = launch {
                    if (disk) downloadTo(http, url, folder.newFile(), onProgress = progress)
                    else download(http, url, 512 * 1024, onProgress = progress)
                }
                started.await()
                job.cancel()
                assertTrue("closing the page must stop the network call", stopped.await(2, TimeUnit.SECONDS))
                job.join()
            }
        }
    }
}

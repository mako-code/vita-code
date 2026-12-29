package dev.mako.vita.code.review

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.mako.vita.code.review.file.ZipView
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-420dpi")
class PrivatePreviewTest {
    @Before fun frames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    private fun archive(name: String, data: ByteArray = byteArrayOf(1)) = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
        }
    }.toByteArray()

    private fun OnePage.files() = app.cacheDir.resolve("review-files").walk().filter { it.isFile }.toList()

    @Test fun `two computers can preview the same path without replacing each other’s copy`() {
        MockWebServer().use { server ->
            val one = archive("first.txt")
            val two = archive("second.txt")
            for (file in listOf(one, two)) server.enqueue(MockResponse.Builder().body(Buffer().write(file)).build())
            server.start()
            OnePage().use { page ->
                var first by mutableStateOf(true)
                var second by mutableStateOf(false)
                page.show {
                    Column(Modifier.fillMaxSize()) {
                        if (first) Box(Modifier.weight(1f)) {
                            ZipView("files.zip", { server.url("/one").toString() }, null, "files.zip", null, null, null) {}
                        }
                        if (second) Box(Modifier.weight(1f)) {
                            ZipView("files.zip", { server.url("/two").toString() }, null, "files.zip", null, null, null) {}
                        }
                    }
                }
                page.until { "first.txt" in page.words() }
                assertTrue("first.txt" in page.words())
                second = true
                page.until { "second.txt" in page.words() }
                assertTrue("second.txt" in page.words())
                assertEquals(2, page.files().size)
                assertTrue(page.files().any { it.readBytes().contentEquals(one) })
                first = false
                page.until { page.files().size == 1 }
                assertTrue(page.files().single().readBytes().contentEquals(two))
                second = false
                page.until { page.files().isEmpty() }
                assertTrue(page.files().isEmpty())
            }
        }
    }

    // Robolectric cannot open Android's native PDF decoder. Only replace the decoder.
    @Config(shadows = [LongDocument::class, LongDocument.Sheet::class])
    @Test fun `an extracted document goes away on Back while the original local archive remains untouched`() {
        OnePage().use { page ->
            val source = File(page.app.cacheDir, "local.zip")
            val document = "archived notes".toByteArray()
            val bytes = archive("notes.pdf", document)
            source.writeBytes(bytes)
            lateinit var back: OnBackPressedDispatcher
            page.show {
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                ZipView("z", { error("local") }, source, source.name, null, null, null) {}
            }
            val allFiles = say(R.string.review_zip_all_files)
            val firstPage = say(R.string.review_page_of, "1", "2")
            fun openAndClose(close: () -> Unit) {
                page.until { "notes.pdf" in page.words() }
                page.tap("notes.pdf")
                // A temporary file can appear before the copy finishes or the viewer opens.
                page.until { firstPage in page.words() }
                assertTrue(page.words().toString(), firstPage in page.words())
                assertArrayEquals(document, page.files().single().readBytes())
                close()
                page.until { allFiles !in page.words() && page.files().isEmpty() }
                assertTrue(page.words().toString(), allFiles !in page.words() && "notes.pdf" in page.words())
                assertTrue("a file from inside the archive was retained", page.files().isEmpty())
                assertArrayEquals(bytes, source.readBytes())
            }
            openAndClose { back.onBackPressed() }
            openAndClose { page.tap(allFiles) }
        }
    }

    @Test fun `a failed archive preview leaves no incomplete file behind`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().body("incomplete").build())
            server.start()
            OnePage().use { page ->
                page.show { ZipView("z", { server.url("/file").toString() }, null, "test.zip", null, null, null) {} }
                val damaged = say(R.string.review_zip_damaged)
                page.until { damaged in page.words() }
                assertTrue(damaged in page.words())
                assertTrue("download survived a rejected preview", page.files().isEmpty())
            }
        }
    }

    @Test fun `an explicit attachment from a remote ZIP finishes after Back and then frees the ZIP`() {
        MockWebServer().use { server ->
            val content = "A trip through the archive".repeat(1024).toByteArray()
            server.enqueue(MockResponse.Builder().body(Buffer().write(archive("orders.txt", content))).build())
            server.start()
            OnePage().use { page ->
                val key = "thread:a/t"
                val drafts = page.graph.drafts
                var open by mutableStateOf(true)
                page.show {
                    if (open) ZipView("z", { server.url("/archive").toString() }, null, "store.zip", null, 2_000_000, drafts.open(key)) {}
                }
                page.until { "orders.txt" in page.words() }
                page.tap("orders.txt")
                page.until { say(R.string.review_add_to_message) in page.words() }
                page.tap(say(R.string.review_add_to_message))
                open = false
                page.until { page.toasts.isNotEmpty() && page.files().isEmpty() }
                assertEquals(listOf(say(R.string.review_added)), page.toasts)
                val attached = drafts.open(key).files.single()
                assertEquals("orders.txt", attached.name)
                assertTrue(drafts.files.of(attached).readBytes().contentEquals(content))
                assertTrue(page.files().isEmpty())
            }
        }
    }
}

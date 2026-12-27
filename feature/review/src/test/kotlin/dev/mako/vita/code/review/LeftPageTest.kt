package dev.mako.vita.code.review

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.review.file.FileReach
import dev.mako.vita.code.review.file.ZipView
import dev.mako.vita.code.review.file.rememberFileReach
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.SoftwareDpopKey
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whoever asked for a file and goes back to write still gets it, or hears why not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LeftPageTest {
    @get:Rule
    val folder = TemporaryFolder()

    // One test, since the effects of a page only run in the first test of a class.
    @Test
    fun `a file still arrives after its page was left, or it is said why not`() {
        arrives()
        said()
    }

    private fun arrives() = OnePage().use { page ->
        val size = 30_000_000
        val zip = File(folder.root, "a.zip").also { target ->
            ZipOutputStream(target.outputStream()).use { out -> out.putNextEntry(ZipEntry("video.log")); out.write(ByteArray(size)); out.closeEntry() }
        }
        val drafts = page.graph.drafts
        var open by mutableStateOf(true)
        page.show { if (open) ZipView("a", { error("it is on this phone") }, zip, "a.zip", zip.length(), 50_000_000, drafts.open("thread:a/t")) {} }
        page.until { "video.log" in page.words() }
        page.tap("video.log")
        page.frames()
        page.tap(say(R.string.review_add_to_message))
        open = false
        drafts.release("thread:a/t")
        page.until { page.toasts.isNotEmpty() }
        assertEquals(listOf(say(R.string.review_added)), page.toasts)
        // The message was sent in the meantime, so the file waits in the next one.
        assertEquals(listOf("video.log" to size.toLong()), drafts.open("thread:a/t").files.map { it.name to it.sizeBytes })
    }

    private fun said() = OnePage().use { page ->
        online(page, "a")
        var open by mutableStateOf(true)
        lateinit var reach: FileReach
        page.show { if (open) reach = rememberFileReach("a", "/work", "t") }
        open = false
        page.frames()
        reach.save!!("notes.txt")
        reach.share!!("notes.txt")
        page.until { page.toasts.size == 2 }
        assertEquals("the stand-in answers nothing", List(2) { say(R.string.review_connection_lost) }, page.toasts)
    }

    /** A computer that counts as connected and has nothing behind it. */
    private fun online(page: OnePage, id: String) {
        val all = page.graph.environments
        fun part(name: String) = all.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(all)
        val yes: () -> Boolean = { true }
        val saved: () -> Unit = {}
        val machine = EnvironmentConnection::class.java.declaredConstructors.first { it.parameterCount == 10 }.apply { isAccessible = true }
            .newInstance(SavedEnvironment(id, id), OkHttpClient(), OkHttpClient(), SoftwareDpopKey.generate(), ClientIdentity("Test", "1", false), page.graph.connect, yes, part("cache"), page.graph.scope, saved) as EnvironmentConnection
        @Suppress("UNCHECKED_CAST")
        (machine.javaClass.getDeclaredField("_link").apply { isAccessible = true }.get(machine) as MutableStateFlow<Link>).value = Link.Online
        @Suppress("UNCHECKED_CAST")
        (part("_connections") as MutableStateFlow<List<EnvironmentConnection>?>).value = listOf(machine)
    }
}

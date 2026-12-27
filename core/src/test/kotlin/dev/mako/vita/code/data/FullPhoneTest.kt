package dev.mako.vita.code.data

import android.app.Application
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A phone without any room takes no new file. The app goes on without it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FullPhoneTest {
    /** What reached the app's scope, which has no handler: any of it would have ended the app. */
    private val ended = CopyOnWriteArrayList<Throwable>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> ended += error })
    private val folder = Files.createTempDirectory("full").toFile()

    @After
    fun end() {
        scope.cancel()
        folder.setWritable(true)
        folder.deleteRecursively()
    }

    @Test
    fun `a setting that a full phone does not take is saved once there is room`() = runBlocking {
        val file = File(folder, "prefs.json")
        val name = pref("name", "none")
        val other = pref("other", "none")
        val prefs = Prefs(file, scope)
        folder.setWritable(false)
        prefs[name] = "Mine"
        delay(900)
        assertEquals(emptyList<Throwable>(), ended)
        assertEquals("Mine", prefs[name])
        folder.setWritable(true)
        assertNotNull("not saved", withTimeoutOrNull(10_000) { while (Prefs(file, scope)[name] != "Mine") delay(50) })
        prefs[other] = "Too"
        assertNotNull("the next one is not saved", withTimeoutOrNull(10_000) { while (Prefs(file, scope)[other] != "Too") delay(50) })
    }

    @Test
    fun `readings of limits and hosts of pictures are kept in mind without a file`() {
        folder.setWritable(false)
        LimitReadings(File(folder, "limits.json")).save(emptyMap())
        val hosts = PictureHosts(File(folder, "picture-hosts"))
        hosts.show("example.com")
        assertEquals(setOf("example.com"), hosts.shown.value)
        folder.setWritable(true)
        hosts.show("example.org")
        assertEquals(setOf("example.com", "example.org"), PictureHosts(File(folder, "picture-hosts")).shown.value)
    }
}

package dev.mako.vita.code.data

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What stays on the phone when the app fails: enough to find the place, and nothing of the user's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CrashLogTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun frame(name: String, line: Int) = StackTraceElement(name, "f", "F.kt", line)
    private fun noted(error: Throwable, thread: String = "main"): Crash {
        Thread({ CrashLog.note(app, "test ${error.hashCode()}", error) }, thread).apply { start(); join() }
        return CrashLog.read(app).first()
    }

    @Test
    fun `the way down to the app's own code is kept, however deep it lies`() {
        val trace = (1..30).map { frame("java.util.regex.Pattern", it) } + frame("dev.mako.vita.protocol.ProjectGroupsKt", 1) + (1..5).map { frame("android.os.Handler", it) } + (2..9).map { frame(if (it % 2 == 0) "dev.mako.vita.code.home.HomeStore" else "tb4", it) }
        val frames = noted(IllegalStateException("x").apply { stackTrace = trace.toTypedArray() }).frames
        assertEquals(trace.take(12).map { it.toString() }, frames.take(12))
        assertEquals("names of a release build have no package", listOf("dev.mako.vita.protocol.ProjectGroupsKt", "dev.mako.vita.code.home.HomeStore", "tb4", "dev.mako.vita.code.home.HomeStore", "tb4", "dev.mako.vita.code.home.HomeStore"), frames.drop(12).map { it.substringBefore(".f(") })
    }

    @Test
    fun `it says where it was, and names no computer, page or person`() {
        CrashLog.page = { "Thread" }
        try {
            val crash = noted(java.io.IOException("Failed to connect to studio.local/192.168.1.20:3773 for sam@example.com, Bearer abcdefgh12345678, see https://studio.example.com/x"), "OkHttp studio.example.com Writer")
            assertEquals("OkHttp · Thread", crash.place)
            for (secret in listOf("192.168", "studio", "sam@", "abcdefgh")) assertFalse(secret, secret in crash.toString())
        } finally {
            CrashLog.page = null
        }
        assertEquals("DefaultDispatcher-worker-3", noted(IllegalStateException("a"), "DefaultDispatcher-worker-3").place)
        assertEquals("pool", noted(IllegalStateException("b"), "pool https://x.example.com/secret").place)
    }

    @Test
    fun `only an app without room says what it held`() {
        assertNull(noted(IllegalStateException("c")).memory)
        CrashLog.goesOn(app, IllegalStateException())
        val said = CrashLog.memoryIn(RuntimeException(OutOfMemoryError("no room")))!!
        assertTrue(said, Regex("Java \\d+ of \\d+ MB, native \\d+ MB").matches(said))
    }

    @Test
    fun `a report of an earlier version can still be read`() {
        java.io.File(app.filesDir, "crashes.json").writeText("""[{"at":${System.currentTimeMillis()},"version":"0.2.0","message":"OutOfMemoryError: x","frames":["a","b"]}]""")
        assertEquals(listOf("a", "b") to "", CrashLog.read(app).single().let { it.frames to it.place })
    }
}

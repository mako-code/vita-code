package dev.mako.vita.code.data

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A process of tests has several apps, one after the other. Each keeps its own crashes, and none is lost on the way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CrashLogEndTest {
    private val app = RuntimeEnvironment.getApplication()
    private val passedOn = ArrayList<String?>()
    private fun crash(what: String) = Thread { error(what) }.apply { start(); join() }
    private fun kept() = CrashLog.read(app).map { it.message.substringAfter(": ") }

    @Test
    fun `what was installed can be taken back, and installed again`() = withHandler {
        val outer = Thread.getDefaultUncaughtExceptionHandler()
        repeat(2) { run ->
            CrashLog.install(app)
            CrashLog.rescue = { false }; CrashLog.reopen = { false }; CrashLog.page = { "Thread" }
            CrashLog.note(app, "the same", IllegalStateException("noted $run"))
            crash("crash $run")
            assertEquals(listOf("crash $run", "noted $run"), kept().take(2))
            CrashLog.uninstall()
            assertSame(outer, Thread.getDefaultUncaughtExceptionHandler())
            assertNull(CrashLog.rescue); assertNull(CrashLog.reopen); assertNull(CrashLog.page)
        }
        crash("after the end")
        assertEquals(listOf("crash 1", "noted 1", "crash 0", "noted 0"), kept())
        assertEquals(listOf("crash 0", "crash 1", "after the end"), passedOn)
    }

    @Test
    fun `a handler that was set on top stays, and crashes still get through`() = withHandler {
        CrashLog.install(app)
        val own = checkNotNull(Thread.getDefaultUncaughtExceptionHandler())
        val top = Thread.UncaughtExceptionHandler { thread, error -> own.uncaughtException(thread, error) }
        Thread.setDefaultUncaughtExceptionHandler(top)
        CrashLog.uninstall()
        assertSame(top, Thread.getDefaultUncaughtExceptionHandler())
        crash("late")
        assertEquals(emptyList<String>(), kept())
        assertEquals(listOf<String?>("late"), passedOn)
    }

    private fun withHandler(test: () -> Unit) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        CrashLog.uninstall()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> passedOn += error.message }
        try { test() } finally { CrashLog.uninstall(); Thread.setDefaultUncaughtExceptionHandler(before) }
    }
}

package dev.mako.vita.code

import android.content.Intent
import androidx.compose.runtime.Recomposer
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.watch.WatchService
import kotlinx.coroutines.job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The next app in the process starts like the first, also after a test that broke off without ending its phone. Every case
 * looks at what the one before has left and then breaks off itself, so they mean the same in any order.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppEndsTest {
    private class BrokeOff : Exception()

    @Test(expected = BrokeOff::class) fun `one app`() = startsCleanAndBreaksOff()
    @Test(expected = BrokeOff::class) fun `another app`() = startsCleanAndBreaksOff()
    @Test(expected = BrokeOff::class) fun `and one more`() = startsCleanAndBreaksOff()

    private fun startsCleanAndBreaksOff() {
        assertTrue("the last app left a Compose window running", Recomposer.runningRecomposers.value.isEmpty())
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        last?.let { assertTrue("the work of the last app has ended", it.app.scope.coroutineContext.job.isCompleted) }

        val phone = Phone()
        val app = phone.app
        assertTrue("Robolectric takes the app of the tests", app is TestVitaApp)
        assertNotSame(last?.app, app)
        val listeners = process.observerCount
        assertEquals("only this app listens", last?.listeners ?: listeners, listeners)
        assertFalse(WatchService.running || WatchService.stopping)
        assertNull(CrashLog.rescue)
        assertEquals(emptyList<String>(), CrashLog.read(app).map { it.message })

        // Said once per run, and this is a new one.
        CrashLog.note(app, "The same thing", IllegalStateException("noted"))
        Thread { error("a crash") }.apply { start(); join() }
        assertEquals(listOf("IllegalStateException: a crash", "IllegalStateException: noted"), CrashLog.read(app).map { it.message })

        val loader = SingletonImageLoader.get(app)
        assertNotSame("pictures have a loader of this app", last?.loader, loader)

        // Two failures soon after each other are all that an app gets over.
        phone.remakes = true
        repeat(2) { assertTrue("failure ${it + 1}", CrashLog.goesOn(app, IllegalStateException("a page"))); phone.turn(900) }
        assertFalse(CrashLog.goesOn(app, IllegalStateException("a page")))
        assertTrue(MainActivity.shown)

        Robolectric.buildService(WatchService::class.java, Intent()).create().startCommand(0, 1)
        assertTrue(WatchService.running)
        last = Last(app, loader, listeners)
        throw BrokeOff()
    }

    private class Last(val app: VitaApp, val loader: ImageLoader, val listeners: Int)

    private companion object { var last: Last? = null }
}

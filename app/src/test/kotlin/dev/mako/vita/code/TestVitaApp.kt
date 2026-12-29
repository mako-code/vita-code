@file:OptIn(coil3.annotation.DelicateCoilApi::class)

package dev.mako.vita.code

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Recomposer
import androidx.lifecycle.Lifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.testing.prepareTestWindow
import dev.mako.vita.code.testing.withTestWindows
import dev.mako.vita.code.watch.WatchService
import dev.mako.vita.protocol.Twice
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowInstrumentation

/**
 * The app as every test gets it that asks for no other: Robolectric looks for the name of the app with "Test" before it.
 * Android ends an app with its process. Here the next one follows in the same process, so this one has to leave nothing
 * behind. Robolectric calls [onTerminate] after each test, also after one that failed before it could end its [Phone].
 */
class TestVitaApp : VitaApp() {
    private val screens = LinkedHashMap<Activity, Lifecycle.State>()
    private val loaders = ArrayList<ImageLoader>()

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // An app that failed while it started was never ended.
        forget()
        registerActivityLifecycleCallbacks(watcher)
    }

    override fun newImageLoader(context: Context): ImageLoader = super.newImageLoader(context).also { synchronized(loaders) { loaders += it } }

    override fun onTerminate() {
        val failures = ArrayList<Throwable>()
        fun step(work: () -> Unit) { try { work() } catch (error: Throwable) { failures += error } }

        // A screen that was just asked for anew comes while the old one is still there, or it would come after its end.
        if (screens.isNotEmpty()) step { settle() }
        var rounds = 0
        while (screens.isNotEmpty() && rounds++ < 3) {
            screens.keys.toList().forEach { leave(it, ::step) }
            step { settle() }
        }
        if (screens.isNotEmpty()) failures += AssertionError("Screens outlived their app: ${screens.keys}")
        step { endWork() }
        unregisterActivityLifecycleCallbacks(watcher)

        // Each before the reset: its pictures and its callbacks go with it. The disk cache is Coil's own and stays open.
        synchronized(loaders) { loaders.toList() }.forEach { step { it.shutdown() } }
        step { forget() }
        step { super.onTerminate() }
        failures.firstOrNull()?.let { first ->
            failures.drop(1).filter { it !== first }.forEach(first::addSuppressed)
            throw first
        }
    }

    /** What is true for the whole process, as it is before an app starts. */
    private fun forget() {
        SingletonImageLoader.reset()
        WatchService.running = false
        WatchService.stopping = false
        MainActivity.forget()
        Language.onChange = {}
        Twice.heard = null
        CrashLog.uninstall()
    }

    /** As the controller of a test does it, which only the test knows. */
    private fun leave(screen: Activity, step: (() -> Unit) -> Unit) {
        val android = ShadowInstrumentation.getInstrumentation()
        if (screens[screen] == Lifecycle.State.RESUMED) step { android.callActivityOnPause(screen) }
        if (screens[screen] == Lifecycle.State.STARTED) step { android.callActivityOnStop(screen) }
        if (screen in screens) step { android.callActivityOnDestroy(screen) }
        step { screen.window.peekDecorView()?.takeIf { it.isAttachedToWindow }?.let(screen.windowManager::removeViewImmediate) }
    }

    /** On the clock of the test, not the one on the wall, and as long as [Phone.end] takes. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(240))

    private val watcher = object : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, state: Bundle?) { screens[activity] = Lifecycle.State.CREATED }
        override fun onActivityStarted(activity: Activity) {
            screens[activity] = Lifecycle.State.STARTED
            if (activity is ComponentActivity) activity.prepareTestWindow()
        }
        override fun onActivityResumed(activity: Activity) { screens[activity] = Lifecycle.State.RESUMED }
        override fun onActivityPaused(activity: Activity) { screens[activity] = Lifecycle.State.STARTED }
        override fun onActivityStopped(activity: Activity) { screens[activity] = Lifecycle.State.CREATED }
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) { screens -= activity }
    }
}

/** Let jobs that need the main thread release resources before Robolectric discards its looper. */
internal fun VitaApp.endWork() {
    val job = scope.coroutineContext.job
    scope.cancel()
    awaitWindowCleanup(job)
}

// A window's effects finish independently of the application job. In particular,
// a chat can still be writing its final snapshot when the activity is destroyed.
private fun awaitWindowCleanup(job: Job? = null) {
    val windows = Recomposer.runningRecomposers
    fun done() = job?.isCompleted != false && windows.value.isEmpty()
    if (done()) return
    val main = shadowOf(Looper.getMainLooper())
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    do {
        main.idleFor(Duration.ofMillis(240))
        if (done()) break
        runBlocking {
            withTimeoutOrNull(2) {
                job?.join()
                windows.first { it.isEmpty() }
            }
        }
    } while (!done() && System.nanoTime() < deadline)
    main.idle()
    check(windows.value.isEmpty()) { "${windows.value.size} Compose windows outlived their test" }
    if (job != null) check(job.isCompleted) { "Application work outlived its test: ${job.children.toList()}" }
}

/** A plain Application has no TestVitaApp lifecycle callbacks. Close its activity on the same
 * looper that created it, even when a test fails midway through a transition. */
internal fun withTestActivity(block: (ComponentActivity) -> Unit) = withTestWindows {
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    try {
        Robolectric.buildActivity(ComponentActivity::class.java).use { block(it.setup().get()) }
    } finally {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(240))
        awaitWindowCleanup()
    }
}

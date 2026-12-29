package dev.mako.vita.code

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dev.mako.vita.code.data.ConnectConfig
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.system.followShortcuts
import dev.mako.vita.code.update.Updater
import dev.mako.vita.code.update.independent
import dev.mako.vita.code.watch.Watch
import dev.mako.vita.code.widget.WidgetFeed
import dev.mako.vita.protocol.readComposerPatterns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Leave room for the visible gallery, video, terminal surfaces and the thread model. */
internal fun imageCacheBytes(heap: Long) = minOf(heap / 8, 32L * 1024 * 1024)

open class VitaApp : Application(), SingletonImageLoader.Factory {
    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(cacheStrategy = { PictureCacheStrategy })) }
        .memoryCache { MemoryCache.Builder().maxSizeBytes(imageCacheBytes(Runtime.getRuntime().maxMemory())).build() }
        .build()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var graph: Graph
        private set
    lateinit var watch: Watch
        private set
    lateinit var widgets: WidgetFeed
        private set

    internal var updates: Updater? = null
        private set

    // A worker can start a new process while the browser, share sheet or a picker is still up.
    internal var outside: Boolean
        get() = getSharedPreferences("updates", MODE_PRIVATE).getBoolean("outside", false)
        set(value) { getSharedPreferences("updates", MODE_PRIVATE).edit { putBoolean("outside", value) } }

    override fun startActivity(intent: Intent) {
        super.startActivity(intent)
        outside = true
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        super.startActivity(intent, options)
        outside = true
    }

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this, scope, ConnectConfig(BuildConfig.CLERK_FRONTEND_API, BuildConfig.CLERK_JWT_TEMPLATE, BuildConfig.RELAY_URL), backgroundStart = true)
        watch = Watch(this, graph, scope).also { it.start() }
        widgets = WidgetFeed(this, graph, watch, scope).also { it.start() }
        if (packageName == "dev.mako.vita.code" && independent()) updates = Updater(this).also { it.start() }
        scope.launch { followShortcuts(this@VitaApp, graph) }
        scope.launch { graph.prefs.flow(DevicePrefs.language).drop(1).collect { Language.choose(this@VitaApp, graph.prefs, it) } }
        val observer = object : DefaultLifecycleObserver {
            private var refreshing: Job? = null

            override fun onStart(owner: LifecycleOwner) {
                watch.inFront = true
                graph.environments.wakeAll()
                refreshing = scope.launch {
                    launch { updates?.foreground() }
                    widgets.refreshWhileInFront()
                }
                scope.launch { readComposerPatterns() }
            }

            override fun onStop(owner: LifecycleOwner) {
                watch.inFront = false
                refreshing?.cancel()
                updates?.background()
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            lifecycle.addObserver(observer)
            try {
                awaitCancellation()
            } finally {
                lifecycle.removeObserver(observer)
            }
        }
    }

    /** Comes when the last screen goes out of sight, and on older phones also when memory runs low. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            Spare.drop()
            // Returning from another app can reuse the same signed links without a network round trip.
            if (level != TRIM_MEMORY_UI_HIDDEN) graph.assets.clear()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Language.refresh()
    }

    /** For receivers, which must always hand their broadcast back. */
    fun launchQuietly(finish: () -> Unit, work: suspend () -> Unit) {
        scope.launch {
            try {
                work()
            } finally {
                finish()
            }
        }
    }
}

val Context.vita: VitaApp get() = applicationContext as VitaApp

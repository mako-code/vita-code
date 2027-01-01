package dev.mako.vita.code.data

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.snapshots.Snapshot
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * A computer that only exists inside the app, for looking around without one. [http] and [sockets] answer by themselves
 * and never reach a network. A [Graph] made with it knows this computer and no other, and keeps nothing.
 */
class ExampleWorld(val saved: SavedEnvironment, val http: OkHttpClient, val sockets: OkHttpClient, val smart: (WritingHelp) -> Smart) {
    companion object {
        /** No real computer has this id. */
        const val Id = "examples"

        private fun folder(context: Context) = File(context.cacheDir, Id)

        /** Takes away what an earlier look around left behind, also one that Android ended. */
        fun clear(context: Context) { folder(context).deleteRecursively() }

        /** Whatever is written through it goes to a folder of its own, which [clear] empties. */
        internal fun shut(context: Context): Context = object : ContextWrapper(context.applicationContext) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(folder(baseContext), "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(folder(baseContext), "cache").apply { mkdirs() }
        }
    }
}

/** Writing help without an agent: it takes a moment, as the real one does, and then says what [write] makes of the words. [doing] is what an agent does now. */
class ScriptedSmart(
    private val scope: CoroutineScope,
    private val help: WritingHelp,
    private val doing: (ThreadKey) -> ProgressLine?,
    private val write: (SmartFeature, String) -> String,
) : Smart by NoSmart {
    override val ready: StateFlow<Boolean> = MutableStateFlow(help.on)
    private val tasks = ConcurrentHashMap<String, SmartTask>()
    private val jobs = ConcurrentHashMap<String, Job>()

    override fun progress(thread: ThreadKey, runId: String?) = if (help.allows(SmartFeature.Progress)) doing(thread) else null
    override fun task(key: String) = tasks.getOrPut(key) { SmartTask(key) }
    override fun cancel(key: String) {
        jobs.remove(key)?.cancel()
        task(key).running = false
    }

    /** The offline tour can demonstrate one rewrite without enabling helpers on the phone. */
    fun practicePolish(key: String, raw: String) = simulate(key, SmartFeature.Polish, raw)

    private fun begin(key: String, feature: SmartFeature, raw: String): SmartTask =
        if (help.allows(feature)) simulate(key, feature, raw) else task(key)

    private fun simulate(key: String, feature: SmartFeature, raw: String): SmartTask = task(key).also { task ->
        jobs.remove(key)?.cancel()
        task.running = true
        jobs[key] = scope.launch(Dispatchers.Default) {
            val text = write(feature, raw)
            delay(1_600)
            Snapshot.withMutableSnapshot {
                task.text = text
                task.result = text
                task.running = false
                task.finished++
            }
        }
    }

    override fun polishTask(key: String, raw: String, environmentId: String?, projectId: String?, english: Boolean, style: dev.mako.vita.protocol.PolishStyle) = begin(key, SmartFeature.Polish, raw)
    override fun polishReply(key: String, raw: String, thread: ThreadKey, english: Boolean, style: dev.mako.vita.protocol.PolishStyle) = begin(key, SmartFeature.Polish, raw)
    override fun draftReply(key: String, thread: ThreadKey) = begin(key, SmartFeature.Reply, "")
    override fun catchUp(key: String, thread: ThreadKey) = begin(key, SmartFeature.CatchUp, "")
}

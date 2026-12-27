package dev.mako.vita.code.data

import android.content.Context
import android.os.Debug
import android.os.Looper
import android.util.Log
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.once
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class Crash(
    val at: Long,
    val version: String,
    val message: String,
    val frames: List<String>,
    val thread: String? = null,
    /** The kind of page that was open, such as "Thread". */
    val page: String? = null,
    /** What the app held when there was no room for more. */
    val memory: String? = null,
    /** What the app did instead of stopping, or nothing when the message says it all. Null after a crash. */
    val wentOn: String? = null,
) {
    /** Where it happened, in one line. */
    val place: String get() = listOfNotNull(thread, page, memory, wentOn?.ifEmpty { null }).joinToString(" · ")
}

/** Remembers on this phone why the app last crashed. Nothing is ever sent anywhere. */
object CrashLog {
    private const val Keep = 10
    private const val KeepMs = 7 * 86_400_000L
    private const val First = 12
    private const val Own = 6
    private var installed = false
    @Volatile private var app: Context? = null
    private var handBack: () -> Unit = {}

    /** Set by a screen that can go on without what just failed on the main thread. It answers whether it does. */
    @Volatile var rescue: ((Throwable) -> Boolean)? = null

    /** Set by the app: closes every screen and opens the lists again. Asked when no screen could go on. */
    @Volatile var reopen: (() -> Boolean)? = null

    /** Set by the app: the kind of the page in front, never what is on it. */
    @Volatile var page: (() -> String?)? = null

    private fun file(context: Context) = File(context.filesDir, "crashes.json")

    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        this.app = app
        val next = Thread.getDefaultUncaughtExceptionHandler()
        val own = Thread.UncaughtExceptionHandler { thread, error ->
            // Whoever was set on top of this one may still ask it after [uninstall].
            if (this.app !== app) {
                next?.uncaughtException(thread, error)
                return@UncaughtExceptionHandler
            }
            // Read first, because going on lets go of much of it.
            val memory = memoryIn(error)
            val fatal = unrescued(app, thread, error) ?: return@UncaughtExceptionHandler
            write(app, fatal, thread, if (fatal === error) memory else memoryIn(fatal))
            next?.uncaughtException(thread, fatal)
        }
        Thread.setDefaultUncaughtExceptionHandler(own)
        handBack = { if (Thread.getDefaultUncaughtExceptionHandler() === own) Thread.setDefaultUncaughtExceptionHandler(next) }
    }

    /** Takes [install] back, with all that was set and noted since. Android ends the process instead, so only a test that starts another app in this one needs it. */
    @Synchronized
    fun uninstall() {
        handBack()
        handBack = {}
        installed = false
        app = null
        rescue = null
        reopen = null
        page = null
        synchronized(noted) { noted.clear() }
    }

    /** Whether the app lives on after [error]. Only for the main thread. */
    fun goesOn(app: Context, error: Throwable): Boolean {
        if (rescue?.invoke(error) == true) return true
        if (error is OutOfMemoryError || reopen?.invoke() != true) return false
        write(app, error, Thread.currentThread(), null)
        return true
    }

    /** Two of something had one key, and the second was left out where it came in, see [once]. The frames say where that was. */
    class DoubledKey(what: String) : IllegalStateException("Two of the $what had the same key, so one was left out")

    private val noted = HashSet<String>()

    /** Keeps [error], which the app got around but should not have met. Once per run for each [what]. */
    fun note(context: Context, what: String, error: Throwable) {
        if (!synchronized(noted) { noted.add(what) }) return
        Log.w("Vita", "$what failed", error)
        write(context.applicationContext, error, Thread.currentThread(), null, wentOn = "")
    }

    /**
     * Keeps [error], which would have ended a page if that had not gone on by itself: it did [instead]. Nobody would ever hear
     * of it otherwise. Each time when it is [felt], and else once per run for each thing that fails.
     */
    fun survived(error: Throwable, instead: String, felt: Boolean) {
        Log.e("Vita", "Went on after a failure: $instead", error)
        val app = app ?: return
        val cause = cause(error)
        if (!felt && !synchronized(noted) { noted.add("${cause.javaClass.name} ${cause.stackTrace.firstOrNull()}") }) return
        write(app, error, Thread.currentThread(), null, instead)
    }

    /** Keeps that the screen was made anew although nothing in the app had asked for it. [changes] are Android's bits for what changed. */
    fun madeAnew(changes: Int) =
        survived(IllegalStateException("Android made the screen anew, for changes 0x${Integer.toHexString(changes)}"), "the open pages came back", felt = true)

    private fun cause(error: Throwable) = generateSequence(error) { it.cause }.take(20).last()

    internal fun memoryIn(error: Throwable): String? = if (cause(error) !is OutOfMemoryError) null else runCatching {
        val java = Runtime.getRuntime()
        fun mb(bytes: Long) = bytes / (1024 * 1024)
        "Java ${mb(java.totalMemory() - java.freeMemory())} of ${mb(java.maxMemory())} MB, native ${mb(Debug.getNativeHeapAllocatedSize())} MB"
    }.getOrNull()

    /** The app's own code, also where the release build has taken the package from its name. */
    private fun StackTraceElement.isOwn() = className.startsWith("dev.mako.vita") || '.' !in className

    /** The top, and the first of the app's own code below it. What Android's code did there says little without who asked for it. */
    internal fun framesOf(trace: Array<StackTraceElement>): List<String> {
        val top = trace.take(First)
        val own = trace.drop(First).filter { it.isOwn() }.take((Own - top.count { it.isOwn() }).coerceAtLeast(0))
        return (top + own).map { it.toString() }
    }

    /** Some libraries put the address they talk to into the name of a thread. */
    internal fun threadName(name: String): String = if (name.startsWith("OkHttp")) "OkHttp" else name.split(' ').filter { word -> word.none { it == '.' || it == ':' || it == '/' || it == '@' } }.joinToString(" ").take(40)

    @Synchronized
    private fun write(app: Context, error: Throwable, thread: Thread, memory: String?, wentOn: String? = null) = runCatching {
        if (memory != null) Spare.drop()
        val cause = cause(error)
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
        val crash = Crash(
            System.currentTimeMillis(), version, withoutSecrets("${cause.javaClass.simpleName}: ${cause.message.orEmpty()}").take(500), framesOf(cause.stackTrace),
            threadName(thread.name).ifEmpty { null }, page?.let { runCatching(it).getOrNull() }, memory, wentOn,
        )
        file(app).writeText(WireJson.encodeToString(ListSerializer(Crash.serializer()), (listOf(crash) + read(app)).take(Keep)))
    }

    /** What still ends the app: [error], a later one, or nothing when a screen went on without what failed. */
    private fun unrescued(app: Context, thread: Thread, error: Throwable): Throwable? {
        if (thread !== Looper.getMainLooper().thread || !goesOn(app, error)) return error
        Log.e("Vita", "A screen went on without what failed", error)
        // A coroutine reports here and the thread lives on. Anything else has already left the main loop, which goes on from here.
        if (Thread.currentThread().stackTrace.none { it.methodName == "dispatchUncaughtException" }) return null
        while (true) {
            try {
                Looper.loop()
                return null
            } catch (another: Throwable) {
                if (!goesOn(app, another)) return another
                Log.e("Vita", "A screen went on without what failed", another)
            }
        }
    }

    /** Crashes of the last seven days, newest first. */
    fun read(context: Context): List<Crash> = file(context).takeIf { it.exists() }?.let {
        runCatching { WireJson.decodeFromString(ListSerializer(Crash.serializer()), it.readText()) }.getOrNull()
    }.orEmpty().filter { System.currentTimeMillis() - it.at < KeepMs }
}

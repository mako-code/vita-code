package dev.mako.vita.code.ui.play.grow

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import android.util.Log
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.keptBytes
import dev.mako.vita.code.data.since
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.Did
import dev.mako.vita.protocol.play.Grown
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.after
import dev.mako.vita.protocol.play.calledFor
import dev.mako.vita.protocol.play.knowing
import dev.mako.vita.protocol.play.named
import dev.mako.vita.protocol.play.openThreads
import dev.mako.vita.protocol.play.rewarded
import dev.mako.vita.protocol.play.worn
import dev.mako.vita.protocol.str
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

/** The phone's time, how long it has been on, and the number of its start. */
internal class Clocks(val now: () -> Long, val ran: () -> Long, val boot: () -> Int?)

/**
 * Keeps the [Growth] of this phone. `LocalGraph.current.growth` is the one there is. Everything that changes it goes one
 * after the other through one coroutine beside the main thread. While no pet is out nothing is counted, followed or written.
 */
class GrowthStore internal constructor(
    file: File, private val prefs: Prefs, private val scope: CoroutineScope, private val clocks: Clocks,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** How long to wait before the next try when the phone does not give or take the file. */
    private val pauses: (attempt: Int) -> Long = { attempt -> minOf(60_000L, 1_000L shl attempt.coerceAtMost(6)) },
) {
    internal constructor(context: Context, prefs: Prefs, environments: Environments, scope: CoroutineScope) : this(
        File(context.filesDir, "growth.json"), prefs, scope,
        Clocks(System::currentTimeMillis, SystemClock::elapsedRealtime) { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 } },
    ) {
        scope.launch(Dispatchers.Default) {
            prefs.flow(PlayPrefs.pet).map { it != null }.collectLatest { out ->
                if (!out) {
                    if (started.get()) change { Grown(it.copy(from = null), 0, emptyList()) }
                    return@collectLatest
                }
                val now = clocks.now()
                change { Grown(if (it.from == null) it.copy(from = now) else it, 0, emptyList()) }
                environments.connections.filterNotNull().collectLatest { all ->
                    try {
                        all.forEach { computer -> computer.asked = { method, payload -> asked(all, computer, method, payload) } }
                        coroutineScope { all.forEach { computer -> launch { computer.shell.collect { heard(computer.id, it, computer.serverNow()); delay(LookEveryMs) } } } }
                    } finally {
                        all.forEach { it.asked = null }
                    }
                }
            }
        }
    }

    private val file = AtomicFile(file)
    private val changes = Channel<(Growth) -> Grown>(Channel.UNLIMITED)
    private val started = AtomicBoolean()
    private val _growth = MutableStateFlow(Growth())

    /** A beginning until it was read, which is done when somebody asks for it first. */
    val growth: StateFlow<Growth> get() = _growth.asStateFlow().also { start() }

    private val _news = MutableSharedFlow<News>(extraBufferCapacity = 64)

    /** What came while nobody listened, like an answer given from a notification. */
    private val untold = ArrayDeque<News>()

    /** What is new, once. Who listens first also hears what came while nobody did. */
    val news: Flow<News> = _news.onSubscription { synchronized(untold) { untold.toList().also { untold.clear() } }.forEach { emit(it) } }

    private fun tell(news: News) {
        if (_news.subscriptionCount.value > 0) _news.tryEmit(news)
        else synchronized(untold) {
            untold += news
            if (untold.size > MostUntold) untold.removeFirst()
        }
    }

    private val pet: String? get() = prefs[PlayPrefs.pet]?.key

    /** What was said about a deed before it is done, by its key. */
    private val notes = ConcurrentHashMap<String, Set<How>>()

    /** When this phone last wrote in a thread. */
    private val own = ConcurrentHashMap<String, Long>()

    /** Threads that were just settled, for the lists take a moment to say so. */
    private val settling = ConcurrentHashMap<String, Long>()

    /** The newest message of each thread that was looked at already. */
    private val looked = ConcurrentHashMap<String, Long>()

    private fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch(Dispatchers.Default) {
            // Whatever somebody does until it is read waits in [changes] and is added to what was saved.
            val saved = withContext(io) { read() }
            // 0.12.1 already included every round in Cares. Keep the dates of earned steps and granted wishes.
            _growth.value = if ("Plays" in saved.counts || "Plays" in saved.today?.counts.orEmpty()) {
                saved.copy(counts = saved.counts - "Plays", today = saved.today?.let { it.copy(counts = it.counts - "Plays") })
            } else saved
            launch(io) {
                _growth.since(saved).conflate().collect {
                    var attempt = 0
                    while (!save(_growth.value)) delay(pauses(attempt++))
                    delay(SaveEveryMs)
                }
            }
            for (change in changes) {
                val grown = change(_growth.value)
                _growth.value = grown.growth
                grown.news.forEach(::tell)
            }
        }
    }

    /**
     * What was saved, or a beginning when there is nothing. A file that is there and cannot be read now is no beginning:
     * it is tried again, and nothing is written meanwhile. Months of somebody's days are never written over.
     */
    private suspend fun read(): Growth {
        var attempt = 0
        while (true) {
            try {
                val text = String(file.keptBytes())
                try {
                    return WireJson.decodeFromString(Growth.serializer(), text)
                } catch (error: IllegalArgumentException) {
                    Log.w("Vita", "The growth is damaged and is put aside", error)
                    if (file.baseFile.renameTo(File("${file.baseFile.path}.unread.${System.currentTimeMillis()}"))) return Growth()
                }
            } catch (error: IOException) {
                if (!file.baseFile.exists()) return Growth()
                Log.w("Vita", "The growth cannot be read now", error)
            }
            delay(pauses(attempt++))
        }
    }

    /** False when the phone did not take it, as when it is full. */
    private fun save(growth: Growth): Boolean = try {
        val stream = file.startWrite()
        try {
            stream.write(WireJson.encodeToString(Growth.serializer(), growth).toByteArray())
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
        true
    } catch (error: IOException) {
        Log.w("Vita", "The growth is not saved yet", error)
        false
    }

    private fun change(how: (Growth) -> Grown) {
        start()
        changes.trySend(how)
    }

    /**
     * Somebody did something. May be called from any thread and returns at once. The same [key] counts once, however often
     * it is told. For care the key is new each time and [how] says what it was: `did(Deed.Care, "$now", How.Stroke)`.
     * [at] is when it was done, if that was not just now.
     */
    fun did(deed: Deed, key: String, vararg how: How, at: Long = clocks.now(), words: String? = null) {
        val noted = notes.remove(key).orEmpty()
        val out = pet ?: return
        val did = at(deed, key, at, how.toSet() + noted, words)
        change { it.after(did, out) }
    }

    /** Says more about a deed that somebody is about to do. Its [key] is the one it will be told with. */
    fun note(key: String, how: How) {
        if (pet == null) return
        if (notes.size > MostNotes) notes.clear()
        notes[key] = notes[key].orEmpty() + how
    }

    private fun asked(all: List<EnvironmentConnection>, computer: EnvironmentConnection, method: String, payload: JsonElement): (() -> Unit)? {
        val type = payload.obj()?.get("type").str()
        val name = "${computer.id}/${payload.obj()?.get("threadId").str()}"
        // Its next message there is no news from a computer.
        if (type == "message.dispatch" || method == "orchestration.launchThread") own[name] = clocks.now()
        if (type == "thread.settle") settling[name] = clocks.now()
        val called = calledFor(method, payload, computer.shell.value, computer.serverNow()) {
            settling.values.removeIf { clocks.now() - it > ListsLagMs }
            all.sumOf { one -> one.shell.value.openThreads(one.serverNow()) { settling.containsKey("${one.id}/$it") } }
        } ?: return null
        return { did(called.deed, called.key, *called.how.toTypedArray()) }
    }

    /** A computer has taken what waited in the outbox. It counts from when it was written. */
    internal fun sent(entry: Outgoing) {
        if (entry.type != "message.dispatch") return
        val message = entry.message ?: return did(Deed.Message, entry.payload["messageId"].str() ?: entry.id, at = entry.createdAt, words = entry.payload["text"].str())
        // The app has written it, not the user.
        if (!message.restorable) return
        val how = message.ways + setOfNotNull(How.Plan.takeIf { message.plan }, How.Picture.takeIf { message.files.any { it.image } })
        did(Deed.Message, message.messageId, *how.toTypedArray(), at = entry.createdAt, words = message.text)
    }

    /**
     * Looks through a computer's list for what its user has written elsewhere. The list says when a person last wrote in a
     * thread, and leaves out agents and schedules. It has no id for that and only the newest one, so of several in a row that
     * came while the phone was away the last one counts.
     */
    internal fun heard(environmentId: String, shell: Shell, serverNow: Long) {
        if (!shell.live) return
        val now = clocks.now()
        val fresh = shell.threads.values.mapNotNull { thread ->
            val written = thread.latestUserAuthoredMessageAt ?: return@mapNotNull null
            if (serverNow - written > TooOldMs) return@mapNotNull null
            val name = "$environmentId/${thread.id}"
            if (looked.put(name, written) == written) null else name to written
        }.sortedBy { it.second }
        for ((name, written) in fresh) {
            // In the phone's time, for the computer's clock may be off.
            val at = now - (serverNow - written).coerceAtLeast(0)
            val key = "$name/$written"
            // The computer can give a message a new time later, when its turn comes. In doubt it is the one from here.
            val mine = own[name]?.let { at <= it + OwnMs } == true
            if (mine) change { Grown(it.knowing(Deed.Message, key), 0, emptyList()) } else elsewhere(key, at)
        }
    }

    private fun elsewhere(key: String, at: Long) {
        val out = pet ?: return
        val did = at(Deed.Message, key, at)
        change { growth -> if (growth.from.let { it == null || at < it }) Grown(growth, 0, emptyList()) else growth.after(did, out) }
    }

    fun name(pet: Pet, name: String?) = change { it.named(pet.key, name).rewarded(it.today?.day ?: dayOf(clocks.now())) }

    /** Puts [wear] on, or takes it off if it is worn already. Null takes everything off. */
    fun wear(pet: Pet, wear: WearId?) = change { it.worn(pet.key, wear).rewarded(it.today?.day ?: dayOf(clocks.now())) }

    private fun at(deed: Deed, key: String, done: Long, how: Set<How> = emptySet(), words: String? = null): Did {
        // Written while the clock ran ahead.
        val at = minOf(done, clocks.now())
        // Before the phone was started its other clock says nothing.
        val ran = (clocks.ran() - (clocks.now() - at)).takeIf { it >= 0 }
        return Did(deed, key, at, dayOf(at), how, ran, words?.trim()?.lowercase()?.ifEmpty { null }?.hashCode(), if (ran == null) null else clocks.boot())
    }

    private fun dayOf(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    private companion object {
        const val SaveEveryMs = 3_000L
        const val MostNotes = 100
        const val MostUntold = 16
        const val LookEveryMs = 5_000L
        const val ListsLagMs = 60_000L
        const val OwnMs = 60 * 60_000L

        /** So many days of keys are kept at the least. */
        const val TooOldMs = 2 * 24 * 60 * 60_000L
    }
}

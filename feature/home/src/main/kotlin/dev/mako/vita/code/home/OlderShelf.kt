package dev.mako.vita.code.home

import dev.mako.vita.protocol.OlderPages
import dev.mako.vita.protocol.OlderSettled
import dev.mako.vita.protocol.SettledCursor
import dev.mako.vita.protocol.SettledPageCount
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.machinesToPage
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun threadRows(from: JsonElement?): List<ThreadShell> = from.arr().orEmpty().mapNotNull { row ->
    runCatching { WireJson.decodeFromJsonElement(ThreadShell.serializer(), row) }.getOrNull()
}.once("threads") { it.id }

/** Reads settled threads the servers left out of the list, a page at a time and only while they are looked at. */
internal class OlderShelf(private val store: HomeStore) {
    /** While its computer is [away] there is nothing more to read, and it holds the others back no longer. What was read stays. */
    class Shown(private val begins: OlderSettled?, private val read: OlderPages, val away: Boolean) {
        // A final page is stronger evidence than the counts in an earlier snapshot or recount.
        val cut: OlderSettled? get() = begins.takeIf { !away && read.frontier != null }
        val pages: OlderPages get() = if (away) OlderPages(read.rows, frontier = null) else read
        val rows: List<ThreadShell> get() = read.rows

        fun copy(cut: OlderSettled? = begins, away: Boolean = this.away, change: (OlderPages) -> OlderPages = { it }) = Shown(cut, change(read), away)

        /** With a new line, a page that the old one cut off is asked for again. */
        fun away(now: Boolean) = if (now == away) this else copy(away = now) { if (it.state == OlderPages.State.Failed) it.copy(state = OlderPages.State.Ready) else it }
    }

    private class Reading(val cut: OlderSettled?, val projects: List<String>?, /** Not of the computer the list is narrowed to, so nothing is read. */ val outside: Boolean, var countsFor: String?, var job: Job? = null, var counting: Job? = null) {
        /** What was read is from before its computer was away. */
        var stale = false
        var removed = cut?.removed.orEmpty()
    }

    val shown = MutableStateFlow<Map<String, Shown>>(emptyMap())
    private val readings = HashMap<String, Reading>()

    /** Called after every build of the list with what it shows and what it would like to show. */
    @Synchronized
    fun want(
        open: Boolean,
        machines: List<Machine>,
        listedFrom: Map<String, Shown>,
        listed: Int,
        wanted: Int,
        projects: Map<String, List<String>>?,
        only: String?,
    ) {
        // A page may have arrived during the build. Its emission schedules a new count.
        if (listedFrom !== shown.value) return
        for (machine in machines) {
            val cut = machine.shell.olderSettled
            val scope = projects?.get(machine.id)?.sorted()
            val reading = readings[machine.id]
            val outside = (only != null && only != machine.id) || (projects != null && scope == null)
            val before = shown.value[machine.id]
            val back = machine.online && before?.away == true
            if (reading == null || reading.cut?.before != cut?.before || reading.cut?.counts != cut?.counts ||
                reading.projects != scope || reading.outside && !outside || back && before?.rows.isNullOrEmpty()
            ) {
                reading?.job?.cancel()
                reading?.counting?.cancel()
                val current = cut?.takeUnless { it.restored || it.removed.isNotEmpty() }
                readings[machine.id] = Reading(cut, scope, outside, current?.let { machine.shell.olderKey(it.beforeMillis) })
                shown.update { it + (machine.id to Shown(cut, OlderPages(frontier = if (outside) null else cut?.let { c -> SettledCursor(c.before) }), away = !machine.online)) }
            } else {
                if (back) {
                    // Nothing tells which of them were deleted meanwhile. They stay in sight until they have been read again.
                    reading.stale = true
                    reading.countsFor = null
                }
                shown.update { all ->
                    val one = all.getValue(machine.id)
                    val next = one.away(!machine.online)
                    if (next === one) all else all + (machine.id to next)
                }
                if (cut != null && machine.online && shown.value[machine.id]?.cut != null) recount(machine, reading, cut)
            }
        }
        val gone = readings.keys - machines.mapTo(HashSet()) { it.id }
        if (gone.isNotEmpty()) {
            gone.forEach { readings.remove(it)?.job?.cancel() }
            shown.update { it - gone }
        }
        if (!open) return
        for (machine in machines) readings[machine.id]?.let { if (it.stale && machine.online && it.job?.isActive != true) readAgain(machine, it) }
        for (id in machinesToPage(shown.value.mapValues { it.value.pages }, listed, wanted)) {
            val reading = readings[id] ?: continue
            if (reading.job?.isActive != true) read(machines.first { it.id == id }, reading)
        }
    }

    @Synchronized
    fun retry() {
        for ((id, one) in shown.value) {
            if (one.pages.state != OlderPages.State.Failed) continue
            val machine = store.snapshot.machines[id] ?: continue
            readings[id]?.let { read(machine, it) }
        }
    }

    /** Takes a thread out that was archived or deleted. The list itself never held it, so nothing else would. */
    fun drop(environmentId: String, threadId: String) = shown.update { all ->
        val one = all[environmentId] ?: return@update all
        all + (environmentId to one.copy { it.copy(rows = it.rows.filter { row -> row.id != threadId }) })
    }

    private fun set(id: String, change: (OlderPages) -> OlderPages) = shown.update { all -> all[id]?.let { all + (id to it.copy(change = change)) } ?: all }

    /** An answer can arrive just as the list is narrowed to something else. Cancelling is too late then, and it belongs to nobody. */
    @Synchronized
    private fun whileCurrent(id: String, reading: Reading, change: () -> Unit) { if (readings[id] === reading) change() }

    private fun put(id: String, reading: Reading, change: (OlderPages) -> OlderPages) = whileCurrent(id, reading) {
        // The build triggered by this page can already ask for the next one.
        reading.job = null
        set(id, change)
    }

    private fun read(machine: Machine, reading: Reading) {
        val from = shown.value[machine.id]?.pages?.frontier ?: return
        set(machine.id) { it.copy(state = OlderPages.State.Loading) }
        reading.job = store.scope.launch {
            try {
                val page = page(machine, reading, from)
                put(machine.id, reading) { OlderPages(it.rows + page.rows, page.frontier) }
            } catch (_: IOException) {
                put(machine.id, reading) { it.copy(state = OlderPages.State.Failed) }
            } catch (_: dev.mako.vita.protocol.RpcException) {
                put(machine.id, reading) { it.copy(state = OlderPages.State.Failed) }
            }
        }
    }

    /** Reads as many as there are once more, and puts them in place of the old ones at once. */
    private fun readAgain(machine: Machine, reading: Reading) {
        reading.stale = false
        val cut = reading.cut ?: return
        val count = shown.value[machine.id]?.rows?.size ?: return
        reading.job = store.scope.launch {
            try {
                var pages = OlderPages(frontier = SettledCursor(cut.before))
                while (pages.rows.size < count) pages = page(machine, reading, pages.frontier ?: break).let { OlderPages(pages.rows + it.rows, it.frontier) }
                put(machine.id, reading) { pages }
            } catch (_: IOException) {
                // The old ones stay until the line is back.
            } catch (_: dev.mako.vita.protocol.RpcException) {
                // As above.
            }
        }
    }

    private suspend fun page(machine: Machine, reading: Reading, from: SettledCursor): OlderPages {
        val page = machine.connection.call("orchestration.getOlderSettledThreads", buildJsonObject {
            putJsonObject("before") {
                put("settledAt", from.settledAt)
                if (from.threadId != null) put("threadId", from.threadId)
            }
            if (reading.projects != null) putJsonArray("projectIds") { reading.projects.forEach { add(it) } }
            put("limit", SettledPageCount)
        }).obj()
        val raw = page?.get("threads").arr().orEmpty()
        val last = raw.lastOrNull().obj()
        val settledAt = last?.get("settledAt").str()
        return OlderPages(threadRows(page?.get("threads")), if (raw.size < SettledPageCount || settledAt == null) null else SettledCursor(settledAt, last?.get("id").str()))
    }

    /** The counts are exact until an older thread changes. Then they are asked for again, once things are quiet. */
    private fun recount(machine: Machine, reading: Reading, cut: OlderSettled) {
        val key = machine.shell.olderKey(cut.beforeMillis)
        if (key == reading.countsFor && reading.removed == cut.removed) return
        reading.removed = cut.removed
        reading.countsFor = key
        reading.counting?.cancel()
        reading.counting = store.scope.launch {
            delay(500)
            val counts = runCatching {
                machine.connection.call("orchestration.getOlderSettledThreads", buildJsonObject {
                    putJsonObject("before") { put("settledAt", cut.before) }
                    put("limit", 0)
                }).obj()
            }.getOrNull() ?: return@launch
            whileCurrent(machine.id, reading) {
                shown.update { all -> all[machine.id]?.let { all + (machine.id to it.copy(cut = cut.copy(counts = OlderSettled.countsOf(counts)))) } ?: all }
            }
        }
    }
}

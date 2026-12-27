package dev.mako.vita.code.data

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The part of a server that numbers what happens and tells a client what it missed, by the rules of the real one. Its
 * [disk] can be copied and put back. With [names] each start is a log with a name of its own, as from 23 December 2026 on.
 */
internal class EventLogs {
    /** [text] is what was said in [thread], or null when the thread was deleted. */
    data class Event(val sequence: Long, val thread: String, val text: String?)
    data class Run(val id: String, val startedAfter: Long)
    data class Disk(val events: List<Event> = emptyList(), val runs: List<Run> = emptyList())

    @Volatile var disk = Disk()
    @Volatile var names = true
        private set
    @Volatile var version = ""
        private set
    private var starts = 0

    /** Names its log and does not listen to the name it is asked with. */
    @Volatile var deaf = false
    private val head get() = disk.events.lastOrNull()?.sequence ?: 0
    val log: String? get() = if (names) disk.runs.last().id else null

    fun start(names: Boolean = true, version: String = if (names) "2" else "1") {
        this.names = names
        this.version = version
        if (names) disk = disk.copy(runs = disk.runs + Run("log-${++starts}", head))
    }

    fun write(thread: String, text: String?): Event = Event(head + 1, thread, text).also { disk = disk.copy(events = disk.events + it) }

    fun texts(thread: String): List<String> = disk.events.filter { it.thread == thread }.let { all -> all.drop(all.indexOfLast { it.text == null } + 1).mapNotNull { it.text } }
    fun threads(): Map<String, List<String>> = disk.events.map { it.thread }.distinct().associateWith(::texts).filterValues { it.isNotEmpty() }

    /** Whether what the asker saw up to there is what this disk holds up to there. Whoever names no log is believed. */
    private fun holds(sequence: Long, log: String?): Boolean {
        if (!names || log == null || deaf) return true
        val at = disk.runs.indexOfFirst { it.id == log }
        return at >= 0 && sequence <= (disk.runs.getOrNull(at + 1)?.startedAfter ?: Long.MAX_VALUE)
    }

    private fun place(asked: JsonObject): Long? = asked["afterSequence"].long()?.takeIf { holds(it, asked["eventLogId"].str()) }
    private fun synchronized(asked: JsonObject) = buildJsonObject { put("kind", "synchronized"); if (log != null && log != asked["eventLogId"].str()) put("eventLogId", log) }

    fun row(thread: String): JsonObject = dev.mako.vita.code.testing.json(StandInMac.row(thread, """{"title":${JsonPrimitive(texts(thread).joinToString("|"))},"itemCount":${texts(thread).size}}"""))

    fun listItem(event: Event): JsonObject = buildJsonObject {
        put("sequence", event.sequence)
        if (texts(event.thread).isEmpty()) { put("kind", "thread.removed"); put("threadId", event.thread) }
        else { put("kind", "thread.updated"); put("location", "active"); put("thread", row(event.thread)) }
    }

    private fun message(event: Event) = buildJsonObject {
        put("id", "${event.thread}-${event.text}"); put("role", "user"); put("text", event.text); put("createdAt", StandInMac.Then); put("updatedAt", StandInMac.Then)
    }

    fun threadItem(event: Event): JsonObject = buildJsonObject {
        put("kind", "event"); put("sequence", event.sequence)
        put("event", buildJsonObject { put("type", "message.updated"); put("payload", message(event)) })
    }

    /** What the list is answered with. */
    fun list(asked: JsonObject): List<JsonObject> {
        val after = place(asked)
        val missed = if (after != null) disk.events.filter { it.sequence > after }.groupBy { it.thread }.map { it.value.last() }.sortedBy { it.sequence }.map(::listItem) else listOf(buildJsonObject {
            put("kind", "snapshot")
            put("snapshot", buildJsonObject {
                put("snapshotSequence", head)
                if (log != null) put("eventLogId", log)
                put("projects", JsonArray(listOf(dev.mako.vita.code.testing.json("""{"id":"p","title":"Shop","workspaceRoot":"/Users/sam/shop","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}"""))))
                put("threads", JsonArray(threads().keys.map(::row)))
            })
        })
        return missed + synchronized(asked)
    }

    private fun projection(thread: String): JsonElement? {
        if (texts(thread).isEmpty()) return null
        val since = disk.events.filter { it.thread == thread }.let { all -> all.drop(all.indexOfLast { it.text == null } + 1) }
        return JsonObject(mapOf("thread" to row(thread), "messages" to JsonArray(since.map(::message))))
    }

    /** What a thread is answered with, or null when there is none. Its snapshot does not name the log, as with the real one. */
    fun thread(thread: String, asked: JsonObject): List<JsonObject>? {
        val projection = projection(thread) ?: return null
        val after = place(asked)
        val missed = if (after != null) disk.events.filter { it.sequence > after && it.thread == thread && it.text != null }.map(::threadItem)
        else listOf(buildJsonObject { put("kind", "snapshot"); put("snapshotSequence", head); put("projection", projection) })
        return missed + synchronized(asked)
    }

    /** The same over plain HTTP, which names the log. */
    fun page(thread: String): JsonObject? = projection(thread)?.let { buildJsonObject { if (log != null) put("eventLogId", log); put("snapshotSequence", head); put("projection", it) } }
}

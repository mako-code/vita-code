package dev.mako.vita.code.settings

import dev.mako.vita.code.data.ScheduledDraft
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class TaskWhen(val wire: String) { Time("fixed_time"), Once("once"), Interval("interval"), Webhook("webhook") }

enum class FilterTest(val wire: String) { Equals("equals"), NotEquals("notEquals"), OneOf("in"), StartsWith("startsWith"), Exists("exists") }

data class WebhookFilter(val path: String = "", val test: FilterTest = FilterTest.Equals, val value: String = "")

/** Why a task cannot be saved yet. */
enum class TaskProblem { Incomplete, Interval, Age, Filter, Keys }

class TaskProblemException(val problem: TaskProblem, /** The filter row at fault, from 1. */ val row: Int = 0) : Exception(problem.name)

/** When a task runs, as the form holds it. Every kind keeps its values while another is chosen. */
data class TaskSchedule(
    val kind: TaskWhen = TaskWhen.Time,
    val time: String = "09:00",
    /** 0 is Sunday. */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
    val runAt: Instant? = null,
    val minutes: String = "15",
    val signature: JsonObject? = null,
    val maxAge: String = "",
    val replayKey: String = "",
    val coalesceKey: String = "",
    val coalesceWindow: String = "",
    val filters: List<WebhookFilter> = emptyList(),
) {
    val intervalMs: Long?
        get() = minutes.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 1 && it.isFinite() && it * 60_000 < Long.MAX_VALUE / 2 }?.let { Math.round(it * 60_000) }

    /**
     * What goes to the server. Untouched webhook options are left out when [opened] was a webhook too,
     * so an edit of the name does not undo what another device changed. [whole] sends them all.
     */
    fun wire(opened: TaskSchedule?, whole: Boolean): JsonObject = when (kind) {
        TaskWhen.Time -> {
            if (!Regex("^([01]?\\d|2[0-3]):[0-5]\\d$").matches(time) || days.isEmpty()) throw TaskProblemException(TaskProblem.Incomplete)
            buildJsonObject {
                put("type", kind.wire)
                put("timeOfDay", time)
                if (days.size < 7) put("weekdays", JsonArray(days.sorted().map(::JsonPrimitive)))
            }
        }
        TaskWhen.Once -> buildJsonObject {
            put("type", kind.wire)
            put("runAt", (runAt ?: throw TaskProblemException(TaskProblem.Incomplete)).toString())
        }
        TaskWhen.Interval -> buildJsonObject {
            put("type", kind.wire)
            put("everyMs", intervalMs ?: throw TaskProblemException(TaskProblem.Interval))
        }
        TaskWhen.Webhook -> webhook(opened, whole)
    }

    private fun webhook(opened: TaskSchedule?, whole: Boolean): JsonObject {
        val age = maxAge.trim().ifEmpty { null }?.let { it.toIntOrNull()?.takeIf { minutes -> minutes in 1..MaxAgeMinutes } ?: throw TaskProblemException(TaskProblem.Age) }
        val window = coalesceWindow.trim().ifEmpty { null }?.let { it.toIntOrNull()?.takeIf { seconds -> seconds in 10..3600 } ?: throw TaskProblemException(TaskProblem.Keys) }
        if (listOf(replayKey, coalesceKey).any { it.isNotBlank() && !isKeyTemplate(it.trim()) }) throw TaskProblemException(TaskProblem.Keys)
        val keysChanged = opened == null || replayKey != opened.replayKey || coalesceKey != opened.coalesceKey || coalesceWindow != opened.coalesceWindow
        return buildJsonObject {
            put("type", kind.wire)
            // The secret itself never came here. Without one in the request the server keeps its own.
            put("signature", signature?.let { JsonObject(it.filterKeys { key -> key == "header" || key == "encoding" || key == "prefix" }) } ?: JsonNull)
            put("maxDeliveryAgeMinutes", age?.let(::JsonPrimitive) ?: JsonNull)
            if (whole || keysChanged) put("dedupe", buildJsonObject {
                if (replayKey.isNotBlank()) put("replayKey", replayKey.trim())
                if (coalesceKey.isNotBlank()) put("coalesceKey", coalesceKey.trim())
                window?.let { put("coalesceWindowSeconds", it) }
            })
            if (whole || filters != opened?.filters) put("filters", JsonArray(filters.mapIndexed { index, filter -> filter.wire(index + 1) }))
        }
    }

    companion object {
        const val MaxAgeMinutes = 24 * 60
        const val MostFilters = 16

        fun of(schedule: JsonObject?): TaskSchedule = when (schedule?.get("type").str()) {
            "once" -> TaskSchedule(TaskWhen.Once, runAt = schedule?.get("runAt").str()?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() })
            "interval" -> TaskSchedule(TaskWhen.Interval, minutes = maxOf(1.0, (schedule?.get("everyMs").long() ?: 60_000) / 60_000.0).let { if (it % 1 == 0.0) it.toLong().toString() else it.toString() })
            "webhook" -> {
                val keys = schedule?.get("dedupe").obj()
                TaskSchedule(
                    TaskWhen.Webhook, signature = schedule?.get("signature").obj(), maxAge = schedule?.get("maxDeliveryAgeMinutes").long()?.toString().orEmpty(),
                    replayKey = keys?.get("replayKey").str().orEmpty(), coalesceKey = keys?.get("coalesceKey").str().orEmpty(), coalesceWindow = keys?.get("coalesceWindowSeconds").long()?.toString().orEmpty(),
                    filters = schedule?.get("filters").arr().orEmpty().mapNotNull { it.obj() }.map { filter ->
                        val test = FilterTest.entries.find { it.wire == filter["op"].str() } ?: FilterTest.Equals
                        WebhookFilter(filter["path"].str().orEmpty(), test, if (test == FilterTest.OneOf) filter["value"].arr().orEmpty().mapNotNull { it.str() }.joinToString() else filter["value"].str().orEmpty())
                    },
                )
            }
            else -> TaskSchedule(
                time = schedule?.get("timeOfDay").str() ?: "09:00",
                days = schedule?.get("weekdays").arr().orEmpty().mapNotNull { it.long()?.toInt() }.toSet().ifEmpty { if (schedule == null) setOf(1, 2, 3, 4, 5) else (0..6).toSet() },
            )
        }

        /** A key needs at least one placeholder of the request, and nothing that only looks like one. */
        fun isKeyTemplate(template: String): Boolean {
            val holes = Regex("\\{\\{([^{}]*)\\}\\}")
            val found = holes.findAll(template).toList()
            val rest = template.replace(holes, "")
            return found.isNotEmpty() && "{{" !in rest && "}}" !in rest &&
                found.all { Regex("(?:(?:body|headers|query)(?:\\.\\s*[^.\\s][^.]*)*|request)").matches(it.groupValues[1].trim()) }
        }

        private fun WebhookFilter.wire(row: Int): JsonObject {
            val at = path.trim()
            if (!Regex("(body|headers|query)(\\.\\s*[^.\\s][^.]*)*").matches(at)) throw TaskProblemException(TaskProblem.Filter, row)
            val list = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (test == FilterTest.OneOf && list.isEmpty()) throw TaskProblemException(TaskProblem.Filter, row)
            return buildJsonObject {
                put("path", at)
                put("op", test.wire)
                if (test == FilterTest.OneOf) put("value", JsonArray(list.map(::JsonPrimitive))) else if (test != FilterTest.Exists) put("value", value)
            }
        }
    }
}

enum class TaskThread(val wire: String) { New("new_thread"), Continue("continue"), Fresh("fresh_session") }

enum class TaskPlaceKind(val wire: String) { Worktree("worktree"), Project("root"), Checkout("existing_worktree") }

/** Everything the form of a scheduled task holds. */
data class TaskDraft(
    val title: String = "",
    val prompt: String = "",
    val projectId: String? = null,
    val threadId: String? = null,
    val model: ModelSelection? = null,
    val schedule: TaskSchedule = TaskSchedule(),
    val thread: TaskThread = TaskThread.New,
    val place: TaskPlaceKind = TaskPlaceKind.Worktree,
    val baseRef: String = "",
    val checkoutPath: String = "",
    val fromRemote: Boolean = true,
    val enabled: Boolean = true,
    val runtimeMode: String = "full-access",
    val sendMode: String = "queue",
    val gate: String = "",
) {
    /** Apply both ends' limits when moving a task. An unknown mode needs a new choice,
     * and an unfamiliar policy can only be used with the most restrictive choice. */
    internal fun allowedMode(ceiling: String?): String? {
        val modes = RuntimeModeChoice.all
        val chosen = modes.indexOfFirst { it.mode == runtimeMode }
        if (chosen < 0) return null
        if (ceiling == null) return runtimeMode
        val limit = modes.indexOfFirst { it.mode == ceiling }
        if (limit < 0) return runtimeMode.takeIf { chosen == 0 }
        return modes[minOf(chosen, limit)].mode
    }

    /** Only user-authored text, timing and permission follow an explicit computer change.
     * A fresh project selection binds the model and workspace on the destination. */
    internal fun portable(ceiling: String?): TaskDraft = TaskDraft(
        title = title, prompt = prompt, enabled = enabled, runtimeMode = allowedMode(ceiling).orEmpty(),
        schedule = with(schedule) { TaskSchedule(kind, time, days, runAt, minutes) },
    )

    internal fun local(pairing: String, commandId: String): ScheduledDraft = ScheduledDraft(
        pairing, commandId, title, prompt, enabled, runtimeMode, schedule.kind.wire,
        schedule.time, schedule.days, schedule.runAt?.toString(), schedule.minutes,
    )

    /** A task that leaves its thread also leaves the shared checkout, so its new threads don't collide there. */
    fun unbound(): TaskDraft = if (threadId == null) this else copy(threadId = null, place = if (place == TaskPlaceKind.Project) TaskPlaceKind.Worktree else place, fromRemote = place == TaskPlaceKind.Project || fromRemote)

    fun inProject(id: String, saved: TaskDraft?): TaskDraft = when {
        id == projectId -> this
        // Back in its own project, the task gets its thread and place back.
        saved != null && saved.projectId == id -> copy(
            projectId = id, threadId = saved.threadId, place = saved.place, baseRef = saved.baseRef, checkoutPath = saved.checkoutPath, fromRemote = saved.fromRemote,
        ).let { if (thread == TaskThread.New) it.unbound() else it }
        else -> unbound().copy(projectId = id, baseRef = "", checkoutPath = "")
    }

    /** As it can still run at [now]: a single run whose time has passed moves on to the next full hour. */
    fun ahead(now: Instant, zone: ZoneId = ZoneId.systemDefault()): TaskDraft =
        if (schedule.kind != TaskWhen.Once || schedule.runAt?.isAfter(now) == true) this else copy(schedule = schedule.copy(runAt = nextFullHour(now, zone)))

    companion object {
        fun of(task: JsonObject): TaskDraft {
            val place = task["workspaceStrategy"].obj()
            val kind = TaskPlaceKind.entries.find { it.wire == place?.get("type").str() } ?: TaskPlaceKind.Worktree
            return TaskDraft(
                title = task["title"].str().orEmpty(), prompt = task["prompt"].str().orEmpty(), projectId = task["projectId"].str(), threadId = task["threadId"].str(),
                model = task["modelSelection"]?.let { runCatching { WireJson.decodeFromJsonElement(ModelSelection.serializer(), it) }.getOrNull() },
                schedule = TaskSchedule.of(task["schedule"].obj()),
                thread = TaskThread.entries.find { it.wire == task["threadMode"].str() } ?: if (task["threadId"].str() == null) TaskThread.New else TaskThread.Continue,
                place = kind, baseRef = place?.get("baseRef").str().orEmpty(), checkoutPath = place?.get("worktreePath").str().orEmpty(),
                fromRemote = if (kind == TaskPlaceKind.Worktree) place?.get("startFromOrigin").bool() ?: false else true,
                enabled = task["enabled"].bool() != false, runtimeMode = task["runtimeMode"].str() ?: "full-access", sendMode = task["sendMode"].str() ?: "queue", gate = task["gateScript"].str().orEmpty(),
            )
        }
    }
}

/** A local draft is never a server task. Opening it still requires a destination and a tap on Create. */
internal fun ScheduledDraft.reopen(): TaskDraft? {
    val type = TaskWhen.entries.find { it.wire == kind } ?: return null
    if (days.isEmpty() || days.any { it !in 0..6 }) return null
    val instant = runAt?.let { runCatching { Instant.parse(it) }.getOrNull() ?: return null }
    return TaskDraft(
        title = title, prompt = prompt, enabled = enabled, runtimeMode = runtimeMode,
        schedule = TaskSchedule(type, time, days, instant, minutes),
    )
}

/** The request that saves [draft]. [task] is the task as it was opened, [live] as it is now. A new one sent again with the same [commandId] is still one task. */
fun taskRequest(draft: TaskDraft, task: JsonObject?, live: JsonObject?, model: ModelSelection, runtimeMode: String, baseRef: String, threadModes: Boolean, gates: Boolean, commandId: String): JsonObject {
    val opened = task?.let(TaskDraft::of)
    if (draft.title.isBlank() || draft.prompt.isBlank() || draft.projectId == null || (draft.place == TaskPlaceKind.Checkout && draft.checkoutPath.isBlank())) throw TaskProblemException(TaskProblem.Incomplete)
    // Nothing can be kept once the task is no longer the webhook it was opened as.
    val liveKind = live?.get("schedule").obj()?.get("type").str()
    val whole = liveKind != null && !(opened?.schedule?.kind == TaskWhen.Webhook && liveKind == TaskWhen.Webhook.wire)
    val schedule = if (draft.schedule.kind == TaskWhen.Webhook && liveKind == TaskWhen.Webhook.wire) draft.schedule.copy(signature = live?.get("schedule").obj()?.get("signature").obj()) else draft.schedule
    val sent = schedule.wire(opened?.schedule?.takeIf { it.kind == TaskWhen.Webhook }, whole)
    return buildJsonObject {
        if (task != null) {
            put("id", task["id"] ?: JsonNull)
            put("requireExisting", true)
        } else put("commandId", commandId)
        put("title", draft.title.trim())
        put("prompt", draft.prompt.trim())
        put("projectId", draft.projectId)
        put("modelSelection", WireJson.encodeToJsonElement(ModelSelection.serializer(), model))
        put("schedule", sent)
        put("enabled", draft.enabled)
        put("threadId", draft.threadId?.let(::JsonPrimitive) ?: JsonNull)
        if (draft.threadId == null && opened?.threadId != null) put("unbindThread", true)
        if (threadModes) put("threadMode", draft.thread.wire)
        if (draft.sendMode != (opened?.sendMode ?: "queue")) put("sendMode", draft.sendMode)
        put("workspaceStrategy", buildJsonObject {
            put("type", draft.place.wire)
            when (draft.place) {
                TaskPlaceKind.Worktree -> { put("baseRef", baseRef); put("startFromOrigin", draft.fromRemote) }
                TaskPlaceKind.Checkout -> put("worktreePath", draft.checkoutPath.trim())
                TaskPlaceKind.Project -> Unit
            }
        })
        put("runtimeMode", runtimeMode)
        put("interactionMode", task?.get("interactionMode").str() ?: "default")
        if (gates) put("gateScript", draft.gate.trim().ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull)
        put("creationSource", task?.get("creationSource").str() ?: "mobile")
    }
}

/** The next full hour on this phone's clock, also where that clock has just been changed. */
fun nextFullHour(now: Instant, zone: ZoneId): Instant {
    val next = now.atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant().plus(1, ChronoUnit.HOURS)
    return if (Duration.between(now, next).isNegative || next == now) next.plus(1, ChronoUnit.HOURS) else next
}

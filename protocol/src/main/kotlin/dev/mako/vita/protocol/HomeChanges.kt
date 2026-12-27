package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One change to a thread: what is sent, and what its row looks like until the server answers.
 */
sealed class ThreadChange(val type: String) {
    protected open fun JsonObjectBuilder.fields() = Unit
    val fields: JsonObject get() = buildJsonObject { fields() }

    /** The row with this change, or the row itself while the server might still refuse it. */
    abstract fun apply(row: ThreadShell, now: Long, accepted: Boolean = false): ThreadShell

    data object Settle : ThreadChange("thread.settle") {
        override fun apply(row: ThreadShell, now: Long, accepted: Boolean): ThreadShell {
            if (!accepted && (row.pendingRuntimeRequest != null || row.status in setOf("preparing", "queued", "starting", "running", "waiting"))) return row
            return row.copy(
                pendingRuntimeRequest = null,
                settledOverride = "settled",
                settledAt = row.settledAt.takeIf { row.settledOverride == "settled" } ?: now,
                unsettledAt = if (row.activeOrderKey == null) row.unsettledAt else null,
                activeOrderKey = null, activeOrderAt = null,
                pinnedAt = null, pinOrderKey = null,
                snoozedAt = null, snoozedUntil = null,
            )
        }
    }

    /** [restore] puts back the place an undone settle cleared. Without it the thread goes to the top. */
    data class Unsettle(val restore: Restore? = null) : ThreadChange("thread.unsettle") {
        data class Restore(val unsettledAt: Long?)

        override fun JsonObjectBuilder.fields() {
            put("reason", "user")
            if (restore != null) if (restore.unsettledAt == null) put("restoreUnsettledAt", JsonNull) else put("restoreUnsettledAt", wireTime(restore.unsettledAt))
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(
            settledOverride = "active",
            settledAt = null,
            unsettledAt = if (row.settledOverride == "active") row.unsettledAt else if (restore == null) now else restore.unsettledAt,
        )
    }

    data class Snooze(val until: Long) : ThreadChange("thread.snooze") {
        override fun JsonObjectBuilder.fields() {
            put("snoozedUntil", wireTime(until))
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean): ThreadShell {
            val asks = row.pendingRuntimeRequest != null && row.pendingRuntimeRequest.kind != "user_input"
            if (!accepted && (asks || row.status in setOf("preparing", "queued", "starting")) || until <= now) return row
            return row.copy(snoozedUntil = until, snoozedAt = now)
        }
    }

    data object Unsnooze : ThreadChange("thread.unsnooze") {
        override fun JsonObjectBuilder.fields() {
            put("reason", "user")
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(snoozedUntil = null, snoozedAt = null)
    }

    data class Pin(val orderKey: String?) : ThreadChange("thread.pin") {
        override fun JsonObjectBuilder.fields() {
            if (orderKey != null) put("orderKey", orderKey)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean): ThreadShell {
            val pinned = row.copy(
                pinnedAt = row.pinnedAt ?: now,
                pinOrderKey = if (row.pinnedAt == null) orderKey else row.pinOrderKey,
                snoozedUntil = null, snoozedAt = null,
            )
            return if (row.settledOverride == "settled") pinned.copy(settledOverride = "active", settledAt = null, unsettledAt = now) else pinned
        }
    }

    data object Unpin : ThreadChange("thread.unpin") {
        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(pinnedAt = null, pinOrderKey = null)
    }

    data class ReorderPin(val orderKey: String) : ThreadChange("thread.pin.reorder") {
        override fun JsonObjectBuilder.fields() {
            put("orderKey", orderKey)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(pinOrderKey = orderKey)
    }

    data class ReorderActive(val orderKey: String) : ThreadChange("thread.active.reorder") {
        override fun JsonObjectBuilder.fields() {
            put("orderKey", orderKey)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(activeOrderKey = orderKey, activeOrderAt = now)
    }

    data class AutoSettle(val enabled: Boolean) : ThreadChange("thread.auto-settle.set") {
        override fun JsonObjectBuilder.fields() {
            put("enabled", enabled)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) =
            row.copy(autoSettleDisabledAt = if (enabled) null else row.autoSettleDisabledAt ?: now)
    }

    data class Rename(val title: String) : ThreadChange("thread.metadata.update") {
        override fun JsonObjectBuilder.fields() {
            put("title", title)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(title = title)
    }

    data object RegenerateTitle : ThreadChange("thread.metadata.update") {
        override fun JsonObjectBuilder.fields() {
            put("regenerateTitle", true)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row
    }

    data object MarkUnread : ThreadChange("thread.mark-unread") {
        override fun apply(row: ThreadShell, now: Long, accepted: Boolean): ThreadShell {
            val completed = row.latestRunCompletedAt
            if (row.lastVisitedAt == null || completed == null) return row
            val unread = row.copy(lastVisitedAt = completed - 1)
            // A snooze that is over ends here, or the row would say "Woke" again.
            return if (row.snoozedUntil != null && row.snoozedUntil <= now) unread.copy(snoozedUntil = null, snoozedAt = null) else unread
        }
    }

    data class Visit(val at: Long, val opened: Boolean = false) : ThreadChange("thread.visit") {
        override fun JsonObjectBuilder.fields() {
            put("visitedAt", wireTime(at))
            if (opened) put("opened", true)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(lastVisitedAt = maxOf(at, row.lastVisitedAt ?: at))
    }

    /** [expected] is the group the user saw. The server refuses when the thread has left it since. */
    data class SetGroup(val group: ThreadGroup?, val expected: ThreadGroup?) : ThreadChange("thread.group.set") {
        override fun JsonObjectBuilder.fields() {
            put("group", group?.let { WireJson.encodeToJsonElement(ThreadGroup.serializer(), it) } ?: JsonNull)
            put("expectedGroup", expected?.let { WireJson.encodeToJsonElement(ThreadGroup.serializer(), it) } ?: JsonNull)
        }

        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(group = group)
    }

    data object Archive : ThreadChange("thread.archive") {
        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = if (!accepted && row.runningSubagentCount > 0) row else row.copy(archivedAt = now)
    }

    data object Unarchive : ThreadChange("thread.unarchive") {
        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(archivedAt = null)
    }

    /** Hidden like an archived thread, because the server can still refuse. */
    data object Delete : ThreadChange("thread.delete") {
        override fun apply(row: ThreadShell, now: Long, accepted: Boolean) = row.copy(archivedAt = now)
    }

    companion object {
        /** Reads back a change that waits on this phone, or null for anything else in the outbox. */
        fun queued(payload: JsonObject): ThreadChange? = when (payload["type"].str()) {
            "thread.settle" -> Settle
            "thread.unsettle" -> Unsettle(
                if ("restoreUnsettledAt" in payload) Unsettle.Restore(payload["restoreUnsettledAt"].str()?.let { java.time.Instant.parse(it).toEpochMilli() }) else null,
            )
            "thread.snooze" -> payload["snoozedUntil"].str()?.let { Snooze(java.time.Instant.parse(it).toEpochMilli()) }
            "thread.unsnooze" -> Unsnooze
            else -> null
        }
    }
}

/**
 * The thread's work and every decision about where it lists, as the user saw them. A change made
 * offline is only sent if this still holds. A rename or a visit does not matter to it.
 */
fun ThreadShell.seenState(): String = listOf(
    latestRunId, status, itemCount, pendingRuntimeRequest?.id, settledOverride, settledAt, unsettledAt, snoozedUntil, snoozedAt, pinnedAt,
    pinOrderKey, activeOrderKey,
).joinToString("|")

/** Whether a change queued offline still makes sense for the thread as the server has it now. */
fun stillApplies(payload: JsonObject, seen: String, row: ThreadShell?, now: Long): Boolean {
    if (row == null || row.seenState() != seen) return false
    val change = ThreadChange.queued(payload) ?: return true
    return change.apply(row, now) != row
}

enum class Undoable { Settle, Snooze, Unpin, Archive }

/** The steps that put a thread back exactly where it was, in the order the server accepts them. */
fun undoPlan(action: Undoable, before: ThreadShell, now: Long, child: ChildRequest? = null): List<ThreadChange> {
    val slept = before.snoozedUntil?.takeIf { before.isSnoozed(now, child) }?.let { ThreadChange.Snooze(it) }
    val pin = ThreadChange.Pin(before.pinOrderKey)
    return when (action) {
        Undoable.Snooze -> listOf(slept ?: ThreadChange.Unsnooze)
        Undoable.Archive -> listOf(ThreadChange.Unarchive)
        // Pinning clears a snooze on the server, so the snooze goes last.
        Undoable.Unpin -> listOfNotNull(pin, slept)
        // A pinned thread cannot be reordered in Active, so that place goes before the pin.
        Undoable.Settle -> listOfNotNull(
            ThreadChange.Unsettle(ThreadChange.Unsettle.Restore(before.unsettledAt)),
            before.activeOrderKey?.let { ThreadChange.ReorderActive(it) },
            pin.takeIf { before.pinnedAt != null },
            slept,
        )
    }
}

/** What each bulk action would reach among the selected threads. */
class BulkActions(threads: List<HomeThread>, now: Long, queued: Set<String>, mayOperate: (String) -> Boolean, mayTriage: (String) -> Boolean) {
    private val triage = threads.filter { mayTriage(it.environmentId) }
    private val operate = threads.filter { mayOperate(it.environmentId) }
    val settle = triage.filter { it.shell.settledOverride != "settled" }
    val unsettle = triage.filter { it.shell.settledOverride == "settled" && it.key !in queued }
    val snooze = triage.filter { it.shell.snoozeRefusal(now, it.child) == null }
    val wake = triage.filter { it.shell.isSnoozed(now, it.child) }
    val pin = operate.filter { it.shell.pinnedAt == null }
    val unpin = operate.filter { it.shell.pinnedAt != null }
    val retitle = operate.filter { it.shell.titleRegeneration == null }
    val read = operate.filter { it.shell.canMarkRead(now, it.child) }
    val unread = operate.filter { it.shell.canMarkUnread }
    val archive = operate.filter { it.shell.canArchive }
    val delete = operate

    /** Settle first, then its opposite. */
    val primary: List<HomeThread> get() = settle.ifEmpty { unsettle }
    val wakes: Boolean = threads.isNotEmpty() && wake.size == threads.size
}

private val controls = Regex("\\p{Cc}")

/** A group name the server accepts, or null when nothing is left of it. */
fun groupName(raw: String): String? =
    raw.replace(controls, " ").trim().take(80).let { if (it.isNotEmpty() && it.last().isSurrogate() && it.last().isHighSurrogate()) it.dropLast(1) else it }.trim().ifEmpty { null }

/** The groups a thread can join, by name. A group whose threads have all settled is left out. */
fun joinableGroups(threads: List<HomeThread>): List<ThreadGroup> = threads.filter { it.shell.group != null }.groupBy { it.shell.group!!.id }.values
    .filter { members -> members.any { it.shell.settledOverride != "settled" } }
    .map { members -> (members.find { it.shell.group!!.icon != null } ?: members[0]).shell.group!! }
    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

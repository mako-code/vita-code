package dev.mako.vita.code.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Local, never runnable. Deliberately no project, thread, model, paths, scripts or webhook options.
 * The command ID survives an interrupted save so a retry cannot create a second task. */
@Serializable
data class ScheduledDraft(
    val pairing: String,
    val commandId: String,
    val title: String,
    val prompt: String,
    val enabled: Boolean,
    val runtimeMode: String,
    val kind: String,
    val time: String,
    val days: Set<Int>,
    val runAt: String?,
    val minutes: String,
)

/** Only the scheduled task editor writes here. No sender observes this file. */
class ScheduledDrafts internal constructor(
    private val vault: Vault,
    private val scope: CoroutineScope,
    private val paired: (String) -> Boolean,
) {
    private val records = MutableStateFlow<List<ScheduledDraft>?>(null)
    val all = records.asStateFlow()
    private val writing = Mutex()
    private var later: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            val kept = vault.await(Name, Format)
            records.value = (kept as? Kept.Some)?.value.orEmpty()
        }
    }

    /** Never write a partial view over a locked file. The editor waits for the initial read. */
    @Synchronized fun keep(draft: ScheduledDraft) {
        if (!paired(draft.pairing)) return
        val before = checkNotNull(records.value)
        if (before.firstOrNull { it.commandId == draft.commandId } == draft) return
        records.value = listOf(draft) + before.filterNot { it.commandId == draft.commandId }
        later?.cancel()
        later = scope.launch(Dispatchers.IO) { delay(200); flush() }
    }

    @Synchronized fun remove(pairing: String, commandId: String) {
        change { it.pairing == pairing && it.commandId == commandId }
    }

    internal suspend fun retain(pairings: Set<String>) {
        all.filterNotNull().first()
        synchronized(this) { change { it.pairing !in pairings && !paired(it.pairing) } }
    }

    private fun change(drop: (ScheduledDraft) -> Boolean) {
        val before = records.value ?: return
        val after = before.filterNot(drop)
        if (after.size == before.size) return
        records.value = after
        finishWriting(force = true)
    }

    /** Do not leave a debounce timer running when the editor or the activity goes away. */
    @Synchronized fun finishWriting(force: Boolean = false) {
        if (!force && later?.isActive != true) return
        later?.cancel()
        later = null
        scope.launch(Dispatchers.IO) { flush() }
    }

    suspend fun flush() = withContext(Dispatchers.IO) {
        writing.withLock {
            if (records.value == null) return@withLock
            // A retry after storage becomes available must read the latest values, including deletions.
            vault.save(Name, Format) { checkNotNull(records.value) }
        }
    }

    private companion object {
        const val Name = "scheduled-drafts"
        val Format = ListSerializer(ScheduledDraft.serializer())
    }
}

package dev.mako.vita.code.data

import dev.mako.vita.protocol.WorkflowEdit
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

sealed interface PairedDraft {
    val pairing: String
    val draftId: String
}

/** Local, never runnable. Deliberately no project, thread, model, paths, scripts or webhook options.
 * The command ID survives an interrupted save so a retry cannot create a second task. */
@Serializable
data class ScheduledDraft(
    override val pairing: String,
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
) : PairedDraft {
    override val draftId get() = commandId
}

class ScheduledDrafts internal constructor(vault: Vault, scope: CoroutineScope, paired: (String) -> Boolean) :
    PairedDrafts<ScheduledDraft>(vault, scope, paired, "scheduled-drafts", ScheduledDraft.serializer(), portable = true)

/** Keep the exact source the user started from, even if the computer has since changed the file. */
@Serializable
data class WorkflowDraft(override val pairing: String, override val draftId: String, val edit: WorkflowEdit) : PairedDraft

class WorkflowDrafts internal constructor(vault: Vault, scope: CoroutineScope, paired: (String) -> Boolean) :
    PairedDrafts<WorkflowDraft>(vault, scope, paired, "workflow-drafts", WorkflowDraft.serializer())

/** Each editor has its own encrypted list. No sender observes these files. */
sealed class PairedDrafts<T : PairedDraft>(
    private val vault: Vault,
    private val scope: CoroutineScope,
    private val paired: (String) -> Boolean,
    val name: String,
    serializer: KSerializer<T>,
    /** A task may move to another computer. A workflow stays with the pairing that supplied its source. */
    private val portable: Boolean = false,
) {
    private val format = ListSerializer(serializer)
    private val records = MutableStateFlow<List<T>?>(null)
    val all = records.asStateFlow()
    private val writing = Mutex()
    private var later: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            val kept = vault.await(name, format)
            records.value = (kept as? Kept.Some)?.value.orEmpty()
        }
    }

    /** Never write a partial view over a locked file. The editor waits for the initial read. */
    @Synchronized fun keep(draft: T) {
        if (!paired(draft.pairing)) return
        val before = checkNotNull(records.value)
        fun same(it: T) = it.draftId == draft.draftId && (portable || it.pairing == draft.pairing)
        if (before.firstOrNull(::same) == draft) return
        records.value = listOf(draft) + before.filterNot(::same)
        later?.cancel()
        later = scope.launch(Dispatchers.IO) { delay(200); flush() }
    }

    @Synchronized fun remove(pairing: String, draftId: String) {
        change { it.pairing == pairing && it.draftId == draftId }
    }

    /** Only the exact version reviewed on Home. A missing receipt is resolved in the issue editor. */
    @Synchronized fun discardIfUnchanged(shown: T): Boolean {
        if (shown is LocalIssue && shown.draft.unconfirmed) return false
        if (!paired(shown.pairing) || records.value?.any { it === shown } != true) return false
        change { it === shown }
        return true
    }

    internal suspend fun retain(pairings: Set<String>) {
        all.filterNotNull().first()
        synchronized(this) { change { it.pairing !in pairings && !paired(it.pairing) } }
    }

    private fun change(drop: (T) -> Boolean) {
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
            if (records.value == null) return@withLock false
            // A retry after storage becomes available must read the latest values, including deletions.
            vault.save(name, format) { checkNotNull(records.value) }
        }
    }
}

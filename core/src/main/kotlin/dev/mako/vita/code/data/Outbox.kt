package dev.mako.vita.code.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import dev.mako.vita.code.ui.play.grow.GrowthStore
import dev.mako.vita.protocol.ComposerWords
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.LogPlace
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.current
import dev.mako.vita.protocol.threadGroupsEnabled
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.isCompactCommand
import dev.mako.vita.protocol.launchFields
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.messageFields
import dev.mako.vita.protocol.backgroundWorkRefused
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.rebindRecords
import dev.mako.vita.protocol.stillApplies
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.titleSeed
import dev.mako.vita.protocol.trimMessage
import dev.mako.vita.protocol.wireText
import dev.mako.vita.protocol.withAttachmentPrompt
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A message as it was written. It becomes a request only when it is sent, since its files upload first. */
@Serializable
data class OutgoingMessage(
    val messageId: String = UUID.randomUUID().toString(),
    val text: String,
    val files: List<DraftFile> = emptyList(),
    val records: List<JsonObject> = emptyList(),
    val model: ModelSelection? = null,
    val runtimeMode: String? = null,
    val plan: Boolean = false,
    val mode: SendMode? = null,
    val freshSession: Boolean = false,
    /** Summarizes a long idle conversation first, so the agent does not load all of it again. */
    val compactFirst: Boolean = false,
    /** False for commands the app writes itself. They never turn up in the composer. */
    val restorable: Boolean = true,
    /** Written where nobody sees which model and mode the thread has, as in the shade, so it changes none of them. */
    val asItIs: Boolean = false,
    /** Set when the message starts a thread. */
    val place: TaskPlace? = null,
    /** How it was written, for the pets alone. */
    val ways: Set<How> = emptySet(),
    /** Written before the computer had said what it offers. The model is a wish then. */
    val unsettled: Boolean = false,
    /** Local preference for an offline task. A configured default outranks this, never the explicit choice. */
    val lastModel: ModelSelection? = null,
)

/** Every entry in a return shares the first entry's ID and destination. */
@Serializable
data class DraftReturn(
    val id: String,
    val reason: DraftNote?,
    val task: Boolean,
    val place: TaskPlace?,
    /** The editor already has the words, but the vault is still retrying its write. */
    @Transient internal val inEditor: Boolean = false,
)

@Serializable
data class Outgoing(
    val id: String = UUID.randomUUID().toString(),
    val environmentId: String,
    /** Work on one thread goes out in order. Threads never wait for each other. */
    val threadId: String,
    val method: String,
    val payload: JsonObject,
    val createdAt: Long = System.currentTimeMillis(),
    /** Set once the server refused it. It then waits for the user instead of being sent again. */
    val refusal: String? = null,
    /** Held while the user decides whether to delete it. */
    val held: Boolean = false,
    val message: OutgoingMessage? = null,
    /** How the thread looked when the user decided. The change is dropped if the thread has moved on since. */
    val seen: String? = null,
    /** It went out at least once, so the server may have taken it even though no reply came. */
    val attempted: Boolean = false,
    /** The project of the thread a message goes to. Once somebody has deleted the thread, nothing else says it. */
    val projectId: String? = null,
    /** The phone must never send a message once a return has started, even after a restart. */
    val returning: DraftReturn? = null,
    /** Where the computer wrote it down, once it has taken it. */
    @Transient val taken: LogPlace? = null,
    @Transient val saving: Boolean = false,
    @Transient internal val needsScreen: Boolean = false,
) {
    val blocked: Boolean get() = held || saving || returning != null || needsScreen

    /** A background wake can resume ordinary text. No launches, uploads, agent commands or explicit compaction. */
    val backgroundMessage: Boolean get() = message != null && message.restorable && message.place == null &&
        message.files.isEmpty() && message.records.isEmpty() && !message.compactFirst &&
        message.text.isNotBlank() && !message.text.trimStart().startsWith("/")
    val type: String get() = if (message != null) "message.dispatch" else payload["type"].str() ?: method
    val startsThread: Boolean get() = message?.place != null
}

/** Where unsent work is kept between starts. */
internal interface OutboxStore {
    /** What is saved. Where it can't be read now, this waits until it can. */
    suspend fun read(): List<Outgoing>
    fun write(entries: List<Outgoing>)

    /** Writes what [entries] gives by then and never throws: what the phone does not take now is written as soon as it can be. */
    fun save(entries: () -> List<Outgoing>): Boolean {
        write(entries())
        return true
    }
}

private class VaultOutboxStore(private val vault: Vault) : OutboxStore {
    private val serializer = ListSerializer(Outgoing.serializer())

    override suspend fun read() = (vault.await(FileName, serializer) as? Kept.Some)?.value.orEmpty()
    override fun write(entries: List<Outgoing>) = vault.write(FileName, serializer, entries)
    override fun save(entries: () -> List<Outgoing>) = vault.save(FileName, serializer, entries)

    private companion object {
        const val FileName = "outbox"
    }
}

/**
 * Validate before changing modes or uploading. Read again at each dispatch, including after a
 * compact command or a reconnect, without rebuilding the catalog when nothing has changed.
 */
fun EnvironmentConnection.checkedModel(model: ModelSelection, projectId: String?): () -> ModelSelection {
    fun current(): ServerConfig {
        if (!configReady.value) throw IOException()
        return config.value ?: throw IOException()
    }
    fun check(config: ServerConfig): ModelSelection {
        val catalog = ModelCatalog.of(config, projectId, null)
        // Keep the precise cause on the receipt. A saved draft outlives this account's sign-in state.
        catalog.problem(model)?.let { throw UploadRefusedException(it, DraftNote(DraftNote.Kind.MessageReturned)) }
        return catalog.normalize(model)
    }
    val before = current()
    val chosen = check(before)
    return { current().let { if (it === before) chosen else check(it) } }
}

/**
 * Work that must reach a server even if the phone is offline now. It is saved before anything is
 * sent, survives a restart, and keeps its command id on every attempt, which the server uses to
 * recognise a request whose reply was lost.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Outbox internal constructor(
    private val store: OutboxStore,
    private val find: (String) -> EnvironmentConnection?,
    private val scope: CoroutineScope,
    private val drafts: Drafts,
    /** Null only where no message with files is ever sent. */
    private val uploads: Uploads?,
    /** A machine as long as it is saved, and the new one when it is added again. */
    private val current: (String) -> Flow<EnvironmentConnection?> = { id -> flow { while (true) { emit(find(id)); delay(1_000) } }.distinctUntilChanged() },
    private val growth: GrowthStore? = null,
    backgroundStart: Boolean = false,
) {
    constructor(vault: Vault, environments: Environments, scope: CoroutineScope, drafts: Drafts, uploads: Uploads, growth: GrowthStore, backgroundStart: Boolean) :
        this(VaultOutboxStore(vault), environments::find, scope, drafts, uploads, { id -> environments.connections.map { all -> all?.find { it.id == id } }.distinctUntilChanged() }, growth, backgroundStart)

    private val _entries = MutableStateFlow<List<Outgoing>>(emptyList())
    private val _sending = MutableStateFlow<Set<String>>(emptySet())
    private val _delivered = MutableStateFlow<List<Outgoing>>(emptyList())
    val entries: StateFlow<List<Outgoing>> = _entries.asStateFlow()

    /** Ids on their way to a server right now. */
    val sending: StateFlow<Set<String>> = _sending.asStateFlow()

    /** Messages a server took that its thread has not shown yet. */
    val delivered: StateFlow<List<Outgoing>> = _delivered.asStateFlow()

    @Volatile private var waitingForScreen = backgroundStart

    /** A worker or a widget can start the process long before an activity. */
    fun screenShown() {
        waitingForScreen = false
        _entries.update { list -> if (list.none { it.needsScreen }) list else list.map { it.copy(needsScreen = false) } }
    }

    private val writes = Mutex()
    private val returns = Mutex()
    private val claim = Any()
    private val senders = ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val refused = ConcurrentHashMap<String, String>()
    private val loaded = CompletableDeferred<Unit>()
    suspend fun awaitLoaded() = loaded.await()
    val idle: Boolean get() = loaded.isCompleted && entries.value.isEmpty() && _sending.value.isEmpty()

    init {
        scope.launch(Dispatchers.IO) {
            load()
            retryReturns()
            launch {
                // A failed vault write is retried by the vault, including when the user taps Try now.
                drafts.storage.collect { trouble ->
                    if ("drafts" !in trouble.unsaved && "drafts" !in trouble.waiting) retryReturns()
                }
            }
            // Files are cleared away only when all that could use them was read.
            if (drafts.whole) drafts.files.sweep(drafts.filesInUse() + _entries.value.flatMap { entry -> entry.message?.files.orEmpty().map { it.file } })
            entries.map { list -> list.filter { it.refusal == null }.map { it.environmentId to it.threadId }.toSet() }
                .distinctUntilChanged()
                .collect { lanes -> lanes.forEach(::ensureSender) }
        }
    }

    private suspend fun load() {
        val previous = store.read()
        // The outbox can be one write behind the draft, even if the vault was locked on startup.
        drafts.awaitWhole()
        var saved = previous.filterNot(drafts::wasReturned)
        // An interrupted rewind or deletion is not consent to send. Return it to the editor.
        for (old in saved.filter { it.held && it.returning == null && it.message != null }) {
            saved = saved.markReturn(old, DraftReturn(old.id, DraftNote(DraftNote.Kind.MessageReturned), old.startsThread, old.message?.place))
        }
        val restored = if (waitingForScreen) saved.map { it.copy(needsScreen = !it.backgroundMessage) } else saved
        _entries.update { now -> restored.filter { old -> now.none { it.id == old.id } } + now }
        if (!waitingForScreen) screenShown()
        returns.withLock {
            loaded.complete(Unit)
            if (previous == saved || persist()) drafts.trimReceipts(entries.value)
        }
    }

    fun forThread(environmentId: String, threadId: String): Flow<List<Outgoing>> =
        entries.map { list -> list.filter { it.environmentId == environmentId && it.threadId == threadId } }.distinctUntilChanged()

    /** Messages the thread itself does not show yet: waiting, on their way, or just accepted. */
    fun unseen(environmentId: String, threadId: String): Flow<List<Outgoing>> = combine(entries, delivered) { _, _ ->
        // One that is taken is in both for a moment. Read in this order it is never in neither.
        val waiting = entries.value
        // Reserving a return blocks the sender immediately, but the chat must still have its
        // first message until the draft exists. Otherwise it can open an empty task mid-write.
        (delivered.value + waiting).filter {
            it.environmentId == environmentId && it.threadId == threadId && it.message != null && it.returning?.inEditor != true
        }
    }.distinctUntilChanged()

    /**
     * A chat can show the message before its dispatch has returned. Check the latest snapshot
     * when the receipt arrives as well as when the thread changes. In a long conversation a
     * partial snapshot may already have moved past the message.
     */
    suspend fun followPassed(environmentId: String, threadId: String, states: Flow<ThreadState>) = withContext(Dispatchers.Default) {
        delivered.map { list -> list.filter { it.environmentId == environmentId && it.threadId == threadId } }
            .distinctUntilChanged().collectLatest { mine ->
                if (mine.isEmpty()) return@collectLatest
                // The newest messages usually contain the answer. Index the receipts, not the whole chat.
                val byMessage = mine.associate { it.message?.messageId to it.id }
                states.collect { state ->
                    val shown = HashSet<String>()
                    for (entry in mine) if (entry.taken?.let { state.passed(it) } == true) shown.add(entry.id)
                    for (index in state.messages.indices.reversed()) {
                        if (shown.size == mine.size) break
                        byMessage[state.messages[index].id]?.let { shown.add(it) }
                    }
                    // Match local deliveries. Another thread can have the same server message ID.
                    if (shown.isNotEmpty()) _delivered.update { all -> all.filterNot { it.id in shown } }
                }
            }
    }

    /** In a new log everything from the one before was said. */
    private fun ThreadState.passed(place: LogPlace): Boolean =
        partial && if (eventLogId == place.log) sequence >= place.sequence else live && eventLogId != null && place.log != null

    /** Why the message of the entry [id] was refused in this run. It has left the outbox by then, and is back in its draft. */
    fun refusalOf(id: String): String? = refused[id]

    /** New tasks that have not reached their machine. */
    val tasks: Flow<List<Outgoing>> = entries.map { list -> list.filter { it.startsThread && it.returning == null } }.distinctUntilChanged()

    /** Queues an orchestration command. Returns once it is safely stored. */
    suspend fun command(environmentId: String, threadId: String, type: String, fields: JsonObject): Outgoing {
        val id = UUID.randomUUID().toString()
        val payload = JsonObject(
            mapOf("type" to JsonPrimitive(type), "commandId" to JsonPrimitive(id), "threadId" to JsonPrimitive(threadId)) + fields,
        )
        return add(Outgoing(id, environmentId, threadId, Dispatch, payload))
    }

    private fun outgoing(environmentId: String, threadId: String, message: OutgoingMessage, held: Boolean) = Outgoing(
        held = held, environmentId = environmentId, threadId = threadId,
        projectId = find(environmentId)?.shell?.value?.threads?.get(threadId)?.projectId,
        method = if (message.place == null) Dispatch else Launch, payload = JsonObject(emptyMap()), message = message,
    )

    /** A held message waits for [hold] and goes back to drafts after a restart. */
    suspend fun send(environmentId: String, threadId: String, message: OutgoingMessage, held: Boolean = false): Outgoing =
        add(outgoing(environmentId, threadId, message, held))

    /** A refusal can arrive on the same frame as a tap on Send. Either the return takes
     * the live editor or it takes the queued follow-up, never both or neither. */
    suspend fun sendFromDraft(environmentId: String, threadId: String, message: OutgoingMessage, draft: Draft): Boolean {
        val entry = outgoing(environmentId, threadId, message, held = false)
        val left = draft.gapsIn(message.text)
        synchronized(claim) {
            if (draft.ended || _entries.value.any { it.environmentId == environmentId && it.threadId == threadId && it.returning?.task == true }) return false
            draft.clear()
            _entries.update { it + entry.copy(saving = true) }
        }
        return try {
            keep(entry) { error ->
                draft.giveBack(message.text, message.files, message.records, DraftNote(DraftNote.Kind.Said, error.message.orEmpty()), left)
                draft.freshSession = message.freshSession
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Throws when the entry could not be saved, and then forgets it. */
    suspend fun add(entry: Outgoing): Outgoing {
        _entries.update { it + entry.copy(saving = true) }
        keep(entry)
        return entry
    }

    // Visible immediately, but the sender may take it only after this exact entry is durable.
    private suspend fun keep(entry: Outgoing, rollback: (IOException) -> Unit = {}) = withContext(NonCancellable) {
        try {
            withTimeoutOrNull(ReadWaitMs) { loaded.await() } ?: throw IOException("The messages from before can't be read now")
            withContext(Dispatchers.IO) {
                writes.withLock {
                    store.write(_entries.value.filter { !it.saving || it.id == entry.id }.map { if (it.id == entry.id) it.copy(saving = false) else it })
                    _entries.update { list -> list.map { if (it.id == entry.id) it.copy(saving = false) else it } }
                }
            }
        } catch (error: Exception) {
            val failure = IOException(ComposerWords.current.messageNotSaved(), error)
            rollback(failure)
            _entries.update { list -> list.filter { it.id != entry.id } }
            throw failure
        }
    }

    suspend fun remove(id: String) {
        _entries.update { list -> list.filter { it.id != id } }
        persist()
    }

    private suspend fun removeAll(gone: List<Outgoing>) {
        val ids = gone.mapTo(HashSet()) { it.id }
        _entries.update { list -> list.filter { it.id !in ids } }
        persist()
    }

    /** What was written for the thread that [entry] starts. Without that thread there is nowhere for it to go. */
    private fun after(entry: Outgoing): List<Outgoing> =
        if (!entry.startsThread) emptyList() else _entries.value.filter { it.id != entry.id && it.environmentId == entry.environmentId && it.threadId == entry.threadId }

    suspend fun hold(id: String, held: Boolean) {
        _entries.update { list -> list.map { if (it.id == id && it.returning == null) it.copy(held = held) else it } }
        persist()
    }

    /**
     * Takes an unsent message back into the composer. Returns the draft it went to, or null when it
     * is already on its way.
     */
    suspend fun recall(id: String): Draft? {
        val entry = _entries.value.find { it.id == id && it.message?.restorable == true } ?: return null
        return giveBack(entry, null)
    }

    /** Deletes an unsent message and its files. */
    suspend fun discard(id: String) {
        val gone = synchronized(claim) {
            val entry = _entries.value.find { it.id == id && !it.saving && it.returning == null && id !in _sending.value } ?: return
            val group = listOf(entry) + after(entry)
            if (group.any { it.returning != null || it.saving || it.id in _sending.value }) return
            val ids = group.mapTo(hashSetOf()) { it.id }
            _entries.update { list -> list.filterNot { it.id in ids } }
            group
        }
        persist()
        gone.forEach { one -> one.message?.files?.forEach { uploads?.drop(one.environmentId, it) } }
    }

    suspend fun forget(environmentId: String): Unit = returns.withLock {
        _entries.update { list -> list.filter { it.environmentId != environmentId } }
        _delivered.update { list -> list.filter { it.environmentId != environmentId } }
        drafts.forgetAndSave(environmentId)
        persist()
    }

    /** A deferred vault write always asks for the latest committed queue on retry. */
    private suspend fun persist(): Boolean {
        if (!loaded.isCompleted) return false
        return withContext(Dispatchers.IO) {
            writes.withLock { store.save { _entries.value.filterNot { it.saving } } }
        }
    }

    private fun ensureSender(lane: Pair<String, String>) {
        if (!senders.add(lane)) return
        scope.launch {
            try {
                deliver(lane.first, lane.second)
            } finally {
                senders.remove(lane)
            }
            // An enqueue can race the last empty read. StateFlow may have skipped the
            // empty list, or its collector may have found this sender still running.
            if (entries.value.any { it.environmentId == lane.first && it.threadId == lane.second && it.refusal == null }) {
                ensureSender(lane)
            }
        }
    }

    /**
     * Waits for a machine that is saved, connected and lets this phone act. A computer that was signed
     * out and comes back is a new connection, so the old one is not waited on.
     */
    private suspend fun ready(entry: Outgoing): EnvironmentConnection? = entries
        .map { list -> list.any { it.id == entry.id && !it.blocked } }
        .distinctUntilChanged()
        .flatMapLatest { waiting -> if (waiting) available(entry) else flowOf(null) }
        .first()

    private fun available(entry: Outgoing): Flow<EnvironmentConnection> = current(entry.environmentId).flatMapLatest { machine ->
        val needsAccount = entry.message?.let { it.model != null || it.place != null } == true
        if (machine == null) flowOf(null) else combine(machine.link, machine.scopes, machine.configReady, machine.record) { link, scopes, ready, record ->
            machine.takeIf { record.enabled && link == Link.Online && (!needsAccount || ready) && (scopes == null || Scope.OrchestrationOperate.wire in scopes) }
        }
    }.filterNotNull()

    private suspend fun deliver(environmentId: String, threadId: String) {
        var failures = 0
        while (true) {
            val next = _entries.value.firstOrNull { it.environmentId == environmentId && it.threadId == threadId && it.refusal == null } ?: return
            if (next.blocked) {
                entries.first { list -> list.none { it.id == next.id && it.blocked } }
                continue
            }
            val connection = ready(next) ?: continue
            if (next.seen != null && !confirm(connection, next, next.seen)) continue
            val open = next.message?.takeIf { it.place != null && (it.unsettled || it.model == null) }
            // It can still be taken back until then.
            if (open != null) offered(environmentId)
            val acquired = synchronized(claim) {
                val available = connection.saved.enabled && _entries.value.any { it.id == next.id && !it.blocked }
                if (available) _sending.update { it + next.id }
                available
            }
            if (!acquired) continue
            val run = connection.shell.value.threads[threadId]?.latestRunId
            try {
                // Taken back or held while this waited for the computer.
                if (_entries.value.none { it.id == next.id && !it.blocked }) continue
                val message = next.message
                val answer = when {
                    message == null -> connection.call(next.method, next.payload)
                    open?.place != null -> { settle(connection, next, open, open.place); continue }
                    message.place != null -> launch(connection, next, message, message.place)
                    else -> dispatch(connection, next, message)
                }
                failures = 0
                growth?.sent(next)
                if (message != null) {
                    // A thread that was there already, or an older computer that starts one, names no place. The list has it by now.
                    val shell = connection.shell.value
                    _delivered.update { it + next.copy(taken = LogPlace(answer.obj()?.get("sequence").long() ?: shell.sequence, shell.eventLogId)) }
                    uploads?.release(environmentId, message.files)
                }
                remove(next.id)
            } catch (error: RpcException) {
                val reason = if (error.backgroundWorkRefused) DraftNote(DraftNote.Kind.BackgroundWork, run.orEmpty())
                else error.message?.let { DraftNote(DraftNote.Kind.Said, it) } ?: DraftNote(DraftNote.Kind.Refused, connection.saved.label)
                refuse(connection, next, reason)
            } catch (error: UploadRefusedException) {
                refuse(connection, next, error.note, error.message)
            } catch (error: IOException) {
                if (error is HttpStatusException && error.status == 403) {
                    refuse(connection, next, DraftNote(DraftNote.Kind.Said, error.message.orEmpty()))
                } else {
                    val wait = 1_000L shl failures.coerceAtMost(4)
                    failures++
                    // A new connection is a fresh start, so it does not wait out the old one's delay.
                    if (withTimeoutOrNull(wait) { connection.link.first { it != Link.Online }; connection.link.first { it == Link.Online } } != null) failures = 0
                }
            } finally {
                _sending.update { it - next.id }
                // Storage may have recovered while the sender still owned a refused entry.
                if (entries.value.any { it.id == next.id && it.returning != null } && drafts.storage.value.unsaved.isEmpty()) retryReturns()
            }
        }
    }

    /** A settle or snooze from offline only goes out while the thread is as the user saw it. Else the newer state wins. */
    private suspend fun confirm(connection: EnvironmentConnection, entry: Outgoing, seen: String): Boolean {
        val rows = connection.shell.first { it.live }.threads
        val applies = stillApplies(entry.payload, seen, rows[entry.threadId], System.currentTimeMillis())
        // Taken back by the user while this waited.
        if (_entries.value.none { it.id == entry.id && !it.blocked }) return false
        if (applies) _entries.update { list -> list.map { if (it.id == entry.id) it.copy(attempted = true) else it } }
        if (applies) persist() else remove(entry.id)
        return applies
    }

    private suspend fun dispatch(connection: EnvironmentConnection, entry: Outgoing, message: OutgoingMessage): JsonElement {
        val thread = connection.shell.value.threads[entry.threadId]
        val selection = message.model?.let { connection.checkedModel(it, thread?.projectId ?: entry.projectId) }
        suspend fun command(step: String, type: String, fields: JsonObject) = connection.call(
            Dispatch,
            JsonObject(mapOf("type" to JsonPrimitive(type), "commandId" to JsonPrimitive(if (step.isEmpty()) entry.id else "${entry.id}:$step"), "threadId" to JsonPrimitive(entry.threadId)) + fields),
        )
        if (message.runtimeMode != null && message.runtimeMode != thread?.runtimeMode) {
            command("runtime-mode", "thread.runtime-mode.set", buildJsonObject { put("runtimeMode", message.runtimeMode) })
        }
        val interaction = if (message.plan) "plan" else "default"
        if (!message.asItIs && thread != null && thread.interactionMode != interaction) {
            command("interaction-mode", "thread.interaction-mode.set", buildJsonObject { put("interactionMode", interaction) })
        }
        val (files, records) = prepare(connection, entry, message)
        // An older app may have queued /compact with compactFirst set.
        val compactFirst = message.compactFirst && !isCompactCommand(message.text)
        if (compactFirst) {
            command("compact", "message.dispatch", messageFields("${message.messageId}:compact", "/compact", emptyList(), emptyList(), selection?.invoke(), SendMode.Queue, idleCompaction = "onReturn"))
        }
        return command(
            "", "message.dispatch",
            messageFields(
                message.messageId, wireText(withAttachmentPrompt(message.text, files.isNotEmpty())), files, records, selection?.invoke(),
                if (compactFirst) SendMode.Queue else message.mode, seed(message), message.freshSession,
            ),
        )
    }

    private suspend fun launch(connection: EnvironmentConnection, entry: Outgoing, message: OutgoingMessage, place: TaskPlace): JsonElement? {
        // An old list can hide a thread that an earlier attempt already started.
        connection.shell.first { it.live }
        if (entry.threadId in connection.shell.value.threads) return null
        val model = message.model ?: throw UploadRefusedException(DraftNote.Kind.NoModel)
        val selection = connection.checkedModel(model, place.projectId)
        val (files, records) = prepare(connection, entry, message)
        val workspace = resolvePullRequest(connection, switched(connection, place))
        val group = place.group?.takeIf { offered(entry.environmentId).threadGroupsEnabled }
            ?.current(connection.shell.value.threads.values)
        val destination = if (workspace.group == group) workspace else workspace.copy(group = group)
        return connection.call(
            Launch,
            launchFields(
                entry.id, entry.threadId, message.messageId, destination, seed(message),
                wireText(withAttachmentPrompt(trimMessage(message.text), files.isNotEmpty())), files, records, selection(),
                message.runtimeMode ?: connection.config.filterNotNull().first().defaultRuntimeMode(place.projectId), if (message.plan) "plan" else "default",
            ),
        )
    }

    /** What the computer offers, once it has said so. */
    private suspend fun offered(environmentId: String): ServerConfig = current(environmentId).flatMapLatest { it?.config ?: flowOf(null) }.filterNotNull().first()

    /** Gives a task its model and place before the first attempt, as its page would have chosen them, so that every attempt asks for the same. */
    private suspend fun settle(connection: EnvironmentConnection, entry: Outgoing, message: OutgoingMessage, place: TaskPlace) {
        val config = offered(entry.environmentId)
        val project = connection.shell.value.projects[place.projectId]
        val catalog = ModelCatalog.of(config, place.projectId, place.worktreePath ?: project?.workspaceRoot)
        val preferred = config.defaultModel(project, catalog)
        val model = catalog.forNewTask(message.model, preferred, message.lastModel, config.fallbackModel, System.currentTimeMillis())
            ?: throw UploadRefusedException(DraftNote.Kind.NoModel)
        val where = if (project == null) place else config.settled(place, project, connection.shell.value.threads.values.any { it.projectId == project.id })
        _entries.update { list -> list.map { if (it.id == entry.id) it.copy(message = message.copy(model = model, place = where, unsettled = false, lastModel = null)) else it } }
        persist()
    }

    /**
     * Takes the project's folder to the branch that was chosen for this task, as the last thing before it starts. The computer
     * writes down by itself what is checked out then, and another try finds the branch there already.
     */
    private suspend fun switched(connection: EnvironmentConnection, place: TaskPlace): TaskPlace {
        val branch = place.switchTo ?: return place
        val cwd = connection.shell.value.projects[place.projectId]?.workspaceRoot ?: throw UploadRefusedException(DraftNote.Kind.ProjectGone, connection.saved.label)
        try {
            connection.call("vcs.switchRef", buildJsonObject { put("cwd", cwd); put("refName", branch) })
        } catch (error: RpcException) {
            throw UploadRefusedException(ComposerWords.current.branchNotSwitched(branch, error.message.orEmpty()))
        }
        return place.copy(switchTo = null)
    }

    /** A task about a pull request works in that pull request's own worktree. */
    private suspend fun resolvePullRequest(connection: EnvironmentConnection, place: TaskPlace): TaskPlace {
        val reference = place.pullRequest ?: return place
        val cwd = connection.shell.value.projects[place.projectId]?.workspaceRoot ?: throw UploadRefusedException(DraftNote.Kind.ProjectGone, connection.saved.label)
        val ready = connection.call("git.preparePullRequestThread", buildJsonObject {
            put("cwd", cwd)
            put("reference", reference)
            put("mode", "worktree")
        }).obj()
        val worktree = ready?.get("worktreePath").str()
        if (worktree == null || ready?.get("isOnPullRequestHead").bool() == false) {
            throw UploadRefusedException(DraftNote.Kind.WorktreeChanged)
        }
        return place.copy(newWorktree = false, branch = ready?.get("branch").str(), worktreePath = worktree, fromRemote = false)
    }

    private suspend fun prepare(connection: EnvironmentConnection, entry: Outgoing, message: OutgoingMessage): Pair<List<JsonElement>, List<JsonObject>> {
        if (message.files.isEmpty()) return emptyList<JsonElement>() to message.records
        if (connection.descriptor.value?.has("attachmentUploads") == false && message.files.all { it.image }) return inline(connection, entry, message)
        // All at once, because the uploads limit themselves and one of them may be nearly done.
        val ids = coroutineScope { message.files.map { file -> async { checkNotNull(uploads).upload(entry.environmentId, file) } }.awaitAll() }
        val sent = message.files.zip(ids)
        return sent.map { (file, id) -> Uploads.wire(file, id) } to rebindRecords(message.records, sent.associate { (file, id) -> file.id to id })
    }

    /** Machines from before uploads take pictures inside the request. */
    private suspend fun inline(connection: EnvironmentConnection, entry: Outgoing, message: OutgoingMessage): Pair<List<JsonElement>, List<JsonObject>> {
        val pictures = withContext(Dispatchers.IO) {
            message.files.map { file ->
                val bytes = drafts.files.of(file).takeIf { it.exists() }?.readBytes() ?: throw UploadRefusedException(DraftNote.Kind.FileGone, file.name)
                buildJsonObject {
                    put("type", "image")
                    put("name", file.name)
                    put("mimeType", file.mimeType)
                    put("sizeBytes", bytes.size)
                    put("dataUrl", "data:${file.mimeType};base64," + java.util.Base64.getEncoder().encodeToString(bytes))
                }
            }
        }
        val stored = connection.call("assets.persistChatAttachments", buildJsonObject {
            put("threadId", entry.threadId)
            put("messageId", message.messageId)
            put("attachments", JsonArray(pictures))
        }).obj()?.get("attachments") as? JsonArray ?: throw IOException(ComposerWords.current.picturesNotStored(connection.saved.label))
        val ids = message.files.zip(stored).mapNotNull { (file, result) -> result.obj()?.get("id").str()?.let { file.id to it } }.toMap()
        return stored to rebindRecords(message.records, ids)
    }

    private fun seed(message: OutgoingMessage) = titleSeed(message.text, message.files.map { Attachment(if (it.image) "image" else "file", it.id, it.name, it.mimeType, it.sizeBytes) })

    /** Nothing written is ever lost: a refused message goes back to where it came from, with the reason. */
    private suspend fun refuse(connection: EnvironmentConnection, entry: Outgoing, reason: DraftNote, receipt: String? = null) {
        val message = entry.message
        if (message == null) {
            _entries.update { list -> list.map { if (it.id == entry.id) it.copy(refusal = reason.text) else it } }
            persist()
            return
        }
        refused[entry.id] = receipt ?: reason.text
        if (!message.restorable) return removeAll(listOf(entry) + after(entry))
        val absent = message.place == null && connection.shell.value.threads[entry.threadId].let { it == null || it.deletedAt != null }
        if (!absent) {
            giveBack(entry, reason)
            return
        }

        // Even a process death during the metadata request must not redeliver the rejected message.
        // If the thread is gone, leave an editable task. Never publish a deleted project as its destination.
        val place = entry.projectId?.takeIf { it in connection.shell.value.projects }?.let { TaskPlace(entry.environmentId, it) }
        val fallback = DraftReturn(entry.id, DraftNote(DraftNote.Kind.ThreadDeleted), task = true, place)
        returns.withLock {
            if (!reserve(entry, fallback)) return
            persist()
        }
        // Archived threads leave the list too, so ask the computer before treating one as deleted.
        val known = runCatching {
            connection.call("orchestration.getThreadLinkMetadata", buildJsonObject { put("threadIds", JsonArray(listOf(JsonPrimitive(entry.threadId)))) }).obj()
        }.getOrNull()
        returns.withLock {
            if (known != null && entry.threadId !in known) {
                refused[entry.id] = checkNotNull(fallback.reason).text
            } else {
                val why = if (known != null && "archive" in reason.text.lowercase()) DraftNote(DraftNote.Kind.ThreadArchived) else reason
                _entries.update { list -> list.map { item ->
                    if (item.returning?.id != entry.id) item
                    else item.copy(returning = if (item.id == entry.id) DraftReturn(entry.id, why, false, null) else null)
                } }
                persist()
            }
            finishReturn(entry.id)
        }
    }

    private fun List<Outgoing>.markReturn(entry: Outgoing, plan: DraftReturn) = map {
        val follows = plan.task && it.environmentId == entry.environmentId && it.threadId == entry.threadId
        if ((it.id == entry.id || follows) && it.returning == null) it.copy(returning = plan) else it
    }

    /** Claiming and starting a send exclude one another. Only the sender itself can return a refusal. */
    private fun reserve(entry: Outgoing, plan: DraftReturn): Boolean = synchronized(claim) {
        if (plan.reason == null && entry.id in _sending.value) return false
        if (_entries.value.none { it.id == entry.id && !it.saving && it.returning == null }) return false
        _entries.update { it.markReturn(entry, plan) }
        true
    }

    private suspend fun giveBack(entry: Outgoing, reason: DraftNote?): Draft? = withContext(NonCancellable) {
        returns.withLock {
            if (!reserve(entry, DraftReturn(entry.id, reason, entry.startsThread, entry.message?.place))) return@withLock null
            persist()
            finishReturn(entry.id)
        }
    }

    internal suspend fun retryReturns() = returns.withLock {
        val pending = entries.value.filter { it.returning?.id == it.id && it.id !in sending.value }
        for (entry in pending) finishReturn(entry.id)
    }

    /** The journal is the original queue entry. The receipt and the edited text are one atomic draft write. */
    private suspend fun finishReturn(id: String): Draft? {
        val ready = entries.first { list -> list.none { it.returning?.id == id && it.saving } }
        val group = ready.filter { it.returning?.id == id }
        val entry = group.firstOrNull { it.id == id } ?: return null
        val plan = checkNotNull(entry.returning)
        val message = checkNotNull(entry.message)
        val own = Drafts.thread(entry.environmentId, entry.threadId)
        val key = if (plan.task) Drafts.task(message.messageId) else own
        val (draft, saved) = drafts.restoreMessages(group, key, own.takeIf { plan.task }) { draft ->
            group.asReversed().forEach { item ->
                val part = item.message?.takeIf { it.restorable } ?: return@forEach
                draft.giveBack(part.text, part.files, part.records, plan.reason.takeIf { item.id == id })
                draft.ways += part.ways
            }
            if (!message.asItIs) {
                // A refusal can come after another account was picked for the next message. That choice is the newer one.
                if (plan.task || plan.reason == null || draft.model == null) draft.model = message.model
                draft.runtimeMode = message.runtimeMode
                draft.plan = message.plan
            }
            if (message.freshSession) draft.freshSession = true
            if (plan.task) draft.place = plan.place
        }
        if (saved) {
            _entries.update { list -> list.filterNot { it.returning?.id == id } }
            if (persist()) drafts.trimReceipts(entries.value)
        } else if (!plan.inEditor) {
            // Keep the journal blocked and recoverable without showing the same text twice.
            val visible = plan.copy(inEditor = true)
            _entries.update { list -> list.map { if (it.returning?.id == id) it.copy(returning = visible) else it } }
        }
        return draft
    }

    private companion object {
        const val Dispatch = "orchestration.dispatchCommand"
        const val Launch = "orchestration.launchThread"

        /** The key store of a phone mostly answers at the second or third try, see [Vault.pause]. */
        const val ReadWaitMs = 4_000L
    }
}

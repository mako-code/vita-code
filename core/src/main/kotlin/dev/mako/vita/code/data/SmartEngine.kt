package dev.mako.vita.code.data

import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.NotificationSummaries
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.Transcripts
import dev.mako.vita.protocol.TurnRecaps
import dev.mako.vita.protocol.UserPrompt
import dev.mako.vita.protocol.WritingPrompt
import dev.mako.vita.protocol.WritingPrompts
import dev.mako.vita.protocol.bracketsIn
import dev.mako.vita.protocol.cleanMessage
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.threadPath
import dev.mako.vita.protocol.threadStateOf
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val MostTasks = 200

/** The writing help, done by agents on the user's own computers, see [SmartHelper]. */
class SmartEngine internal constructor(
    context: Context,
    private val computers: SmartComputers,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val limits: SmartLimits = SmartLimits(),
    folder: File = context.filesDir,
    vault: Vault = Vault(File(folder, "vault")),
) : Smart {
    constructor(context: Context, environments: Environments, prefs: Prefs, vault: Vault, scope: CoroutineScope) :
        this(context, SmartComputers(environments.connections, { environments.whole.value }) { environments.alertness != Alertness.Awake }, prefs, scope, vault = vault)

    private val helper = SmartHelper(computers, prefs, SmartLedger(vault), scope, limits)
    private val power = context.getSystemService(PowerManager::class.java)
    private val lines = SmartProgress(computers, prefs, helper, scope) { power?.isInteractive != false }
    private val recaps = SmartRecaps(File(folder, "turn-recaps"), scope, ::read) { thread, turn, run ->
        val computer = helper.computer(thread.environmentId) ?: throw IOException()
        TurnRecaps.clean(helper.write(computer, SmartFeature.Recap, WritingPrompts.recap(turn.prompt.orEmpty(), recapSteps(turn), turn.reply.orEmpty(), run.status, turn.startedBy)))?.takeIf { !saysNothing(it) }
    }
    private val tasks = ConcurrentHashMap<String, SmartTask>()
    private val jobs = HashMap<String, Job>()

    private val writingHelp = prefs.flow(DevicePrefs.writingHelp).onEach { lines.allowProgress(it.allows(SmartFeature.Progress)) }

    @OptIn(ExperimentalCoroutinesApi::class)
    override val ready: StateFlow<Boolean> = computers.all.flatMapLatest { all ->
        lines.retain(all.orEmpty())
        if (all.isNullOrEmpty()) flowOf(false) else combine(all.map { computer -> combine(computer.link, computer.scopes, computer.config) { _, _, _ -> computer.canHelp() } }) { it.any { can -> can } }
    }.combine(writingHelp) { can, help -> can && help.on }.stateIn(scope, SharingStarted.Eagerly, false)

    init {
        scope.launch(Dispatchers.Default) { helper.sweep() }
    }

    private fun allows(feature: SmartFeature) = prefs[DevicePrefs.writingHelp].allows(feature)

    override fun task(key: String): SmartTask = tasks.getOrPut(key) {
        // Whoever shows one holds it, so only what nobody looks at is forgotten.
        if (tasks.size >= MostTasks) synchronized(jobs) { tasks.keys.filter { jobs[it]?.isActive != true }.take(tasks.size / 2).forEach { tasks -= it; jobs -= it } }
        SmartTask(key)
    }

    override fun cancel(key: String) = synchronized(jobs) {
        jobs.remove(key)?.cancel()
        Snapshot.withMutableSnapshot { task(key).running = false }
    }

    /** Writes [key] anew. The last result stays until this one has its first words. [clean] makes a message of the answer. */
    private fun write(key: String, feature: SmartFeature, environmentId: String?, clean: ((String) -> String)?, prompt: suspend () -> WritingPrompt): SmartTask = synchronized(jobs) {
        val task = task(key)
        jobs.remove(key)?.cancel()
        Snapshot.withMutableSnapshot {
            task.error = null
            task.inSettings = false
            task.running = true
        }
        lateinit var job: Job
        // Only the newest job of a task may change it.
        fun change(block: SmartTask.() -> Unit) = synchronized(jobs) { if (jobs[key] === job) Snapshot.withMutableSnapshot { task.block() } }
        job = scope.launch(Dispatchers.Default, CoroutineStart.LAZY) {
            try {
                if (!allows(feature)) throw SmartException(sentence(R.string.core_smart_off))
                val computer = helper.computer(environmentId) ?: throw nobody(environmentId)
                val asked = prompt()
                val answer = helper.write(computer, feature, asked) { said -> change { text = said } }
                val written = clean?.invoke(answer) ?: answer
                if (written.isBlank()) throw SmartException(sentence(R.string.core_smart_empty))
                val quoted = if (clean != null) bracketsIn(asked.material) else emptySet()
                change {
                    known = quoted
                    result = written
                    text = written
                    running = false
                    finished++
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                change {
                    running = false
                    if (error is SmartActed) text = result
                    inSettings = error is SmartElsewhere
                    this.error = error.message?.ifBlank { null } ?: sentence(R.string.core_smart_unread)
                }
            }
        }
        jobs[key] = job
        job.invokeOnCompletion {
            synchronized(jobs) { if (jobs[key] === job) jobs.remove(key) }
        }
        job.start()
        task
    }

    /** Why nobody writes for a thread on [environmentId]. Another computer may be able to, but the thread's text would travel there, and that is the user's to decide. */
    private fun nobody(environmentId: String?): SmartException {
        val all = computers.all.value.orEmpty()
        val own = all.find { it.id == environmentId }
        if (own != null && all.any { it.canHelp() }) return SmartElsewhere(sentence(R.string.core_smart_not_here, own.saved.label))
        return SmartException(helpProblem(all) ?: sentence(R.string.core_smart_no_computer))
    }

    /** The recent part of a thread, with every text whole. */
    private suspend fun read(thread: ThreadKey): ThreadState {
        val computer = computers.find(thread.environmentId) ?: throw IOException(sentence(R.string.core_smart_unread))
        return threadStateOf(computer.get(threadPath(thread.threadId, "bounded")).obj() ?: throw IOException(sentence(R.string.core_smart_unread)))
    }

    private class Conversation(val title: String, val project: String, val transcript: String)

    private suspend fun conversation(thread: ThreadKey, transcribe: (List<Message>) -> String = Transcripts::of): Conversation {
        val transcript = transcribe(read(thread).messages)
        val shell = computers.find(thread.environmentId)?.shell?.value
        val row = shell?.threads?.get(thread.threadId)
        return Conversation(row?.title ?: "Chat", shell?.projects?.get(row?.projectId)?.title.orEmpty(), transcript)
    }

    override fun polishTask(key: String, raw: String, environmentId: String?, projectId: String?, english: Boolean, style: dev.mako.vita.protocol.PolishStyle): SmartTask = write(key, SmartFeature.Polish, environmentId, clean = { polished(raw, it) }) {
        val project = computers.find(environmentId)?.shell?.value?.projects?.get(projectId)
        // For names and conventions only, so they are not worth a long wait.
        val recent = if (environmentId == null || projectId == null) emptyList() else withTimeoutOrNull(6_000) { computers.all.value.orEmpty().recentPrompts(environmentId, projectId) }.orEmpty()
        WritingPrompts.polish(raw, project?.title, promptsForNames(recent, raw), english = english).styled(style)
    }

    override fun polishReply(key: String, raw: String, thread: ThreadKey, english: Boolean, style: dev.mako.vita.protocol.PolishStyle): SmartTask = write(key, SmartFeature.Polish, thread.environmentId, clean = { polished(raw, it) }) {
        conversation(thread, ::polishTranscript).let { WritingPrompts.polishReply(raw, it.title, it.project, it.transcript, english).styled(style) }
    }

    override fun draftReply(key: String, thread: ThreadKey): SmartTask = write(key, SmartFeature.Reply, thread.environmentId, clean = ::cleanMessage) {
        conversation(thread).let { WritingPrompts.nextMessage(it.title, it.project, it.transcript) }
    }

    override fun catchUp(key: String, thread: ThreadKey): SmartTask = write(key, SmartFeature.CatchUp, thread.environmentId, clean = null) {
        conversation(thread).let { WritingPrompts.catchUp(it.title, it.project, it.transcript) }
    }

    private fun row(thread: ThreadKey) = computers.find(thread.environmentId)?.shell?.value?.threads?.get(thread.threadId)

    override fun recap(thread: ThreadKey): String? = row(thread)?.takeIf { it.activeRunId == null }?.let { recaps.newest(thread, it.latestRunCompletedAt) }

    override fun recap(thread: ThreadKey, runId: String): String? = recaps.of(thread, runId)

    override fun reply(thread: ThreadKey): String? = row(thread)?.takeIf { it.activeRunId == null }?.let { recaps.reply(thread, it.latestRunCompletedAt) }

    private fun canRecap(thread: ThreadKey) = allows(SmartFeature.Recap) && helper.computer(thread.environmentId, SmartFeature.Recap) != null

    override fun wantRecap(thread: ThreadKey) {
        val row = row(thread)?.takeIf { it.activeRunId == null && it.latestRunCompletedAt != null } ?: return
        if (canRecap(thread)) recaps.wantNewest(thread, row.latestRunCompletedAt)
        else if (row.latestVisibleMessage?.role != "assistant") recaps.wantReply(thread, row.latestRunCompletedAt)
    }

    override fun wantRecap(thread: ThreadKey, runId: String, state: ThreadState) {
        if (canRecap(thread)) recaps.want(thread, state, runId)
    }

    override fun progress(thread: ThreadKey, runId: String?): ProgressLine? =
        if (allows(SmartFeature.Progress)) lines.line(thread, runId) else null

    override fun cachedProgress(thread: ThreadKey, runId: String): ProgressLine? =
        lines.cachedLine(thread, runId)?.takeIf { allows(SmartFeature.Progress) }

    override fun earlierProgress(thread: ThreadKey, runId: String): List<String> =
        if (allows(SmartFeature.Progress)) lines.earlier(thread, runId) else emptyList()

    override fun follow(thread: ThreadKey, background: Boolean, state: StateFlow<ThreadState>?): () -> Unit = lines.follow(thread, background, state)

    override suspend fun summary(environmentId: String, reply: String): String? {
        if (!allows(SmartFeature.Summary) || !NotificationSummaries.wanted(reply)) return null
        val computer = helper.computer(environmentId) ?: return null
        // On its own, because the caller must not wait for the cleaning up after a late answer.
        val answer = scope.async(Dispatchers.Default) {
            try {
                helper.write(computer, SmartFeature.Summary, WritingPrompts.summary(reply))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
        return try {
            withTimeoutOrNull(limits.summaryMs) { answer.await() }?.let(NotificationSummaries::clean)?.takeIf { !saysNothing(it) }
        } finally {
            answer.cancel()
        }
    }
}

/**
 * What the user last asked agents for in this project, newest first, also on other connected computers that have
 * the same repository. Reads the threads from the computers, so it takes a moment.
 */
suspend fun Environments.recentPrompts(environmentId: String, projectId: String): List<UserPrompt> = connections.value.orEmpty().recentPrompts(environmentId, projectId)

private suspend fun List<EnvironmentConnection>.recentPrompts(environmentId: String, projectId: String, threads: Int = 6): List<UserPrompt> = coroutineScope {
    val project = find { it.id == environmentId }?.shell?.value?.projects?.get(projectId) ?: return@coroutineScope emptyList()
    val repository = project.repositoryIdentity?.groupingKey
    filter { it.link.value == Link.Online }.flatMap { computer ->
        val shell = computer.shell.value
        val same = shell.projects.values.filter { if (repository != null) it.repositoryIdentity?.groupingKey == repository else computer.id == environmentId && it.id == projectId }.associateBy { it.id }
        shell.threads.values.filter { it.projectId in same && it.deletedAt == null && it.lineage.listed }.sortedByDescending { it.updatedAt }.take(threads).map { thread ->
            async(Dispatchers.Default) {
                try {
                    threadStateOf(computer.get(threadPath(thread.id, "bounded")).obj() ?: return@async emptyList()).messages
                        .filter { it.role == "user" && it.text.isNotBlank() && it.createdBy != "agent" }.takeLast(2)
                        .map { UserPrompt(same.getValue(thread.projectId).title, thread.title, it.text, it.createdAt) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
    }.awaitAll().flatten().sortedByDescending { it.at ?: 0 }
}

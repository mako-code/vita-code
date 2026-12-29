package dev.mako.vita.code.composer

import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.composer.play.BoxNow
import dev.mako.vita.code.composer.play.PlayOnDock
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.QueuedChange
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.UploadRefusedException
import dev.mako.vita.code.data.Uploads
import dev.mako.vita.code.data.checkedModel
import dev.mako.vita.code.data.followAsked
import dev.mako.vita.code.data.followQuestions
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Chip
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.dock.LocalLift
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.IndefiniteSnooze
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PastedSecret
import dev.mako.vita.protocol.QueuedMessage
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.contextOf
import dev.mako.vita.protocol.dispatchMode
import dev.mako.vita.protocol.feedbackReason
import dev.mako.vita.protocol.isClearCommand
import dev.mako.vita.protocol.isCompactCommand
import dev.mako.vita.protocol.isForkCommand
import dev.mako.vita.protocol.isSkillReload
import dev.mako.vita.protocol.isSnoozed
import dev.mako.vita.protocol.isUsageCommand
import dev.mako.vita.protocol.latelySeen
import dev.mako.vita.protocol.messageFields
import dev.mako.vita.protocol.backgroundRefusal
import dev.mako.vita.protocol.backgroundWorkRefused
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.rebindRecords
import dev.mako.vita.protocol.showsWoke
import dev.mako.vita.protocol.sideChatPrompt
import dev.mako.vita.protocol.pullChoices
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.titleSeed
import dev.mako.vita.protocol.trimMessage
import dev.mako.vita.protocol.wakeLabel
import dev.mako.vita.protocol.wireTime
import dev.mako.vita.protocol.withAttachmentPrompt
import dev.mako.vita.protocol.withoutAttachmentPrompt
import dev.mako.vita.protocol.wokeAt
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Forks whose answer was lost with the connection. Asking again with the same ids cannot make a second one. */
private val stopsConfirmed = latelySeen<String>(100)

/** Threads whose next message keeps the whole history although summarizing it first was offered. */
private val keepsHistory = latelySeen<String>(500)

/** A queued message that is open in the composer. What is changed in it lives in [draft], which outlives the page. */
private class QueuedEdit(val entry: QueuedMessage, val draft: Draft)

/** A line about the turn stands at least this long. */
private const val StandsMs = 12_000L

/** The message being written, what the agent waits for, and what happens to the message after it is sent. */
@Composable
internal fun ThreadComposer(environmentId: String, threadId: String, states: Flow<ThreadState>, now: NowState, onNow: (Origin) -> Unit, above: @Composable () -> Unit) {
    val graph = LocalGraph.current
    val connection = remember(environmentId) { graph.environments.find(environmentId) } ?: return
    val scope = rememberCoroutineScope()
    val facts = remember(connection, threadId, states) {
        val history = ComposerHistory()
        val row = connection.shell.map { it.threads[threadId] }.distinctUntilChanged(::sameWritingState)
        combine(states, row, connection.config) { state, shell, config -> Triple(state, shell, config) }
            .conflate().map { (state, shell, config) -> factsOf(state, shell, config, System.currentTimeMillis(), history) }
            .distinctUntilChanged().flowOn(Dispatchers.Default)
            // Nobody types while the app is out of sight.
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), ThreadFacts(shell = connection.shell.value.threads[threadId]))
    }
    LaunchedEffect(graph.drafts, environmentId, threadId, states) {
        val dictation = Dictation.of(graph)
        graph.drafts.followAsked(environmentId, threadId, states) { start -> snapshotFlow { dictation.busy && dictation.draft?.key.orEmpty().startsWith(start) }.first { !it } }
    }
    // Answers that were typed but never sent move into the message once their question is gone.
    LaunchedEffect(graph.drafts, environmentId, threadId, states) { graph.drafts.followQuestions(environmentId, threadId, states) }
    LaunchedEffect(graph.outbox, environmentId, threadId, states) { graph.outbox.followPassed(environmentId, threadId, states) }
    ThreadComposer(connection, threadId, facts, now, onNow, above)
}

@Composable
private fun ThreadComposer(connection: EnvironmentConnection, threadId: String, source: kotlinx.coroutines.flow.StateFlow<ThreadFacts>, now: NowState, onNow: (Origin) -> Unit, above: @Composable () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = Vita.colors
    val scope = rememberCoroutineScope()
    val facts by source.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val config by connection.config.collectAsStateWithLifecycle()
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val online = link == Link.Online
    val may = !online || scopes.allow(Scope.OrchestrationOperate)
    val own = remember(connection.id, threadId) { graph.drafts.open(Drafts.thread(connection.id, threadId)) }
    val unseen by remember(connection.id, threadId) { graph.outbox.unseen(connection.id, threadId) }.collectAsStateWithLifecycle(emptyList())
    val uploads by graph.uploads.states.collectAsState()
    val control = facts.control
    val shell = facts.shell
    // Until the computer lists a thread that starts, it is what its first message asked for.
    val opening = remember(threadId) { mutableStateOf<OutgoingMessage?>(null) }
    val starts = unseen.firstOrNull { it.startsThread }?.message ?: opening.value
    SideEffect { opening.value = starts }
    val projectId = shell?.projectId ?: starts?.place?.projectId
    // A word in any other conversation changes the shared shell. Only changes to this project
    // and the title of a side chat's parent affect the field.
    val workspace = connection.shell.collectAsStateWithLifecycle()
    val project by remember(workspace, projectId) { derivedStateOf { projectId?.let { workspace.value.projects[it] } } }
    val cwd = shell?.worktreePath ?: project?.workspaceRoot
    val catalog = remember(config, projectId, cwd) { ModelCatalog.of(config, projectId, cwd) }
    val focus = remember { FocusRequester() }
    val shape = remember(now) { DockShape(now) }
    val lift = LocalLift.current
    var opened by remember(threadId) { mutableStateOf<QueuedEdit?>(null) }
    // It is over once its draft is given up, whichever page did that.
    val edit by remember(threadId) { derivedStateOf { opened?.takeIf { it.draft.change != null } } }
    val draft = edit?.draft ?: own
    val leavingNow by remember(draft) { derivedStateOf { draft.underway != null && draft.underway == draft.string } }
    val say: (String) -> Unit = { navigator.toast(it) }
    var keepsAll by remember(threadId) { mutableStateOf(own.key in keepsHistory) }
    var pastedForCard by remember { mutableStateOf<PastedSecret?>(null) }
    var feedback by remember(threadId) { mutableStateOf<Feedback?>(null) }

    val saved = shell?.modelSelection
    // Drop a redundant choice only at the moment it matches. If a message on its way
    // will change the thread, keeping this choice is intentional. A receipt can arrive
    // before the shell update, so consuming it must not restart these effects.
    LaunchedEffect(own, saved, own.model) {
        if (saved == null || own.model != saved) return@LaunchedEffect
        graph.outbox.awaitLoaded()
        val pending = graph.outbox.unseen(connection.id, threadId).first()
        // One that waits on the computer takes the thread to its account as well, once its turn comes.
        val queued = source.value.control.queue.any { it.message?.followsThreadSelection != true && it.run.modelSelection.let { model -> model != null && model != saved } }
        if (own.model == saved && !queued && pending.none { it.message?.model?.let { model -> model != saved } == true }) own.model = null
    }
    LaunchedEffect(own, shell?.runtimeMode, own.runtimeMode) {
        val mode = shell?.runtimeMode ?: return@LaunchedEffect
        if (own.runtimeMode != mode) return@LaunchedEffect
        graph.outbox.awaitLoaded()
        val pending = graph.outbox.unseen(connection.id, threadId).first()
        if (own.runtimeMode == mode && pending.none { it.message?.runtimeMode?.let { next -> next != mode } == true }) own.runtimeMode = null
    }
    val nextModel = own.model ?: saved ?: starts?.model
    // A queued message without a model of its own runs with the thread's. What was picked for the next one is not its account.
    val selection = if (edit == null) nextModel else draft.model ?: saved ?: starts?.model
    val knownMode = own.runtimeMode ?: shell?.runtimeMode ?: starts?.runtimeMode
    val mode = knownMode ?: "full-access"
    val plan = own.plan ?: if (shell != null) shell.interactionMode == "plan" else starts?.plan == true
    val provider = catalog.provider(selection?.instanceId)
    val boundTo = if (control.canSwitchProvider || !facts.hasRuns) null else saved?.instanceId
    val problem = if (config == null) null else catalog.problem(selection)
    // Acknowledged messages stay visible until the thread catches up. Only unsent ones are queued.
    val waiting = remember(unseen) { unseen.count { it.taken == null } }

    // A message that comes back because it could not go out is felt, once.
    val known = remember(own) { arrayOf(own.notes) }
    LaunchedEffect(own, own.notes) {
        if (own.notes !== known[0] && own.notes.any { it.failure && it.kind != DraftNote.Kind.EditReturned && it.kind != DraftNote.Kind.EditDiscarded }) Haptics.reject(view)
        known[0] = own.notes
    }

    suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (error: RpcException) {
        if (error.backgroundWorkRefused) own.note(DraftNote.Kind.BackgroundWork, shell?.latestRunId.orEmpty())
        else say(error.message ?: Language.resources.getString(R.string.composer_refused_this, connection.saved.label))
        Haptics.reject(view)
        false
    } catch (error: UploadRefusedException) {
        say(error.message.orEmpty())
        Haptics.reject(view)
        false
    } catch (_: IOException) {
        say(Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label))
        Haptics.reject(view)
        false
    }

    val dictation = remember(graph) { Dictation.of(graph) }

    /** Whether something would be lost with the change of a queued message. What is said or attached may still be on its way. */
    fun begun(change: Draft) = change.rewritten || change.change.let { it != null && it.model != change.model } || change.importing > 0 ||
        (dictation.draft === change && dictation.state != Dictation.State.Idle)

    /** Words or files for it are still on their way. */
    fun arriving(change: Draft) = change.importing > 0 || (dictation.draft === change && dictation.busy)

    /** Its message has started or is gone, so what was written goes back into the message of the chat. */
    fun giveBackEdit(change: Draft) {
        if (change.rewritten) {
            val started = change.change?.attachments.orEmpty().mapTo(HashSet()) { it.id }
            val records = change.liveRecords().filter { it["attachmentId"].str() !in started }
            if (!change.blank) {
                own.giveBack(change.string, change.liveFiles(), records, DraftNote(DraftNote.Kind.EditReturned), change.gaps)
                // The words were meant for this account. One picked for the next message stands.
                if (own.model == null) own.model = change.model?.takeIf { it != source.value.shell?.modelSelection }
            }
            // All words had been taken out, so there are none to give back.
            else own.note(DraftNote.Kind.EditDiscarded)
        } else if (change.change.let { it != null && it.model != change.model }) {
            // It ran with the account it had, so the one picked here must not vanish without a word.
            own.note(DraftNote.Kind.EditDiscarded)
        }
        dictation.handOver(change, own)
        graph.drafts.discard(change.key)
    }

    // A question whose side chat was never answered, because the app ended before that.
    LaunchedEffect(own) {
        graph.drafts.awaitLoaded()
        for (aside in graph.drafts.asides(connection.id, threadId)) {
            if (aside.underway != null) continue
            own.giveBack(aside.string, aside.liveFiles(), aside.liveRecords(), null, aside.gaps)
            graph.drafts.discard(aside.key)
        }
    }

    // A change that was left unsaved goes on where it was. A queued message that starts or disappears ends its
    // edit, also while nobody looked, and nothing written is lost over it.
    val entered = remember(threadId) { booleanArrayOf(true) }
    LaunchedEffect(control.queue, facts.live) {
        graph.drafts.awaitLoaded()
        for (change in graph.drafts.edits(connection.id, threadId)) {
            val entry = control.queue.find { Drafts.edit(connection.id, threadId, it.run.id) == change.key }
            if (entry != null) {
                if (entered[0] && edit == null) { if (begun(change)) opened = QueuedEdit(entry, change) else graph.drafts.discard(change.key) }
                continue
            }
            if (!facts.live) continue
            if (!arriving(change)) giveBackEdit(change)
            // A recording or a file belongs to this draft until it lands. The edit stays open for that long.
            else launch {
                snapshotFlow { arriving(change) }.first { !it }
                // It may have been saved or called off meanwhile.
                if (change.change != null) giveBackEdit(change)
            }
        }
        if (facts.live) entered[0] = false
    }

    val question = facts.pending.firstOrNull()?.takeIf { it.item.type == "user_input_request" }

    fun beginEdit(entry: QueuedMessage) {
        val message = entry.message ?: return
        val target = graph.drafts.open(Drafts.edit(connection.id, threadId, entry.run.id))
        if (!begun(target)) {
            val text = withoutAttachmentPrompt(message.text)
            target.clear()
            target.setText(text)
            message.context?.get("records").arr()?.mapNotNull { it.obj() }?.forEach(target::remember)
            target.model = if (message.followsThreadSelection) null else entry.run.modelSelection
            target.change = QueuedChange(text, message.attachments, target.model)
        }
        opened = QueuedEdit(entry, target)
        runCatching { focus.requestFocus() }
    }

    fun endEdit() {
        val open = edit ?: return
        if (dictation.draft === open.draft && dictation.state != Dictation.State.Idle) dictation.cancel()
        graph.drafts.discard(open.draft.key)
    }

    /** One tap must not lose what was written. An edit that changed nothing just closes. */
    fun askToEndEdit() {
        val open = edit ?: return
        if (!begun(open.draft)) return endEdit()
        val words = Language.resources
        navigator.confirm(words.getString(R.string.composer_discard_edit), words.getString(R.string.composer_discard_edit_about), words.getString(R.string.composer_discard)) {
            // Its message may have started while the question was open.
            if (edit === open) endEdit()
        }
    }

    suspend fun saveEdit(open: QueuedEdit) {
        val text = trimMessage(open.draft.string)
        val live = open.draft.liveRecords()
        val liveIds = live.mapNotNullTo(HashSet()) { it["attachmentId"].str() }
        val chipped = open.entry.message?.context?.get("records").arr().orEmpty().mapNotNullTo(HashSet()) { it.obj()?.get("attachmentId").str() }
        val stays = open.draft.change?.stay.orEmpty().filter { it.type != "file" || it.id !in chipped || it.id in liveIds }
        val files = open.draft.liveFiles()
        fun written() = listOf(open.draft.string, open.draft.change?.stay, open.draft.liveFiles().map { it.id }, open.draft.model)
        val saved = written()
        if (text.isEmpty() && stays.isEmpty() && files.isEmpty()) return say(Language.resources.getString(R.string.composer_a_queued_message_cant_be_empty_remove))
        if (stays.size + files.size > dev.mako.vita.code.data.MaxAttachments) return say(Language.resources.getString(R.string.composer_remove_attachments_until_there_are_at_most, dev.mako.vita.code.data.MaxAttachments))
        if (sideChatPrompt(text) != null) return say(Language.resources.getString(R.string.composer_a_queued_message_cant_move_to_a))
        val done = attempt {
            val ids = coroutineScope { files.map { file -> async { graph.uploads.upload(connection.id, file) } }.awaitAll() }
            val sent = files.zip(ids)
            val attachments = stays.map { WireJson.encodeToJsonElement(Attachment.serializer(), it) } + sent.map { (file, id) -> Uploads.wire(file, id) }
            val valid = stays.mapTo(HashSet()) { it.id } + ids
            val records = rebindRecords(live, sent.associate { (file, id) -> file.id to id }).filter { record -> record["attachmentId"].str().let { it == null || it in valid } }
            connection.dispatch("queued-run.edit") {
                put("threadId", threadId)
                put("runId", open.entry.run.id)
                put("text", withAttachmentPrompt(text, attachments.isNotEmpty()))
                open.draft.model?.let { put("modelSelection", WireJson.encodeToJsonElement(ModelSelection.serializer(), it)) }
                put("attachments", JsonArray(attachments))
                // Leaving the context out would keep the old records, so an emptied one is said out loud.
                if (records.isNotEmpty() || chipped.isNotEmpty() || open.entry.message?.context != null) put("context", contextOf(records))
            }
        }
        // What was written since is not saved yet.
        if (done && written() == saved && !arriving(open.draft)) graph.drafts.discard(open.draft.key)
    }

    fun sideChatProblem(): String? = when {
        shell == null || descriptor == null -> Language.resources.getString(R.string.composer_side_chats_are_not_ready_yet_try)
        shell.lineage.sideChat -> Language.resources.getString(R.string.composer_a_side_chat_cant_start_another_one)
        shell.lineage.relationshipToParent == "subagent" -> Language.resources.getString(R.string.composer_an_agents_own_thread_cant_start_side)
        descriptor?.has("sideChats") != true -> Language.resources.getString(R.string.composer_update_t3_code_on_to_use_side, connection.saved.label)
        !facts.hasRuns -> Language.resources.getString(R.string.composer_side_chats_start_after_the_first_message)
        control.activeRun?.status == "preparing" -> Language.resources.getString(R.string.composer_side_chats_are_available_once_the_worktree)
        else -> null
    }

    /** Takes away a side chat that got no message. One left by an earlier try may be in use elsewhere, so it stays. */
    fun discardSideChat(target: String, own: Boolean) {
        if (own) graph.scope.launch { runCatching { connection.dispatch("thread.delete") { put("threadId", target); put("onlyIfUnused", true) } } }
    }

    /** The draft empties at once and comes back if the side chat never starts. */
    suspend fun startSideChat(prompt: String) {
        sideChatProblem()?.let { return say(it) }
        val files = own.liveFiles()
        val records = own.liveRecords()
        if (prompt.isEmpty() && files.isEmpty() && records.isEmpty()) return say(Language.resources.getString(R.string.composer_type_your_question_after_side))
        if (problem != null) return say(problem)
        val written = own.string
        val left = own.gaps
        // Kept until the outbox has it, should the app end before the computer answers.
        val aside = graph.drafts.open(Drafts.aside(connection.id, threadId, UUID.randomUUID().toString()))
        aside.underway = written
        aside.giveBack(written, files, records, null, left)
        own.clear()
        val title = titleSeed(prompt, files.map { Attachment(if (it.image) "image" else "file", it.id, it.name, it.mimeType) })
        val before = graph.prefs[ComposerPrefs.unsureSideChats][own.key]
        val (command, target) = before ?: listOf(UUID.randomUUID().toString(), UUID.randomUUID().toString())
        graph.prefs[ComposerPrefs.unsureSideChats] = graph.prefs[ComposerPrefs.unsureSideChats] + (own.key to listOf(command, target))
        var entry: Outgoing? = null
        var declined = false
        // The question arrives or comes back, whether or not somebody waits for it here.
        withContext(NonCancellable) {
            val forked = attempt {
                try {
                    connection.dispatch("thread.fork", command) {
                        put("createdBy", "user")
                        put("creationSource", "mobile")
                        put("sourceThreadId", threadId)
                        put("targetThreadId", target)
                        putJsonObject("sourcePoint") { put("type", "latest_stable") }
                        put("sideChat", true)
                        put("title", title)
                    }
                } catch (error: RpcException) {
                    declined = true
                    throw error
                }
                graph.prefs[ComposerPrefs.unsureSideChats] = graph.prefs[ComposerPrefs.unsureSideChats] - own.key
                entry = graph.outbox.send(connection.id, target, OutgoingMessage(text = prompt, files = files, records = records, model = selection, runtimeMode = mode))
            }
            if (entry == null) {
                // An answer that got lost can have been a yes. The line may be back by now, so only a no ends the try.
                if (declined) graph.prefs[ComposerPrefs.unsureSideChats] = graph.prefs[ComposerPrefs.unsureSideChats] - own.key
                if (forked) discardSideChat(target, before == null)
                own.giveBack(written, files, records, null, left)
            }
            graph.drafts.discard(aside.key)
        }
        val sent = entry ?: return
        // Only whoever is still here is taken along.
        currentCoroutineContext().ensureActive()
        // Without an answer in time the outbox keeps trying, and the side chat shows the message waiting.
        val settled = withTimeoutOrNull(15_000) { graph.outbox.entries.first { list -> list.none { it.id == sent.id } } } != null
        if (settled && graph.outbox.delivered.value.none { it.id == sent.id }) {
            val refused = graph.drafts.open(Drafts.thread(connection.id, target))
            val reason = refused.notes
            graph.drafts.discard(refused.key)
            discardSideChat(target, before == null)
            own.giveBack(written, files, records, DraftNote(DraftNote.Kind.SideChatNotStarted), left)
            if (reason.isNotEmpty()) own.notes = reason
            Haptics.reject(view)
            return
        }
        navigator.open(Route.Thread(connection.id, target, title))
    }

    suspend fun fork() {
        val run = facts.forkRunId ?: return say(Language.resources.getString(R.string.composer_there_is_no_finished_response_to_fork))
        if (own.liveFiles().isNotEmpty() || own.liveRecords().isNotEmpty()) return say(Language.resources.getString(R.string.composer_take_out_the_attachments_first_a_fork))
        val target = UUID.randomUUID().toString()
        val done = attempt {
            connection.dispatch("thread.fork") {
                put("createdBy", "user")
                put("creationSource", "mobile")
                put("sourceThreadId", threadId)
                put("targetThreadId", target)
                putJsonObject("sourcePoint") { put("type", "run"); put("runId", run) }
            }
        }
        if (done) {
            if (isForkCommand(own.string)) own.clear()
            navigator.open(Route.Thread(connection.id, target, shell?.title.orEmpty()))
        }
    }

    suspend fun command(text: String) {
        val model = saved
        attempt { graph.outbox.send(connection.id, threadId, OutgoingMessage(text = text, model = model, mode = if (control.running) SendMode.Queue else null, restorable = false)) }
    }

    /** False when the approvals are still open, and then the message stays where it is. */
    suspend fun answerWithMessage(text: String, plain: Boolean): Boolean? {
        val approvals = facts.approvals.filter { it.request?.responseCapability?.get("type").str() == "live" }
        val takesFeedback = approvals.firstOrNull()?.request?.responseCapability?.get("supportsFeedback").bool() == true
        if (takesFeedback) {
            if (!plain) {
                say(Language.resources.getString(R.string.composer_feedback_on_a_request_is_text_only))
                return null
            }
            val request = approvals.first()
            return if (attempt { connection.dispatch("runtime-request.respond") { put("threadId", threadId); put("requestId", request.request?.id); put("decision", "decline"); put("feedback", text) } }) true else null
        }
        val all = approvals.mapNotNull { it.request?.id }
        for (id in all) if (!attempt { connection.dispatch("runtime-request.respond") { put("threadId", threadId); put("requestId", id); put("decision", "decline") } }) return null
        return false
    }

    suspend fun send(opposite: Boolean) {
        edit?.let { return saveEdit(it) }
        val text = trimMessage(own.string)
        val files = own.liveFiles()
        val records = own.liveRecords()
        if ((text.isEmpty() && files.isEmpty()) || !may) return
        val plain = files.isEmpty() && records.isEmpty()
        val redirect = facts.approvals.isNotEmpty()
        if (!redirect) {
            sideChatPrompt(text)?.let { return startSideChat(it) }
            if (plain && isForkCommand(text)) return fork()
            if (plain && isClearCommand(text) && descriptor?.has("freshContext") == true && facts.hasRuns) {
                own.clear()
                own.freshSession = true
                return
            }
            if (plain && isUsageCommand(text)) {
                own.clear()
                return navigator.sheet { UsageSheet(connection, provider) }
            }
            val reason = if (plain && provider?.driver == "codex") feedbackReason(text) else null
            if (reason != null) {
                val written = own.string
                val left = own.gaps
                own.clear()
                val sending = Feedback(null, null)
                feedback = sending
                // The words come back if it fails, whether or not somebody waits for that here.
                val result = withContext(NonCancellable) {
                    runCatching {
                        connection.call("provider.uploadFeedback", buildJsonObject { put("threadId", threadId); if (reason.isNotEmpty()) put("reason", reason) }).obj()?.get("feedbackId").str()
                    }.onFailure { own.giveBack(written, emptyList(), emptyList(), null, left) }
                }
                feedback = if (result.isSuccess) Feedback(result.getOrNull(), null) else Feedback(null, result.exceptionOrNull()?.message ?: Language.resources.getString(R.string.composer_unknown_error))
                return
            }
        }
        if (records.size > dev.mako.vita.protocol.ContextMaxRecords) return say(Language.resources.getString(R.string.composer_too_much_context_remove_some_items_and))
        if (online && problem != null) return say(problem)
        val before = own.string
        if (redirect) {
            val finished = answerWithMessage(text, plain) ?: return
            // What changed meanwhile was not meant for this answer.
            if (own.string != before) return
            if (finished) return own.clear()
        }
        val follow = if (redirect) SendMode.Steer else if (graph.prefs[DevicePrefs.followUp] == FollowUp.Steer) SendMode.Steer else SendMode.Queue
        val current = source.value
        val now = current.control
        val how = if (redirect && !now.starting) (if (now.running) SendMode.Steer else null) else dispatchMode(now.running, now.canSteer, now.starting, follow, opposite)
        val fresh = !redirect && own.freshSession
        val compact = current.compactTokensFor(selection) != null && !fresh && how == null && !keepsAll && !redirect && unseen.isEmpty() && !isCompactCommand(text)
        val message = OutgoingMessage(
            text = text, files = files, records = records, model = selection, runtimeMode = knownMode, plan = plan,
            mode = how, freshSession = fresh, compactFirst = compact, ways = own.ways,
        )
        // One that waits its turn does not stand in the conversation yet.
        if (how != SendMode.Queue) lift.send(message.messageId, shape.words)
        if (graph.outbox.sendFromDraft(connection.id, threadId, message, own)) {
            ComposerPrefs.count(graph.prefs, selection)
            keepsHistory.remove(own.key)
            keepsAll = false
            val instance = selection?.instanceId
            if (isSkillReload(text) && instance != null && cwd != null) scope.launch { delay(3_000); reloadSkills(connection, instance, cwd) }
        }
    }

    suspend fun stop() {
        val run = control.activeRun?.id ?: control.stopTarget ?: return
        Haptics.commit(view)
        attempt {
            if (control.activeRun?.status == "preparing" && shell?.worktreePath == null) {
                val cancelled = runCatching { connection.call("worktreeSetup.cancel", buildJsonObject { put("threadId", threadId) }) }
                if (cancelled.isSuccess) return@attempt
            }
            connection.dispatch("run.interrupt") { put("threadId", threadId); put("runId", run); put("holdQueue", true) }
        }
    }

    /** Asks once for each run. After that the button stops it at once. */
    suspend fun askToStop() {
        val run = control.activeRun?.id ?: control.stopTarget ?: return
        val key = "${connection.id}/$run"
        if (key in stopsConfirmed) return stop()
        navigator.confirm(Language.resources.getString(R.string.composer_stop_agent), shell?.title?.ifBlank { null }?.let { Language.resources.getString(R.string.composer_it_stops_working_on, short(it, 60)) } ?: Language.resources.getString(R.string.composer_it_stops_working_on_this_thread), Language.resources.getString(R.string.composer_stop_2)) {
            // The run may have ended while the question was open. The next one was not meant.
            val now = source.value.control
            if ((now.activeRun?.id ?: now.stopTarget) != run) return@confirm
            stopsConfirmed += key
            scope.launch { stop() }
        }
    }

    // A background task can outlive a turn. In that case run.interrupt cannot help.
    val refusedRun = shell?.backgroundRefusal
    var dismissed by remember(own, refusedRun) { mutableStateOf(false) }
    val rejected = own.notes.firstOrNull { it.kind == DraftNote.Kind.BackgroundWork }
    val blocked = refusedRun?.takeUnless { dismissed } ?: rejected?.detail?.takeIf { it.isNotBlank() && it == shell?.latestRunId }
    val canStopBackground = online && scopes?.contains(Scope.OrchestrationOperate.wire) == true &&
        descriptor?.has("threadStop") == true && shell?.activeRunId == null && !control.running

    fun askToStopBackground(run: String) {
        val text = Language.resources
        navigator.confirm(
            text.getString(CoreR.string.core_background_stop),
            text.getString(CoreR.string.core_background_effect, shell?.title.orEmpty().ifBlank { connection.saved.label }),
            text.getString(R.string.composer_stop),
        ) {
            val current = connection.shell.value.threads[threadId]
            if (connection.link.value != Link.Online || connection.scopes.value?.contains(Scope.OrchestrationOperate.wire) != true ||
                connection.descriptor.value?.has("threadStop") != true || current?.latestRunId != run || current.activeRunId != null || source.value.control.running ||
                (current.backgroundRefusal != run && own.notes.none { it.kind == DraftNote.Kind.BackgroundWork && it.detail == run })) {
                say(text.getString(CoreR.string.core_background_changed))
                return@confirm
            }
            scope.launch {
                val stopped = attempt { connection.dispatch("thread.stop") { put("threadId", threadId) } }
                if (stopped) {
                    own.notes = own.notes.filterNot { it.kind == DraftNote.Kind.BackgroundWork && it.detail == run }
                    dismissed = true
                }
            }
        }
    }

    suspend fun resume() {
        val stopped = control.resumableRunId
        attempt {
            if (stopped != null) {
                val selected = own.model?.let { connection.checkedModel(it, projectId) }
                if (own.runtimeMode != null && own.runtimeMode != shell?.runtimeMode) connection.dispatch("thread.runtime-mode.set") { put("threadId", threadId); put("runtimeMode", mode) }
                val fields = messageFields(UUID.randomUUID().toString(), "Continue where you left off.", emptyList(), emptyList(), selected?.invoke(), null, continuationOf = stopped)
                connection.dispatch("message.dispatch") { put("threadId", threadId); fields.forEach { (name, value) -> put(name, value) } }
            }
            if (stopped == null || control.held) connection.dispatch("queue.resume") { put("threadId", threadId) }
        }
    }

    var saving by remember(threadId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun model(next: ModelSelection) {
        // It is meant for this chat. What new tasks begin with is decided where one is sent.
        draft.model = next
        // Compare with the saved choice. The last session may still belong to a different account.
        saving?.cancel()
        if (edit == null && next.instanceId == saved?.instanceId && next != saved) saving = graph.scope.launch(Dispatchers.Main) {
            // A slider passes many levels, and only the last one is meant.
            delay(350)
            // Another device may already have selected a different account while the slider settled.
            if (source.value.shell?.modelSelection != saved || own.model != next) return@launch
            val done = attempt { connection.dispatch("thread.model-selection.set") { put("threadId", threadId); put("modelSelection", WireJson.encodeToJsonElement(ModelSelection.serializer(), next)) } }
            if (!done) own.note(DraftNote.Kind.ModelNotSaved)
        }
    }

    val followUp by graph.prefs.state(DevicePrefs.followUp)
    val uploading = draft.files.any { uploads["${connection.id}/${it.id}"] is dev.mako.vita.code.data.Upload.Running }
    val primary = when {
        edit != null -> Primary.Save
        !online || uploading || waiting > 0 -> Primary.Queue
        facts.approvals.isNotEmpty() -> Primary.Send
        control.running -> if (!control.canSteer || control.starting || followUp == FollowUp.Queue) Primary.Queue else Primary.Steer
        else -> Primary.Send
    }
    val idle = if (edit != null) null else if (control.running) Primary.Stop else if (control.canResume) Primary.Resume else null

    val life = LocalLifecycleOwner.current
    val suggestion by produceState<Pair<String, String>?>(null, connection, threadId, config?.settings?.get("promptSuggestionsEnabled").bool(), facts.hasRuns, life) {
        value = null
        if (config?.settings?.get("promptSuggestionsEnabled").bool() == true && facts.hasRuns) life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                connection.follow("orchestration.subscribePromptSuggestion", buildJsonObject { put("threadId", threadId) }).collect { next ->
                    value = next.obj()?.let { row -> row["runId"].str()?.let { run -> row["text"].str()?.let { run to it } } }
                }
            } catch (_: RpcException) {
                // It is asked for again on every return, and by then the computer may refuse it.
                value = null
            }
        }
    }
    val offered = suggestion?.takeIf {
        it.first == facts.latestRunId && facts.latestCompleted && !control.running && !control.compacting && unseen.isEmpty() && edit == null && !own.freshSession && facts.pending.isEmpty()
    }?.second

    val commands = remember(descriptor, facts.hasRuns, facts.forkRunId, shell?.lineage, edit != null) {
        buildSet {
            add(Command.Model)
            if (descriptor?.has("pastedSecretFiles") == true || config?.pastedSecretFiles == true) add(Command.Secret)
            if (edit == null) {
                add(Command.Plan)
                add(Command.Wrapped)
                if (facts.forkRunId != null) add(Command.Fork)
                if (descriptor?.has("freshContext") == true && facts.hasRuns) add(Command.Clear)
                if (descriptor?.has("sideChats") == true && facts.hasRuns && shell?.lineage?.sideChat != true) { add(Command.Side); add(Command.Btw) }
            }
        }
    }
    val place = remember(connection, threadId, shell?.projectId, cwd, project?.repositoryIdentity, shell?.pullRequests, shell?.branchPullRequest) {
        val identity = project?.repositoryIdentity
        val name = if (identity?.owner != null && identity.name != null) "${identity.owner}/${identity.name}" else identity?.displayName
        val links = shell?.pullChoices.orEmpty()
        ComposerPlace(connection, threadId, shell?.projectId, cwd, name, links.map { PullLink(it.repository, it.number, it.snapshot?.title.orEmpty(), it.url, it.snapshot?.headBranch.orEmpty(), it.snapshot?.baseBranch.orEmpty(), it.snapshot?.state ?: "open", it.snapshot?.isDraft == true) })
    }
    val missing = rememberWorkspaceMissing(connection, cwd, online, facts.workspaceMissing)
    val first = facts.pending.firstOrNull()
    val requests = remember { RequestPlace() }
    val answering = rememberAnswering(connection, first?.item?.id, requests)
    // A side chat that asked something is where the user was sent. Once it has its answer, the way back is at hand.
    var answered by remember(threadId) { mutableStateOf(false) }
    LaunchedEffect(answering, answering.done) { if (answering.here && answering.done != null) answered = true }
    val parentId = shell?.lineage?.parentThreadId?.takeIf { shell.lineage.sideChat }
    val parent by remember(workspace, parentId) { derivedStateOf { parentId?.let { workspace.value.threads[it]?.title } } }
    val requestChat = rememberWaiting(connection, threadId, facts, answering.done != null, shape.typing || own.focusAsked != 0).takeUnless { missing.value }
    // Swiping between chats while writing transfers focus to the message, never to an answer.
    if (requestChat != null && own.focusAsked != 0) SideEffect { requestChat.folded = true }

    if (shell?.lineage?.relationshipToParent == "subagent") {
        DockCard { SubagentBar(connection, facts, catalog, Modifier) }
        return
    }
    val moves by graph.moves.all.collectAsStateWithLifecycle()
    val offer = moves.find { it.thread.environmentId == connection.id && it.thread.threadId == threadId }
    val moving = shell?.handoff?.state.let { it == "pending" || it == "departing" || it == "departed" }
    // It has moved, so an offer to move it is out of date, even if the thread comes back one day.
    LaunchedEffect(facts.movedAway, offer?.id) { if (facts.movedAway && offer != null) runCatching { graph.moves.drop(offer.id) } }
    if (facts.movedAway) return

    val resumeQueue by rememberUpdatedState { scope.launch { resume() } }
    fun openQueue() {
        val owner = connection.chatAccess.value ?: return
        navigator.sheet { close ->
            // The sheet can stay open through reconnects. Subscribe only while it is showing.
            val access by connection.chatAccess.collectAsStateWithLifecycle()
            val rights by connection.scopes.collectAsStateWithLifecycle()
            if (owner !== access || !rights.allow(Scope.OrchestrationRead)) {
                val menus = LocalMenus.current
                LaunchedEffect(Unit) { menus.close(); close() }
            } else {
                val current by source.collectAsStateWithLifecycle()
                val asking = current.pending.firstOrNull()?.item?.type == "user_input_request"
                QueueSheet(
                    connection, threadId, current.control, catalog.mentions, rights.allow(Scope.OrchestrationOperate),
                    if (asking) stringResource(R.string.composer_answer_the_question_to_edit_queued_messages) else null,
                    { beginEdit(it) }, { resumeQueue() }, close,
                )
            }
        }
    }
    // What a card asks has to be able to step back for it, which the others can't.
    val tellable = facts.hasRuns && edit == null && !missing.value && facts.pending.all { it.item.type == "approval_request" }
    val catchUp = remember(tellable, shell?.latestRunId, shell?.latestRunCompletedAt, facts.changed) {
        if (!tellable) null else CatchUpPlace("catchup:${connection.id}/$threadId@${shell?.latestRunId}:${shell?.latestRunCompletedAt}", facts.changed, { navigator.open(Route.Review(connection.id, threadId, it)) }) { now.showLast() }
    }
    val key = remember(connection.id, threadId) { ThreadKey(connection.id, threadId) }
    val activeRun = control.activeRun
    // Give each helper line time to be read. After compaction, start with the latest line.
    val progressRunId = activeRun?.id
    val telling by androidx.compose.runtime.key(key, progressRunId, control.compacting) {
        produceState(progressRunId?.let { graph.smart.progress(key, it) }) {
            if (progressRunId == null || control.compacting) return@produceState
            var since = if (value == null) 0L else SystemClock.uptimeMillis()
            snapshotFlow { graph.smart.progress(key, progressRunId) }.collectLatest { next ->
                if (next == value) return@collectLatest
                if (next != null && value != null && next.position == value?.position) {
                    delay(since + StandsMs - SystemClock.uptimeMillis())
                }
                value = next
                since = SystemClock.uptimeMillis()
            }
        }
    }
    val asks = missing.value || first != null || (facts.limit != null && !control.running)
    val minute = rememberClock(connection::serverNow)
    val rest = if (control.running || edit != null) null else shell?.let { thread ->
        val able = may && online
        fun change(type: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) { scope.launch { attempt { connection.dispatch(type) { put("threadId", threadId); more() } } } }
        when {
            thread.isSnoozed(minute) -> {
                val until = thread.snoozedUntil ?: 0
                val words = if (until >= IndefiniteSnooze) stringResource(R.string.composer_asleep) else stringResource(R.string.composer_asleep_for, wakeLabel(until, minute))
                Rest(NowLine(NowLine.Kind.Asleep, words), stringResource(R.string.composer_wake).takeIf { able }) { change("thread.unsnooze") { put("reason", "user") } }
            }
            thread.settledOverride == "settled" -> Rest(NowLine(NowLine.Kind.Settled, stringResource(R.string.composer_settled)), stringResource(R.string.composer_reopen).takeIf { able }) { change("thread.unsettle") { put("reason", "user") } }
            thread.showsWoke(minute) && (thread.latestRunCompletedAt ?: 0) < (thread.wokeAt(minute) ?: 0) ->
                Rest(NowLine(NowLine.Kind.Awake, stringResource(R.string.composer_awake)), stringResource(R.string.composer_dismiss).takeIf { able }) { change("thread.visit") { put("visitedAt", wireTime(thread.wokeAt(minute) ?: minute)) } }
            else -> null
        }
    }
    val compacts = facts.canCompact && !control.compacting && !control.running && provider?.commands.orEmpty().any { it.name == "compact" }
    val allowance = remember(provider, selection?.model, minute) {
        selection?.model?.let { provider?.left(it, minute) }
    }
    val memoryMenus = LocalMenus.current
    val usageTitle = stringResource(R.string.composer_usage)
    val currentProvider by rememberUpdatedState(provider)
    val currentModel by rememberUpdatedState(catalog.model(selection)?.name ?: selection?.model)
    val showMemory by rememberUpdatedState {
        memoryMenus.open(Menu(MenuHead(usageTitle), content = { close ->
            ContextUsage(now, currentProvider, currentModel, connection.saved.label, close) {
                scope.launch { command("/compact") }
            }
        }), now.memoryOrigin)
    }
    SideEffect {
        now.memory = control.context
        now.allowance = allowance
        now.compacts = compacts
        now.openMemory = { showMemory() }
    }
    DisposableEffect(now) {
        onDispose {
            now.memory = null
            now.allowance = null
            now.openMemory = {}
        }
    }
    val queued = control.queue.size
    val showQueue by rememberUpdatedState { openQueue(); Unit }
    SideEffect {
        now.queued = queued
        now.openQueue = { showQueue() }
        shape.free = !asks && offer == null && edit == null && own.notice == null && blocked == null && feedback == null && control.stop == null && may
    }
    val steps = now.steps?.takeIf { !asks && activeRun != null && it.plan.belongsTo(activeRun) }
    // A step change takes effect even during the minimum reading time for a helper line.
    val summary = when {
        asks || !control.running -> null
        // Replace stale progress in place. If the divider is the only progress, don't
        // open a second panel over the conversation just to repeat its label.
        control.compacting -> if (facts.live && (steps != null || telling != null || now.line?.kind == NowLine.Kind.Working)) {
            NowLine(NowLine.Kind.Working, stringResource(CoreR.string.core_thread_compacting))
        } else null
        else -> telling?.at(steps?.plan?.position)?.let { NowLine(NowLine.Kind.Told, it.current) }
            ?: steps?.plan?.current?.text?.takeIf { it.isNotBlank() }?.let { NowLine(NowLine.Kind.Working, it) }
    }
    // What is asked of the user has the place of these lines.
    val line = now.line.takeIf { !asks }
    val queue = if (asks || queued == 0 || control.held) null else NowLine(NowLine.Kind.Queued, pluralStringResource(R.plurals.composer_queued, queued, queued))

    val help = Help.of(draft, graph.smart, if (edit == null) ThreadKey(connection.id, threadId) else null)
    PlayOnDock(
        BoxNow(
            asks = asks, failed = !control.running && shell?.status == "failed", rests = rest != null && rest.line.kind != NowLine.Kind.Awake, online = online,
            writes = dictation.draft === draft && dictation.busy, helps = help.busy, works = control.running, effort = remember(catalog, selection) { catalog.effortShare(selection) },
        ),
        draft, connection, threadId, shell,
    )
    DockCard(help.turn) {
        // An approval of a child stands where this thread's own requests do.
        CompositionLocalProvider(LocalRequestPlace provides requests) { above() }
        if (offer != null) MoveOffer(offer, moving, online && may)
        DockNotices(shape, answered && parent != null && first == null, returnToChat = {
            val title = parent
            if (parentId != null && title != null) StatusLine(stringResource(R.string.composer_side_chat_of, title.ifBlank { stringResource(R.string.composer_thread) }), stringResource(R.string.composer_return), color = colors.ink, onDismiss = { answered = false }) {
                answered = false
                navigator.open(Route.Thread(connection.id, parentId, title))
            }
        }) {
            StatusLines(
                control, facts.compactTokensFor(selection), own, edit != null, provider?.advisory, problem.takeIf { online }, if (online && !may) stringResource(R.string.composer_this_phone_may_read_this_thread_but_2) else null,
                catalog.modes(selection?.instanceId).find { it.mode == mode && it.blocked != null }?.let { blocked -> blocked to catalog.modes(selection?.instanceId).lastOrNull { it.blocked == null } },
                keepsAll, shape.typing || !draft.blank, waiting to online, connection.saved.label, feedback,
                onKeepAll = { keepsAll = !keepsAll; if (keepsAll) keepsHistory.add(own.key) else keepsHistory.remove(own.key) },
                onForceStop = {
                    navigator.confirm(Language.resources.getString(R.string.composer_force_stop_the_agent), Language.resources.getString(R.string.composer_this_ends_its_processes_on_a_command, connection.saved.label), Language.resources.getString(R.string.composer_force_stop_2)) {
                        scope.launch { attempt { connection.call("orchestration.forceStopThread", buildJsonObject { put("threadId", threadId); control.stopTarget?.let { put("runId", it) } }) } }
                    }
                },
                onQueue = { openQueue() },
                onEndEdit = { askToEndEdit() },
                onMode = { own.runtimeMode = it },
                onModel = { shape.settings.open(all = true) },
                onGoal = { goal -> navigator.sheet { close -> GoalSheet(goal, provider?.driver, control.running, may, { scope.launch { command(it) } }, close) } },
                onFeedbackDone = { feedback = null },
                refused = refusedRun != null && !dismissed,
                onBackgroundStop = if (canStopBackground && blocked != null) ({ askToStopBackground(blocked) }) else null,
                onDismissRefusal = { dismissed = true },
                needsScreen = unseen.any { it.taken == null && !it.backgroundMessage },
            )
        }

        // Changing the next message's account does not move the previous run's limit or its recovery actions.
        val limited = facts.limit?.let { catalog.provider(it.instanceId) }
        // Make room for account balances while picking. Restore recovery controls on dismissal.
        val showLimit = facts.limit != null && !control.running && !shape.settings.shown
        AnimatedContent(
            if (missing.value) "missing" else if (requestChat != null) null else first?.item?.id ?: if (showLimit) "limit" else null,
            transitionSpec = {
                (HandedOver.come + expandVertically(Springs.spatial(), Alignment.Bottom)).togetherWith(HandedOver.leave + shrinkVertically(Springs.spatial(), Alignment.Bottom)).using(SizeTransform(clip = false) { _, _ -> Springs.spatial() })
            },
            label = "request",
        ) { key ->
            val shown = remember(key) { facts.pending.find { it.item.id == key } }
            val limitAccount = if (key == "limit") limited?.name ?: stringResource(R.string.composer_this_account) else null
            val line = when {
                key == "missing" -> stringResource(R.string.composer_this_threads_folder_is_gone)
                limitAccount != null -> stringResource(R.string.composer_reached_its_limit, limitAccount)
                else -> null
            }
            FoldsAway(
                folded = line != null && (shape.typing || help.catchUp?.shape == CatchingUp.Shape.Open),
                line = line.orEmpty(),
                limitAccount = limitAccount,
                onOpen = { keyboard?.hide(); help.catchUp?.fold() },
            ) { when {
                key == "missing" -> MissingFolderCard(connection, threadId, cwd.orEmpty(), may, missing::check)
                limitAccount != null -> facts.limit?.let { limit ->
                    fun recover(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = answering.run("limit") {
                        connection.dispatch("thread.metadata.update") { put("threadId", threadId); putJsonObject("limitRecovery") { put("runId", limit.runId); put("resetAt", limit.resetAt); build() } }
                    }
                    LimitCard(limit, limitAccount, may, answering, { recover { put("autoResume", it) } }, { recover { put("snooze", it) } }) { navigator.sheet { UsageSheet(connection, limited) } }
                }
                shown != null -> PendingRequest(
                    connection, threadId, shown, facts.approvals.size, may, answering, nextModel?.takeIf { it.instanceId != saved?.instanceId }, unseen.isNotEmpty(),
                    pastedForCard, { pastedForCard = null },
                )
            } }
        }

        val message: @Composable (Boolean) -> Unit = { visible ->
            if (visible && own.focusAsked != 0) LaunchedEffect(own.focusAsked) {
                runCatching { focus.requestFocus() }
                // Or the keyboard would come again with the next visit.
                own.focusAsked = 0
            }
            MessageComposer(
                draft, place, catalog, selection, boundTo, mode, plan, primary, idle, dock = shape, line = line, summary = summary, queue = queue, rest = rest,
                now = { shown ->
                    if (!shape.slim && summary != null && shown !== rest?.line && shown.kind != NowLine.Kind.Queued) {
                        LiveProgress(shown, steps, queued, onNow, now.openSteps, compacting = control.compacting)
                    } else NowRow(shown, queued, shape.slim, if (shape.slim || shown === rest?.line) null else ({
                        if (shown.kind == NowLine.Kind.Queued) openQueue() else onNow(it)
                    }))
                },
                canSend = may && !leavingNow && !missing.value && (problem == null || !online || edit != null),
                placeholder = when {
                    facts.approvals.any { it.request?.responseCapability?.get("supportsFeedback").bool() == true } -> stringResource(R.string.composer_say_why_not)
                    facts.approvals.isNotEmpty() -> stringResource(R.string.composer_decline_and_say_what_to_do_instead)
                    edit != null -> stringResource(R.string.composer_queued_message)
                    control.running && LocalDensity.current.fontScale < 1.5f -> stringResource(R.string.composer_add_something_while_it_works)
                    control.running || facts.hasRuns -> stringResource(R.string.composer_reply)
                    else -> stringResource(R.string.composer_ask_anything)
                },
                commands = commands,
                onPrimary = { what, opposite ->
                    // A queued message is saved whether or not somebody stays for it.
                    (if (edit != null) graph.scope + Dispatchers.Main.immediate else scope).launch {
                        when (what) {
                            Primary.Stop -> askToStop()
                            Primary.Resume -> resume()
                            else -> draft.string.let { text ->
                                if (text == draft.underway) return@let
                                draft.underway = text
                                try { send(opposite) } finally { if (draft.underway == text) draft.underway = null }
                            }
                        }
                    }
                },
                onCommand = { word ->
                    when (word) {
                        "fork" -> scope.launch { fork() }
                        "clear" -> own.freshSession = true
                        "compact" -> scope.launch { command("/compact") }
                        "usage-limits" -> navigator.sheet { UsageSheet(connection, provider) }
                    }
                },
                onModel = { model(it) }, onMode = { own.runtimeMode = it }, onPlan = { own.plan = it },
                defaults = RunDefaults(shell?.runtimeMode ?: starts?.runtimeMode, if (shell != null) shell.interactionMode == "plan" else starts?.plan == true, null, if (edit != null) Applies.Queued else Applies.Next) { own.runtimeMode = null; own.plan = null },
                suggestion = offered, canCompact = compacts,
                offersUsage = provider?.usage != null,
                context = control.context, history = facts.history, readOnly = false, focus = focus,
                steering = if (primary == Primary.Steer || primary == Primary.Queue) Steering(primary == Primary.Steer, control.canSteer && !control.starting) else null,
                helpFor = if (edit == null) ThreadKey(connection.id, threadId) else null,
                draftsReply = may && facts.hasRuns && edit == null && !own.freshSession && !missing.value,
                draftWaits = if (facts.pending.isNotEmpty()) stringResource(R.string.composer_draft_waits_you) else if (control.running || control.compacting || unseen.isNotEmpty()) stringResource(R.string.composer_draft_waits_agent) else null,
                catchUp = catchUp, request = first?.item?.id,
                asked = facts.asked.takeIf { may && edit == null && !missing.value && unseen.isEmpty() && facts.limit == null && !facts.movedAway && offer == null },
                onSecret = { found ->
                    val card = first?.item?.takeIf { it.type == "secret_request" && it.fields.size <= 1 }
                    if (card != null) {
                        pastedForCard = found
                        requestChat?.folded = false
                    }
                    card != null
                },
                extraFiles = draft.change?.takeIf { it.stay.isNotEmpty() }?.let { change -> { KeptFiles(connection.id, change.stay) { gone -> draft.change = change.copy(stay = change.stay - gone) } } },
            )
        }
        // A request and the message are two uses of the same place. Keep their drafts and send paths separate.
        AnimatedContent(
            requestChat, contentAlignment = Alignment.BottomCenter,
            transitionSpec = { HandedOver.come.togetherWith(HandedOver.leave).using(SizeTransform(clip = true) { _, _ -> Springs.spatial() }) },
            label = "answer",
        ) { chat ->
            if (chat == null) message(requestChat == null)
            else {
                val previous = remember(chat) { first }
                val shown = first?.takeIf { chat === requestChat } ?: previous ?: return@AnimatedContent
                val answer = remember(chat) { answering }
                val dock = remember(chat, message) { RequestDock(chat, message) }
                CompositionLocalProvider(LocalRequestDock provides dock) {
                    PendingRequest(
                        connection, threadId, shown, facts.approvals.size, may && chat === requestChat, answer, nextModel?.takeIf { it.instanceId != saved?.instanceId }, unseen.isNotEmpty(),
                        pastedForCard, { pastedForCard = null },
                    )
                }
            }
        }
    }
}

/** Shrinking the editor changes which notices fit. Observe that here so the
 * editor itself does not have to compose a second time on the next frame. */
@Composable
private fun ColumnScope.DockNotices(
    shape: DockShape,
    showReturn: Boolean,
    returnToChat: @Composable () -> Unit,
    notices: @Composable () -> Unit,
) {
    val expanded = !shape.slim
    AnimatedVisibility(
        showReturn && expanded,
        enter = fadeIn(Springs.quick()) + expandVertically(Springs.spatial(), Alignment.Bottom),
        exit = fadeOut(Springs.quick()) + shrinkVertically(Springs.spatial(), Alignment.Bottom),
    ) { returnToChat() }
    AnimatedVisibility(
        expanded,
        enter = fadeIn() + expandVertically(Springs.spatial(), Alignment.Bottom),
        exit = fadeOut(Springs.quick()) + shrinkVertically(Springs.spatial(), Alignment.Bottom),
    ) { notices() }
}

/** What happened to feedback about the agent itself. Both empty means it is on its way. */
internal class Feedback(val id: String?, val error: String?)

@Composable
private fun KeptFiles(environmentId: String, files: List<Attachment>, onRemove: (Attachment) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(files.size, key = { files[it].id }) { index -> Chip("${short(files[index].name)}  ×", onClick = { onRemove(files[index]) }) }
    }
    @Suppress("UNUSED_EXPRESSION") environmentId
}

/** A thread an agent runs for another agent. It takes no messages, but it can lead to the one that does. */
@Composable
private fun SubagentBar(connection: EnvironmentConnection, facts: ThreadFacts, catalog: ModelCatalog, modifier: Modifier) {
    val navigator = LocalNavigator.current
    val shell = facts.shell ?: return
    val name = catalog.model(shell.modelSelection)?.name ?: shell.modelSelection.model
    val parent = shell.lineage.parentThreadId
    val workspace = connection.shell.collectAsStateWithLifecycle()
    val title = remember(workspace, parent) { derivedStateOf { workspace.value.threads[parent]?.title?.ifBlank { null } } }.value
    val running = facts.control.running
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 24.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                if (title != null) stringResource(if (running) R.string.composer_working_for else R.string.composer_worked_for, title)
                else stringResource(if (running) R.string.composer_working_for_another_thread else R.string.composer_worked_for_another_thread),
                Vita.type.label, maxLines = 2,
            )
            Text(listOf(name, catalog.summary(shell.modelSelection)).filter { it.isNotEmpty() }.joinToString(" · "), Vita.type.small, color = Vita.colors.muted, maxLines = 1)
        }
        if (parent != null) Button(stringResource(R.string.composer_return), tone = Tone.Quiet) { navigator.open(Route.Thread(connection.id, parent, title.orEmpty())) }
    }
}

/** Unknown counts as allowed, because the machine has the last word anyway. */
internal fun Set<String>?.allow(scope: Scope): Boolean = this == null || scope.wire in this

/** The computer's time, often enough for "2 h left". */
@Composable
private fun rememberClock(clock: () -> Long): Long {
    val owner = LocalLifecycleOwner.current
    val now by produceState(clock(), owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { value = clock(); delay(20_000) } } }
    return now
}

/** How hard the chosen model is to think, among what it offers, from 0 to 1. */
private fun ModelCatalog.effortShare(selection: ModelSelection?): Float {
    val option = options(selection).firstOrNull { !it.isSwitch && it.reasoning }
    val choices = option?.choices.orEmpty()
    val at = choices.indexOfFirst { it.id == option?.chosen?.id }
    return if (at < 0 || choices.size < 2) 0.5f else at / choices.lastIndex.toFloat()
}

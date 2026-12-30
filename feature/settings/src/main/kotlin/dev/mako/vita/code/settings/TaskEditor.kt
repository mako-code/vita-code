package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import java.time.ZoneId
import dev.mako.vita.code.ui.NumberDial
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloatAsState
import android.icu.util.MeasureUnit
import android.icu.text.MeasureFormat
import java.time.LocalTime
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.DictationButton
import dev.mako.vita.code.composer.DictationStatus
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.ClockDial
import dev.mako.vita.code.ui.kit.TimeDial
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.code.data.ScheduledDraft
import dev.mako.vita.code.data.pairing
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.searchModels
import dev.mako.vita.protocol.str
import java.time.Duration
import java.time.Instant
import java.time.format.TextStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

private const val WebhookPrompt = "Handle this webhook:\n{{body}}"
private val Machine.modeCeiling: String? get() = policy?.limits?.get("maxRuntimeMode").str()

/** Creates, resumes or changes a task. [path] is `new`, `new/<template>`, `draft/<command id>` or `edit/<task id>`. */
@Composable
fun TaskEditorPage(path: String, environmentId: String?, taskDraftId: String?, onBack: (() -> Unit)?) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val open = openSettings()
    val leave: () -> Unit = onBack ?: { open(SettingsPages.Tasks, null, null) }
    val editing = path.startsWith("edit/")
    val local = LocalGraph.current.scheduledDrafts
    val loaded by produceState(editing || local.all.value != null, local, editing) {
        if (!value) {
            local.all.filterNotNull().first()
            value = true
        }
    }
    // A reply can be lost after creation. Retrying with the original id updates the same task.
    val resuming = path.startsWith("draft/")
    val commandId = when {
        resuming -> path.removePrefix("draft/")
        taskDraftId != null -> taskDraftId
        else -> rememberSaveable(path, environmentId) { UUID.randomUUID().toString() }
    }
    // A switch changes the owner of the saved draft but not the original navigation entry.
    // Wait for that exact pairing, even when another computer is ready first.
    var owner by remember(commandId, loaded) {
        mutableStateOf(if (editing) null else local.all.value?.firstOrNull { it.commandId == commandId }?.pairing)
    }
    val machine = when {
        owner != null -> state.machines.find { it.connection.saved.pairing == owner && it.config != null }
        environmentId != null -> state.machines.find { it.id == environmentId && it.config != null }
        editing -> state.available.firstOrNull()
        else -> state.available.firstOrNull { it.may(Scope.OrchestrationOperate) } ?: state.available.firstOrNull()
    }
    LaunchedEffect(machine?.connection, loaded) {
        if (loaded && owner == null) owner = machine?.connection?.saved?.pairing
    }
    // But it begins only once the computer is there, with the projects and models it has now.
    val begun = remember(machine?.id) { booleanArrayOf(false) }
    if (machine?.ready == true) begun[0] = true
    var retry by remember(machine?.connection) { mutableIntStateOf(0) }
    val list = rememberTasks(machine, retry)
    val id = path.substringAfter("edit/", "")
    // The task as it was opened. The live one may change, or go, while the form is open.
    var opened by remember { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(list) { if (editing && opened == null) opened = list?.getOrNull()?.tasks?.find { it["id"].str() == id } }
    val title = stringResource(if (editing) R.string.settings_task_edit else R.string.settings_task_new)
    if (!loaded || machine == null || !begun[0] || (editing && opened == null)) {
        SettingPage(title, leave) {
            item {
                when {
                    !loaded || state.pending || (machine?.ready == true && list == null) -> Rows { LoadingRows(5) }
                    machine?.ready != true -> Empty(stringResource(R.string.settings_usage_offline), stringResource(R.string.settings_task_offline))
                    list?.isFailure == true -> Rows { TaskLoadFailure { retry++ } }
                    else -> Empty(stringResource(R.string.settings_task_gone_title), stringResource(R.string.settings_task_gone))
                }
            }
        }
        return
    }
    val template = TaskTemplate.entries.find { path == "new/${it.id}" }
    androidx.compose.runtime.key(machine.connection, path) {
        val pairing = machine.connection.saved.pairing
        // The local record is updated synchronously on a switch and on every edit.
        // Recreate from the latest edits if the destination reconnects.
        val fields = remember(commandId, pairing) {
            local.all.value?.firstOrNull { it.commandId == commandId && it.pairing == pairing }?.reopen()
        }
        if (resuming && fields == null) {
            SettingPage(title, leave) { item { Empty(title, stringResource(R.string.settings_task_draft_missing)) } }
        } else TaskForm(title, machine, state, opened, list?.getOrNull(), template, commandId, fields, { destination, portable ->
            val next = destination.connection.saved.pairing
            local.keep(portable.portable(destination.modeCeiling).local(next, commandId))
            owner = next
        }, leave)
    }
}

private fun startDraft(machine: Machine, state: ScopeState, template: TaskTemplate?, resources: Resources): TaskDraft {
    val projects = machine.projects.values
    val chosen = state.project?.members.orEmpty().filter { it.environmentId == machine.id }.map { it.project.id }
    val project = projects.find { it.id in chosen } ?: projects.find { it.pinnedAt != null && it.archivedAt == null } ?: projects.find { it.archivedAt == null }
    val draft = TaskDraft(projectId = project?.id, model = startModel(machine, project?.id))
    return if (template == null) draft else draft.copy(title = resources.getString(template.title), prompt = template.prompt, schedule = template.schedule)
}

/** The project's own default model, then the computer's, then whatever its first ready agent offers. */
private fun startModel(machine: Machine, projectId: String?): ModelSelection? {
    val project = projectId?.let { machine.projects[it] }
    val catalog = ModelCatalog.of(machine.config, projectId, project?.workspaceRoot)
    return catalog.pick(null, machine.config?.defaultModel(project, catalog), null)
}

@Composable
private fun TaskForm(
    title: String, machine: Machine, state: ScopeState, task: JsonObject?, list: TaskList?,
    template: TaskTemplate?, commandId: String, restored: TaskDraft?,
    onMachine: (Machine, TaskDraft) -> Unit, leave: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val context = LocalContext.current
    val view = LocalView.current
    val work = rememberCoroutineScope()
    var first by remember { mutableStateOf((task?.let(TaskDraft::of) ?: startDraft(machine, state, template, resources)).ahead(Instant.now())) }
    var draft by remember { mutableStateOf(restored?.portable(machine.modeCeiling)?.ahead(Instant.now()) ?: first) }
    val permission = draft.allowedMode(machine.modeCeiling)
    // Remember a tighter limit even if the policy later changes or we switch back.
    LaunchedEffect(permission) {
        if (permission != null && draft.runtimeMode != permission) {
            if (draft.runtimeMode == first.runtimeMode) first = first.copy(runtimeMode = permission)
            draft = draft.copy(runtimeMode = permission)
        }
    }
    val focus = LocalFocusManager.current
    var dialing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // What is said goes into a draft of its own, and from there into the form.
    val graph = LocalGraph.current
    val spoken = remember { graph.drafts.scratch(draft.prompt) }
    LaunchedEffect(spoken) { snapshotFlow { spoken.string }.collect { if (it != draft.prompt) draft = draft.copy(prompt = it) } }
    // While somebody writes, the time of a single run may pass. It moves on in the form itself, so what the dial shows is what is saved.
    if (draft.schedule.kind == TaskWhen.Once) WhileSeen(draft.schedule.runAt) {
        while (true) {
            delay(Duration.between(Instant.now(), draft.schedule.runAt).toMillis().coerceAtLeast(0) + 1)
            val now = Instant.now()
            // Both, since nobody has changed anything by that.
            first = first.ahead(now)
            draft = draft.ahead(now)
        }
    }
    val project = draft.projectId?.let { machine.projects[it] }
    val catalog = remember(machine.config, draft.projectId) { ModelCatalog.of(machine.config, draft.projectId, project?.workspaceRoot) }
    val bound = draft.threadId?.let { machine.connection.shell.value.threads[it] }
    // A task that continues a thread runs with that thread's model.
    val model = if (draft.threadId != null) bound?.modelSelection ?: draft.model else draft.model
    val refs = rememberBranches(machine, project?.workspaceRoot.takeIf { draft.place == TaskPlaceKind.Worktree })
    val base = draft.baseRef.trim().ifEmpty { refs?.getOrNull()?.let { all -> defaultBranch(all) } ?: "main" }
    val live = list?.tasks?.find { it["id"].str() == task?.get("id").str() }
    val gone = task != null && list != null && live == null
    val offersOnce = machine.config.can("oneTimeSchedules") || (task != null && first.schedule.kind == TaskWhen.Once)
    val threadModes = machine.config.can("scheduledTaskThreadModes")
    val gates = machine.config.can("scheduledTaskGateScripts")
    val denied = machine.policy?.takeIf { it.limits["webhookTasks"].bool() == false }?.organization
    val operates = machine.may(Scope.OrchestrationOperate)

    val local = graph.scheduledDrafts
    val pairing = machine.connection.saved.pairing
    var attempted by remember { mutableStateOf(false) }
    fun edited() = draft != first || restored != null || attempted
    var closed by remember { mutableStateOf(false) }
    if (task == null) {
        fun capture() = if (edited()) draft.copy(runtimeMode = permission.orEmpty()).local(pairing, commandId) else null
        fun persist(fields: ScheduledDraft?) {
            if (closed) return
            if (fields == null) local.remove(pairing, commandId) else local.keep(fields)
        }
        val fields = remember(draft, edited(), permission) { capture() }
        SideEffect { persist(fields) }
        // Android can dismiss the keyboard without taking focus away from the dial.
        // Commit its input before the activity stops, even when there is no next frame.
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
            if (dialing && !closed) {
                focus.clearFocus(force = true)
                persist(capture())
            }
        }
        LifecycleStartEffect(local, commandId) {
            onStopOrDispose { local.finishWriting() }
        }
    }
    fun clear() {
        closed = true
        if (task == null) local.remove(pairing, commandId)
    }
    val ways = rememberWays(
        edited(), saving, leave, onDiscard = { clear() },
        discardDetail = if (task == null) stringResource(R.string.settings_task_discard_local) else null,
    )

    fun save() {
        // Whoever still types a time or a number is done with it, and what was typed counts.
        if (dialing) focus.clearFocus(force = true)
        val chosen = model
        problem = null
        val request = try {
            if (chosen == null || catalog.model(chosen) == null && draft.threadId == null) throw TaskProblemException(TaskProblem.Incomplete)
            if (project == null) { problem = resources.getString(R.string.settings_task_project_gone); return Haptics.reject(view).let { } }
            val mode = draft.allowedMode(machine.modeCeiling) ?: return
            taskRequest(draft, task, live, catalog.normalize(chosen), mode, base, threadModes, gates, commandId)
        } catch (error: TaskProblemException) {
            Haptics.reject(view)
            problem = when (error.problem) {
                TaskProblem.Incomplete -> resources.getString(R.string.settings_task_incomplete)
                TaskProblem.Interval -> resources.getString(R.string.settings_task_bad_interval)
                TaskProblem.Age -> resources.getString(R.string.settings_task_bad_age, TaskSchedule.MaxAgeMinutes)
                TaskProblem.Filter -> resources.getString(R.string.settings_task_bad_filter, error.row)
                TaskProblem.Keys -> resources.getString(R.string.settings_task_bad_keys)
            }
            return
        }
        saving = true
        if (task == null) {
            // A template can be submitted without typing. Keep the ID even in that case.
            attempted = true
            local.keep(draft.copy(runtimeMode = permission.orEmpty()).local(pairing, commandId))
        }
        work.launch {
            if (task == null) local.flush()
            attempt { machine.connection.call("scheduledTasks.upsert", request) }.onSuccess {
                clear()
                Haptics.commit(view)
                saving = false
                ways.done()
            }.onFailure {
                Haptics.reject(view)
                saving = false
                problem = it.message ?: resources.getString(R.string.settings_task_save_failed)
            }
        }
    }

    // Turned off or on a timer, a task the policy forbids can still be saved.
    val refusal = denied?.takeIf { draft.schedule.kind == TaskWhen.Webhook && draft.enabled }?.let { stringResource(R.string.settings_task_webhook_denied, it) }
    val stop = when {
        gone -> stringResource(R.string.settings_task_gone)
        !machine.ready -> stringResource(R.string.settings_task_offline)
        !operates -> stringResource(R.string.settings_task_denied)
        draft.schedule.kind == TaskWhen.Once && !offersOnce -> stringResource(R.string.settings_task_once_old)
        refusal != null -> refusal
        permission == null -> stringResource(R.string.settings_task_review_access)
        restored != null && project == null -> stringResource(R.string.settings_task_project_gone)
        else -> null
    }
    // The model of a thread is the thread's own matter.
    val lacking = if (draft.threadId != null || model == null) null else catalog.problem(model) ?: if (catalog.model(model) == null) stringResource(R.string.setup_task_model, machine.label) else null
    val ready = !saving && stop == null && !(draft.place == TaskPlaceKind.Worktree && draft.baseRef.isBlank() && project != null && refs == null)
    val act = stringResource(if (saving) R.string.settings_saving else if (task == null) R.string.settings_task_create else R.string.settings_save)
    val go by rememberUpdatedState { save() }
    SettingPage(
        title, ways.back,
        footer = {
            // Says when it runs and what keeps it from that, right above the button it is about.
            Column(Modifier.layout { measurable, constraints ->
                // A long server error must leave room for the form and the save button.
                val message = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight / 3))
                layout(message.width, message.height) { message.place(0, 0) }
            }.verticalScroll(rememberScrollState())) {
                if (stop == null) NextRuns(draft, list?.zone, live?.takeIf { TaskSchedule.of(it["schedule"].obj()) == draft.schedule }?.get("nextRunAt").str(), machine.label)
                Problem(problem ?: stop ?: lacking, Modifier.padding(horizontal = 4.dp))
            }
            PageDock(remember(act, ready) { DockForm.Actions(null, null, DockAct(act, ready) { go() }) })
            DockRoom()
        },
    ) {
        section("what") {
            FormField(draft.title, { draft = draft.copy(title = it) }, stringResource(R.string.settings_task_name), nameless = true, style = Vita.type.title)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FormField(draft.prompt, { draft = draft.copy(prompt = it); spoken.setText(it) }, stringResource(R.string.settings_task_prompt), Modifier.weight(1f), singleLine = false, nameless = true)
                DictationButton(spoken)
            }
            DictationStatus(spoken)
            val machines = state.machines.filter { it.ready || it.id == machine.id }
            if (task == null && machines.size > 1) PickRow(
                stringResource(R.string.settings_machine), machines.map { Choice(it.id, it.label) }, machine.id, enabled = !saving,
            ) { id ->
                if (!saving && id != machine.id) {
                    focus.clearFocus(force = true)
                    onMachine(machines.first { it.id == id }, draft.portable(machine.modeCeiling))
                }
            }
            val projects = machine.projects.values.filter { it.archivedAt == null || it.id == draft.projectId }.sortedBy { it.title.lowercase() }
            ValueRow(stringResource(R.string.settings_scope_project), project?.title ?: stringResource(R.string.settings_task_choose)) {
                navigator.sheet { close ->
                    SearchPicker(resources.getString(R.string.settings_scope_project), projects.map { Choice(it.id, it.title, it.workspaceRoot) }, draft.projectId) { chosen ->
                        val next = draft.inProject(chosen, first.takeIf { task != null })
                        // A model nobody chose follows the project.
                        draft = if (task == null && (draft.model == null || draft.model == startModel(machine, draft.projectId))) next.copy(model = startModel(machine, chosen)) else next
                        close()
                    }
                }
            }
            LinkRow(
                stringResource(R.string.settings_model), catalog.model(model)?.let { it.shortName ?: it.name } ?: model?.model ?: stringResource(R.string.settings_task_choose),
                if (draft.threadId != null) stringResource(R.string.settings_task_model_thread) else null, enabled = draft.threadId == null,
            ) { navigator.sheet { close -> TaskModelSheet(catalog, draft.model, { draft = draft.copy(model = it) }, close) } }
            val policies = listOfNotNull(machine.policy)
            val choices = runtimeChoices(policies, resources)
            if (permission == null) {
                // PickRow disables a sole choice. Here the user must still confirm it.
                choices.filter { option ->
                    option.refusal == null && option.value?.let { mode ->
                        draft.copy(runtimeMode = mode).allowedMode(machine.modeCeiling) == mode
                    } == true
                }.forEach { option ->
                    ChoiceRow(option.title, false, option.detail) { draft = draft.copy(runtimeMode = checkNotNull(option.value)) }
                }
            } else PickRow(stringResource(R.string.settings_agents_may), choices, permission) {
                if (it != null) draft = draft.copy(runtimeMode = it)
            }
        }
        section("when", resources.getString(R.string.settings_task_when)) {
            When(draft, first, list, denied, offersOnce, resources, context, { dialing = it }) {
                // A request brings a prompt along, and what is said goes behind it.
                if (it.prompt != draft.prompt) spoken.setText(it.prompt)
                draft = it
            }
        }
        if (threadModes || draft.threadId != null) section("thread", resources.getString(R.string.settings_task_thread), resources.getString(R.string.settings_task_thread_note).takeIf { draft.thread != TaskThread.New }) {
            Destination(machine, draft, threadModes, resources) { draft = it }
        }
        if (draft.threadId == null) section("place", resources.getString(R.string.settings_task_place)) {
            PickRow(
                stringResource(R.string.settings_task_run_in),
                listOf(
                    Choice(TaskPlaceKind.Worktree, stringResource(R.string.settings_where_copy), stringResource(R.string.settings_where_copy_detail)), Choice(TaskPlaceKind.Project, stringResource(R.string.settings_task_checkout), stringResource(R.string.settings_task_checkout_detail)),
                    Choice(TaskPlaceKind.Checkout, stringResource(R.string.settings_task_folder), stringResource(R.string.settings_task_folder_detail)),
                ), draft.place,
            ) { draft = draft.copy(place = it) }
            when (draft.place) {
                TaskPlaceKind.Worktree -> {
                    val name = stringResource(R.string.settings_task_base)
                    LinkRow(name, if (refs == null && draft.baseRef.isBlank()) stringResource(R.string.settings_checking) else base, enabled = refs?.getOrNull() != null) {
                        val names = refs?.getOrNull().orEmpty().map { it.name }.distinct()
                        navigator.sheet { close -> SearchPicker(name, names.map { Choice(it, it) }, base) { draft = draft.copy(baseRef = it); close() } }
                    }
                    SwitchRow(stringResource(R.string.settings_copies_remote), draft.fromRemote) { draft = draft.copy(fromRemote = it) }
                }
                TaskPlaceKind.Checkout -> FormField(draft.checkoutPath, { draft = draft.copy(checkoutPath = it) }, stringResource(R.string.settings_task_path))
                TaskPlaceKind.Project -> Unit
            }
        }
        if (draft.schedule.kind == TaskWhen.Webhook) section("webhook", resources.getString(R.string.settings_task_requests), resources.getString(R.string.settings_task_prompt_values)) {
            if (restored?.schedule?.kind == TaskWhen.Webhook) Explain(stringResource(R.string.settings_task_review_webhook))
            Webhook(machine, live, draft.schedule) { draft = draft.copy(schedule = it) }
        }
        if (gates && draft.schedule.kind != TaskWhen.Webhook) section("gate", note = resources.getString(R.string.settings_task_gate_note)) {
            FormField(draft.gate, { draft = draft.copy(gate = it) }, stringResource(R.string.settings_task_gate), singleLine = false, style = if (draft.gate.isEmpty()) Vita.type.body else Vita.type.code)
        }
        section("on") { SwitchRow(stringResource(R.string.settings_task_enabled), draft.enabled) { draft = draft.copy(enabled = it) } }
    }
}

/** The next two runs, here and on the computer, or that there will be none. */
@Composable
private fun NextRuns(draft: TaskDraft, zone: String?, known: String?, machine: String) {
    val resources = LocalResources.current
    val context = LocalContext.current
    var now by remember { mutableStateOf(Instant.now()) }
    WhileSeen { while (true) { now = Instant.now(); delay(30_000) } }
    val there = remember(zone) { zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } }
    val runs = remember(draft.schedule, there, known, now) { nextRuns(draft.schedule, there, now, known?.let { runCatching { Instant.parse(it) }.getOrNull() }) }
    val words = when {
        draft.schedule.kind == TaskWhen.Webhook -> return
        !draft.enabled -> stringResource(R.string.setup_task_paused)
        runs.isEmpty() -> return
        else -> {
            val clock24 = android.text.format.DateFormat.is24HourFormat(context)
            // The computer counts an interval from the moment it has the task, so before that nobody knows the minute.
            val title = if (draft.schedule.kind == TaskWhen.Interval && known == null) R.string.setup_task_about else R.string.setup_task_next
            (listOf(stringResource(title)) + runs.map { runText(it, ZoneId.systemDefault(), there, machine, clock24, resources) }).joinToString("\n")
        }
    }
    Text(words, Vita.type.small, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), color = Vita.colors.muted)
}

@Composable
private fun When(draft: TaskDraft, first: TaskDraft, list: TaskList?, denied: String?, offersOnce: Boolean, resources: Resources, context: android.content.Context, onDialing: (Boolean) -> Unit, onChange: (TaskDraft) -> Unit) {
    val schedule = draft.schedule
    val dial = Modifier.onFocusChanged { onDialing(it.hasFocus) }
    val kinds = TaskWhen.entries.filter {
        it == schedule.kind || ((it != TaskWhen.Once || offersOnce) && (it != TaskWhen.Webhook || denied == null || first.schedule.kind == TaskWhen.Webhook))
    }
    fun set(next: TaskSchedule) = onChange(draft.copy(schedule = next))
    fun choose(kind: TaskWhen) {
        val next = schedule.copy(kind = kind)
        onChange(draft.copy(schedule = next, prompt = if (kind == TaskWhen.Webhook) draft.prompt.ifBlank { WebhookPrompt } else draft.prompt).ahead(Instant.now()))
    }
    PickRow(
        stringResource(R.string.settings_task_runs),
        kinds.map { Choice(it, stringResource(when (it) { TaskWhen.Time -> R.string.settings_kind_time; TaskWhen.Once -> R.string.settings_kind_once; TaskWhen.Interval -> R.string.settings_kind_interval; TaskWhen.Webhook -> R.string.settings_kind_webhook })) },
        schedule.kind,
    ) { choose(it) }
    when (schedule.kind) {
        TaskWhen.Time -> {
            val zone = zoneText(list?.zone, null)
            ClockDial(runCatching { LocalTime.parse(schedule.time.padStart(5, '0')) }.getOrDefault(LocalTime.of(9, 0)), dial.padding(top = 8.dp)) { set(schedule.copy(time = "%02d:%02d".format(java.util.Locale.ROOT, it.hour, it.minute))) }
            if (zone != null) Text("${stringResource(R.string.settings_task_zone)}  ·  $zone", Vita.type.small.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(horizontal = RowEdge).padding(top = 8.dp), color = Vita.colors.muted)
            // At least one day stays, because a task on no day would never run.
            Days(schedule.days) { day -> set(schedule.copy(days = if (day !in schedule.days) schedule.days + day else if (schedule.days.size > 1) schedule.days - day else schedule.days)) }
            Text(daysText(schedule.days, resources), Vita.type.value.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(start = RowEdge, end = RowEdge, bottom = 12.dp), color = Vita.colors.muted)
        }
        TaskWhen.Once -> {
            TimeDial(schedule.runAt!!.toEpochMilli(), dial.padding(vertical = 8.dp), days = 731) { set(schedule.copy(runAt = Instant.ofEpochMilli(maxOf(it, System.currentTimeMillis() + 60_000)))) }
        }
        TaskWhen.Interval -> {
            val every = schedule.intervalMs
            val now = every ?: Every.first() * 60_000L
            // The mark before it, and how far past that a typed number lies.
            val at = Every.indexOfLast { it * 60_000L <= now }.coerceAtLeast(0)
            val past = Every.getOrNull(at + 1)?.let { next -> (now / 60_000f - Every[at]) / (next - Every[at]) } ?: 0f
            val index = if (past > 0.5f) at + 1 else at
            val scale = remember { Scale(Every.size, { Every[it] * 60_000L }, { if (Every[it] % 60 == 0) Mark.Whole else Mark.Quarter }) { if (it % 2 == 0) shortTime(Every[it] * 60_000L) else null } }
            NumberDial(
                stringResource(R.string.settings_task_minutes), scale, index, shortTime(now), dial, about = intervalText(now, resources), between = if (index > at) past - 1f else past,
                describe = { intervalText(it, resources) }, onType = { if (it >= 1) set(schedule.copy(minutes = if (it % 1 == 0.0) "${it.toLong()}" else "$it")) },
            ) { set(schedule.copy(minutes = "${Every[it]}")) }
        }
        TaskWhen.Webhook -> Unit
    }
}

/** Minutes that people think in, from one to two weeks. */
private val Every = listOf(1, 2, 3, 5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720, 1_440, 2_880, 4_320, 10_080, 20_160)

/** The largest whole unit, such as "6h". */
private fun shortTime(ms: Long): String {
    val (unit, size) = listOf(MeasureUnit.DAY to 86_400_000L, MeasureUnit.HOUR to 3_600_000L).firstOrNull { ms % it.second == 0L } ?: (MeasureUnit.MINUTE to 60_000L)
    return measured(MeasureFormat.FormatWidth.NARROW, listOf(unit to ms / size))
}

/** The week in one bar. Chosen days that follow each other are one white stretch. */
@Composable
private fun Days(chosen: Set<Int>, onToggle: (Int) -> Unit) {
    // The week starts where the user's calendar starts it.
    val start = java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek.value % 7
    val week = (0..6).map { (start + it) % 7 }
    val colors = Vita.colors
    val view = LocalView.current
    val filled = week.map { day -> animateFloatAsState(if (day in chosen) 1f else 0f, Springs.settle(), label = "day") }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp, bottom = 10.dp).background(colors.lifted, Shapes.button).padding(4.dp).drawBehind {
            val wide = size.width / 7
            val round = CornerRadius(14.dp.toPx())
            for (index in 0..6) {
                val much = filled[index].value
                if (much <= 0.01f) continue
                val at = if (layoutDirection == LayoutDirection.Ltr) index else 6 - index
                drawRoundRect(colors.accent, Offset(wide * at, 0f), Size(wide, size.height), round, alpha = much)
                // Closes the notch to the day after it.
                val next = if (index < 6) minOf(much, filled[index + 1].value) else 0f
                if (next > 0f) drawRect(colors.accent, Offset(wide * (if (layoutDirection == LayoutDirection.Ltr) at + 0.5f else at - 0.5f), 0f), Size(wide, size.height), alpha = next)
            }
        },
    ) {
        week.forEachIndexed { index, day ->
            val on = day in chosen
            val name = dayName(day, TextStyle.FULL_STANDALONE)
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).semantics(mergeDescendants = true) { role = Role.Checkbox; toggleableState = ToggleableState(on); contentDescription = name }
                    .press { Haptics.tick(view); onToggle(day) },
                contentAlignment = Alignment.Center,
            ) { AtMostScale(1.4f) { Text(dayName(day, TextStyle.NARROW_STANDALONE), Vita.type.label, Modifier.clearAndSetSemantics { }, color = lerp(colors.muted, colors.onAccent, filled[index].value.coerceIn(0f, 1f))) } }
        }
    }
}

@Composable
private fun Destination(machine: Machine, draft: TaskDraft, modes: Boolean, resources: Resources, onChange: (TaskDraft) -> Unit) {
    val navigator = LocalNavigator.current
    if (modes) PickRow(
        stringResource(R.string.settings_task_runs_go),
        listOf(
            Choice(TaskThread.New, stringResource(R.string.settings_thread_new), stringResource(R.string.settings_thread_new_detail)),
            Choice(TaskThread.Continue, stringResource(R.string.settings_thread_continue), stringResource(R.string.settings_thread_continue_detail)),
            Choice(TaskThread.Fresh, stringResource(R.string.settings_thread_fresh), stringResource(R.string.settings_thread_fresh_detail)),
        ), draft.thread,
    ) { onChange((if (it == TaskThread.New) draft.unbound() else draft).copy(thread = it)) }
    if (draft.thread == TaskThread.New) return
    val threads = machine.connection.shell.value.threads
    val name = draft.threadId?.let { threads[it]?.title ?: stringResource(R.string.settings_thread_older) } ?: stringResource(R.string.settings_thread_first_run)
    ValueRow(stringResource(R.string.settings_task_thread), name, enabled = draft.projectId != null) {
        navigator.sheet { close -> ThreadPicker(machine, draft.projectId.orEmpty(), draft.threadId, modes) { id -> onChange(if (id == null) draft.unbound() else draft.copy(threadId = id)); close() } }
    }
    if (draft.thread == TaskThread.Continue && machine.config.can("scheduledTaskSendMode")) PickRow(
        stringResource(R.string.settings_delivery),
        listOf(Choice("queue", stringResource(R.string.settings_when_done), stringResource(R.string.settings_delivery_queue)), Choice("auto", stringResource(R.string.settings_right_away), stringResource(R.string.settings_delivery_steer))), draft.sendMode,
    ) { onChange(draft.copy(sendMode = it)) }
}

/** The project's threads. A search also reaches old settled ones that the list leaves out. */
@Composable
private fun ThreadPicker(machine: Machine, projectId: String, chosen: String?, mayBeNew: Boolean, onPick: (String?) -> Unit) = SettingSheet(stringResource(R.string.settings_task_thread)) {
    var query by remember { mutableStateOf("") }
    val shell = machine.connection.shell.value
    val here = remember(shell) { shell.threads.values.filter { it.projectId == projectId && it.lineage.listed && it.archivedAt == null && it.deletedAt == null }.sortedByDescending { it.updatedAt }.map { it.id to it.title } }
    val found by produceState(emptyList<Pair<String, String>>(), query) {
        value = emptyList()
        val words = query.trim()
        if (words.length < 2) return@produceState
        delay(250)
        attempt {
            machine.connection.call("orchestration.searchThreads", buildJsonObject {
                put("query", words.take(200))
                put("limit", 30)
                put("titlesOnly", true)
                put("projectIds", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(projectId))))
                shell.olderSettled?.let { put("olderSettledBefore", it.before) }
            }).obj()?.get("threads").arr().orEmpty().mapNotNull { it.obj() }.filter { it["projectId"].str() == projectId && it["archivedAt"].str() == null }.map { it["id"].str().orEmpty() to it["title"].str().orEmpty() }
        }.onSuccess { value = it }
    }
    TextBox(query, { query = it }, stringResource(R.string.settings_find), Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), leading = Icons.Search)
    val all = (here.filter { has(query, it.second) } + found).distinctBy { it.first }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false)) {
        if (mayBeNew && query.isBlank()) item { ChoiceRow(stringResource(R.string.settings_thread_first_run), chosen == null, stringResource(R.string.settings_thread_first_run_detail)) { onPick(null) } }
        items(all.size, key = { all[it].first }) { index -> ChoiceRow(all[index].second, all[index].first == chosen) { onPick(all[index].first) } }
        if (all.isEmpty()) item { ValueRow(stringResource(R.string.settings_no_results)) }
    }
}

/** Something else to choose where a model is asked for, such as none. */
internal class ModelExtra(val name: String, val detail: String? = null, val chosen: Boolean = false, val onPick: () -> Unit)

/** Chooses a model and then its options. [extras] stand above the models. */
@Composable
internal fun TaskModelSheet(
    catalog: ModelCatalog, first: ModelSelection?, onPick: (ModelSelection) -> Unit, close: () -> Unit,
    title: String = stringResource(R.string.settings_model), extras: List<ModelExtra> = emptyList(),
) {
    var selection by remember { mutableStateOf(first) }
    var query by remember { mutableStateOf("") }
    var choosing by remember { mutableStateOf(first == null || catalog.model(first) == null) }
    val names = remember(catalog) { catalog.providers.associate { it.instanceId to it.name } }
    fun set(next: ModelSelection) {
        selection = next
        onPick(next)
    }
    SettingSheet(title) {
        if (choosing) {
            TextBox(query, { query = it }, stringResource(R.string.settings_find), Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), leading = Icons.Search)
            val found = remember(query, catalog) { if (query.isBlank()) catalog.usable else searchModels(catalog.usable, query) }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false)) {
                if (query.isBlank()) items(extras.size, key = { "extra $it" }) { index ->
                    val extra = extras[index]
                    ChoiceRow(extra.name, extra.chosen, extra.detail) { close(); extra.onPick() }
                }
                items(found.size, key = { found[it].key }) { index ->
                    val one: CatalogModel = found[index]
                    ChoiceRow(one.name, catalog.model(selection)?.key == one.key, names[one.instanceId]) {
                        set(catalog.normalize(ModelSelection(one.instanceId, one.slug)))
                        if (catalog.options(selection).isEmpty()) close() else choosing = false
                    }
                }
                if (found.isEmpty()) item { ValueRow(stringResource(R.string.settings_no_results)) }
            }
            return@SettingSheet
        }
        val now = selection ?: return@SettingSheet
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Rows {
                ValueRow(catalog.model(now)?.name ?: now.model, names[now.instanceId]) { choosing = true }
                catalog.options(now).forEach { option ->
                if (option.isSwitch) ToggleRow(option.label, option.on, note = option.description) { set(catalog.change(now, option.id, JsonPrimitive(it))) }
                else {
                    val choices = option.choices.orEmpty().filter { it.id !in option.typedOnly }
                    PickRow(option.label, choices.map { Choice(it.id, it.label, it.description) }, option.chosen?.id) { set(catalog.change(now, option.id, JsonPrimitive(it))) }
                }
            } }
        }
        Button(stringResource(R.string.settings_done), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp), onClick = close)
    }
}

/** The branch a task starts from when nobody chose one, by the server's own rule. */
private fun defaultBranch(all: List<Branch>): String? =
    (all.find { it.default } ?: listOf("main", "master").firstNotNullOfOrNull { name -> all.find { it.name == name || it.name == "origin/$name" } })?.name

private class Branch(val name: String, val default: Boolean)

@Composable
private fun rememberBranches(machine: Machine, folder: String?): Result<List<Branch>>? {
    var answer by remember(machine.id, folder) { mutableStateOf<Result<List<Branch>>?>(null) }
    // What the connection was lost over is asked again once it is back.
    LaunchedEffect(machine.id, folder, machine.ready) {
        if (folder == null || !machine.ready || answer?.isSuccess == true) return@LaunchedEffect
        answer = null
        answer = attempt {
            machine.connection.call("vcs.listRefs", buildJsonObject { put("cwd", folder); put("limit", 100) }).obj()?.get("refs").arr().orEmpty().mapNotNull { it.obj() }
                .map { Branch(it["name"].str().orEmpty(), it["isDefault"].bool() == true) }
        }
    }
    return answer
}

@Composable
private fun Webhook(machine: Machine, live: JsonObject?, schedule: TaskSchedule, onChange: (TaskSchedule) -> Unit) {
    val copy = rememberCopy(sensitive = true)
    val work = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var fine by remember { mutableStateOf(schedule.replayKey + schedule.coalesceKey + schedule.maxAge != "") }
    val endpoint = live?.get("webhook").obj()
    if (endpoint != null) {
        val public = endpoint["url"].str()
        val address = public ?: (machine.connection.baseUrl.trimEnd('/') + endpoint["path"].str().orEmpty())
        ValueRow(stringResource(R.string.settings_webhook_address), stringResource(R.string.settings_copy)) { copy(address) }
        Text(address, Vita.type.code, Modifier.padding(horizontal = RowEdge).padding(bottom = 12.dp), color = Vita.colors.muted)
        if (public == null) Explain(stringResource(R.string.settings_webhook_reach))
        AskRow(
            stringResource(R.string.settings_webhook_rotate), stringResource(R.string.settings_webhook_rotate_title), stringResource(R.string.settings_webhook_rotate),
            detail = stringResource(R.string.settings_webhook_rotate_detail), enabled = machine.may(Scope.OrchestrationOperate),
        ) {
            problem = null
            work.launch { attempt { machine.connection.call("scheduledTasks.rotateWebhookToken", change("id", live?.get("id") ?: JsonPrimitive(""))) }.onFailure { problem = it.message } }
        }
        Problem(problem)
    } else {
        ValueRow(stringResource(R.string.settings_webhook_address), stringResource(R.string.settings_webhook_later))
    }
    if (schedule.signature != null) ValueRow(stringResource(R.string.settings_webhook_signature), stringResource(R.string.settings_webhook_signature_detail, schedule.signature["header"].str().orEmpty()))
    schedule.filters.forEachIndexed { index, filter ->
        fun set(next: WebhookFilter) = onChange(schedule.copy(filters = schedule.filters.toMutableList().apply { this[index] = next }))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FormField(filter.path, { set(filter.copy(path = it)) }, stringResource(R.string.settings_filter_path), Modifier.weight(1f), nameless = true)
            IconButton(Icons.Close, stringResource(R.string.settings_filter_remove, index + 1), tint = Vita.colors.muted) { onChange(schedule.copy(filters = schedule.filters.filterIndexed { at, _ -> at != index })) }
        }
        PickRow(
            stringResource(R.string.settings_filter_test),
            FilterTest.entries.map { Choice(it, stringResource(when (it) { FilterTest.Equals -> R.string.settings_test_equals; FilterTest.NotEquals -> R.string.settings_test_not; FilterTest.OneOf -> R.string.settings_test_one_of; FilterTest.StartsWith -> R.string.settings_test_starts; FilterTest.Exists -> R.string.settings_test_exists })) },
            filter.test,
        ) { set(filter.copy(test = it)) }
        if (filter.test != FilterTest.Exists) FormField(filter.value, { set(filter.copy(value = it)) }, stringResource(if (filter.test == FilterTest.OneOf) R.string.settings_filter_values else R.string.settings_filter_value))
    }
    if (schedule.filters.size < TaskSchedule.MostFilters) LinkRow(stringResource(R.string.settings_filter_add), detail = stringResource(R.string.settings_filter_add_detail).takeIf { schedule.filters.isEmpty() }) { onChange(schedule.copy(filters = schedule.filters + WebhookFilter())) }
    SwitchRow(stringResource(R.string.settings_webhook_repeat), fine, stringResource(R.string.settings_webhook_repeat_detail)) {
        fine = it
        if (!it) onChange(schedule.copy(replayKey = "", coalesceKey = "", coalesceWindow = "", maxAge = ""))
    }
    Reveal(fine) {
        CardRows {
            val number = KeyboardOptions(keyboardType = KeyboardType.Number)
            FormField(schedule.maxAge, { onChange(schedule.copy(maxAge = it)) }, stringResource(R.string.settings_webhook_age), keyboard = number)
            FormField(schedule.replayKey, { onChange(schedule.copy(replayKey = it)) }, stringResource(R.string.settings_webhook_replay))
            FormField(schedule.coalesceKey, { onChange(schedule.copy(coalesceKey = it)) }, stringResource(R.string.settings_webhook_coalesce))
            FormField(schedule.coalesceWindow, { onChange(schedule.copy(coalesceWindow = it)) }, stringResource(R.string.settings_webhook_window), keyboard = number)
        }
    }
}

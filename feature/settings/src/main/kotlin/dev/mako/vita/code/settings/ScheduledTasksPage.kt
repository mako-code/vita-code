package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import android.content.Context
import android.content.res.Resources
import android.icu.text.MeasureFormat
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.data.pairing
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The tasks of one computer, and the zone its clock times mean. */
class TaskList(val tasks: List<JsonObject>, val zone: String?)

@Composable
fun rememberTasks(machine: Machine?, retry: Int = 0): Result<TaskList>? {
    if (machine?.ready != true) return null
    // A previous computer's list cannot tell us whether this one has the task.
    return key(machine.connection, retry) {
        produceState<Result<TaskList>?>(null) {
            machine.connection.follow("scheduledTasks.subscribe").catch { value = Result.failure(it) }.collect { now ->
                val data = now.obj()
                val tasks = data?.get("tasks").arr()
                value = if (data == null || tasks == null) Result.failure(IllegalStateException("Missing task list"))
                else Result.success(TaskList(tasks.mapNotNull { it.obj() }, data["timeZone"].str()))
            }
        }.value
    }
}

@Composable
internal fun TaskLoadFailure(onRetry: () -> Unit) {
    ValueRow(stringResource(R.string.settings_tasks_failed))
    ValueRow(stringResource(R.string.settings_check_again), onClick = onRetry)
}

/** Ready-made tasks for a computer that has none. The prompt goes to the agent, so it stays in English. */
enum class TaskTemplate(val id: String, val title: Int, val detail: Int, val prompt: String, val schedule: TaskSchedule) {
    Dependencies("dependency-check", R.string.settings_template_dependencies, R.string.settings_template_dependencies_detail, "Update outdated dependencies and open a PR if tests pass.", TaskSchedule(time = "02:00", days = (0..6).toSet())),
    Issues("triage-issues", R.string.settings_template_issues, R.string.settings_template_issues_detail, "Label and summarize issues opened since yesterday.", TaskSchedule(time = "09:30")),
    Flaky("flaky-tests", R.string.settings_template_flaky, R.string.settings_template_flaky_detail, "Rerun the flaky suite and report tests that failed twice.", TaskSchedule(TaskWhen.Interval, minutes = "360")),
}

@Composable
fun ScheduledTasksPage(environmentId: String?, onBack: (() -> Unit)?) {
    val open = openSettings()
    val resources = LocalResources.current
    EachComputerPage(
        stringResource(R.string.settings_page_tasks), onBack,
        actions = { state ->
            val first = state.available.firstOrNull {
                (environmentId == null || it.id == environmentId) && it.may(Scope.OrchestrationOperate)
            }?.id
            if (first != null) IconButton(Icons.Plus, stringResource(R.string.settings_task_new), Modifier.spot(Spot.TaskNew)) { open("${SettingsPages.Tasks}/new", first, null) }
        },
    ) { state ->
        val targets = state.available.filter { environmentId == null || it.id == environmentId }
        if (targets.isEmpty()) item {
            Empty(stringResource(R.string.settings_usage_offline), stringResource(R.string.settings_task_offline))
        }
        targets.forEach { machine -> machineTasks(machine, state, resources) }
    }
}

private fun LazyListScope.machineTasks(machine: Machine, state: ScopeState, resources: Resources) = item(key = "tasks:${machine.id}", contentType = "tasks") {
    val open = openSettings()
    var retry by remember(machine.connection) { mutableIntStateOf(0) }
    val drafts by LocalGraph.current.scheduledDrafts.all.collectAsStateWithLifecycle()
    val waiting = drafts.orEmpty().filter { it.pairing == machine.connection.saved.pairing }
    val answer = rememberTasks(machine, retry)
    val projects = if (state.projectSelected) state.targets.filter { it.environmentId == machine.id }.mapNotNull { it.projectId }.toSet() else null
    val list = answer?.getOrNull()
    val shown = list?.tasks.orEmpty().filter { projects == null || it["projectId"].str() in projects }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (shown.any { it["enabled"].bool() != false && it["nextRunAt"].str() != null && it["blockedByPolicy"].str() == null }) {
        WhileSeen { while (true) { now = System.currentTimeMillis(); delay(30_000) } }
    }
    Column(Modifier.padding(bottom = 12.dp)) {
        Rows(title = machine.label.takeIf { state.available.size > 1 }) {
            waiting.forEach { draft ->
                OpenRow(stringResource(R.string.settings_task_continue_draft), draft.title.ifBlank { stringResource(R.string.settings_task_new) }) {
                    open("${SettingsPages.Tasks}/draft/${draft.commandId}", machine.id, null)
                }
            }
            when {
                answer == null -> LoadingRows(3)
                answer.isFailure -> TaskLoadFailure { retry++ }
                shown.isEmpty() -> {
                    ValueRow(stringResource(if (projects == null) R.string.settings_tasks_none else R.string.settings_tasks_none_project))
                    Explain(stringResource(R.string.settings_tasks_none_detail))
                }
            }
            shown.forEach { task ->
                key(task["id"].str()) { TaskRow(machine, task, list?.zone, now) }
            }
        }
        // Ideas are for someone who has no task yet, not for an empty filter.
        if (list != null && list.tasks.isEmpty() && machine.may(Scope.OrchestrationOperate)) Rows(Modifier.padding(top = 12.dp), stringResource(R.string.settings_task_ideas)) {
            TaskTemplate.entries.forEach { template ->
                OpenRow(stringResource(template.title), scheduleText(template.schedule, null, null, resources, LocalContext.current)) { open("${SettingsPages.Tasks}/new/${template.id}", machine.id, it) }
                Explain(stringResource(template.detail))
            }
        }
    }
}

@Composable
private fun TaskRow(machine: Machine, task: JsonObject, zone: String?, now: Long) {
    val open = openSettings()
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val context = LocalContext.current
    val work = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val id = task["id"].str().orEmpty()
    val title = task["title"].str().orEmpty()
    val enabled = task["enabled"].bool() != false
    val operates = machine.may(Scope.OrchestrationOperate)
    val graph = LocalGraph.current
    val next = task["nextRunAt"].str()
    val blocked = task["blockedByPolicy"].str()
    val error = task["lastRunError"].str()
    val schedule = scheduleText(TaskSchedule.of(task["schedule"].obj()), zone, next, resources, context)
    val state = when {
        blocked != null -> blocked
        !enabled -> stringResource(R.string.settings_task_paused)
        next != null -> nextRunText(next, now, resources, context)
        else -> null
    }
    fun run(method: String, input: JsonObject, failed: Int) {
        problem = null
        work.launch { attempt { machine.connection.call(method, input) }.onFailure { problem = it.message ?: resources.getString(failed) } }
    }
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 0.dp)
    fun menu() = menus.open(
        Menu(
            MenuHead(title, listOfNotNull(schedule, state).joinToString("  ·  ")),
            groups = listOf(
                listOfNotNull(
                    Act(resources.getString(R.string.settings_task_run), enabled = operates) { run("scheduledTasks.runNow", change("id", JsonPrimitive(id)), R.string.settings_task_run_failed) }
                        .takeIf { task["schedule"].obj()?.get("type").str() != "webhook" },
                    Act(resources.getString(if (enabled) R.string.settings_task_pause else R.string.settings_task_resume), enabled = operates) {
                        run("scheduledTasks.setEnabled", buildJsonObject { put("id", id); put("enabled", !enabled) }, R.string.settings_task_update_failed)
                    },
                    Act(resources.getString(R.string.settings_edit)) { open("${SettingsPages.Tasks}/edit/$id", machine.id, null) },
                ),
                listOfNotNull(
                    task["threadId"].str()?.let { thread -> Act(resources.getString(R.string.settings_task_open_thread)) { navigator.open(Route.Thread(machine.id, thread, title)) } },
                    // Its agent may have planned the task from another computer, which this phone need not know.
                    TaskOrigin.of(task, machine.id)?.takeIf { it.threadId != task["threadId"].str() && graph.environments.find(it.environmentId) != null }?.let { from ->
                        Act(resources.getString(R.string.settings_task_open_origin), from.title) { navigator.open(Route.Thread(from.environmentId, from.threadId, from.title.orEmpty())) }
                    },
                ),
                listOf(
                    Ask(resources.getString(R.string.settings_task_delete), resources.getString(R.string.settings_task_delete_title), resources.getString(R.string.settings_task_delete), enabled = operates) {
                        run("scheduledTasks.delete", change("id", JsonPrimitive(id)), R.string.settings_task_delete_failed)
                    },
                ),
            ).filter { it.isNotEmpty() },
        ),
        origin,
    )
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    ValueRow(
        title, state, Modifier.menuOrigin(origin).onPlaced { place[0] = it }.held { menu() },
        trailing = { IconButton(Icons.More, stringResource(R.string.settings_account_options, title), Modifier.slim(), tint = Vita.colors.muted) { menu() } },
    ) { open("${SettingsPages.Tasks}/edit/$id", machine.id, place[0]?.takeIf { it.isAttached }?.boundsInRoot()) }
    Explain(schedule)
    Problem(problem ?: error)
}

/** The thread whose agent planned a task. Tasks a person made have none, and older servers never say. */
internal data class TaskOrigin(val environmentId: String, val threadId: String, val title: String?) {
    companion object {
        fun of(task: JsonObject, environmentId: String): TaskOrigin? = task["createdFrom"].obj()?.let { from ->
            TaskOrigin(from["environmentId"].str() ?: environmentId, from["threadId"].str() ?: return null, from["title"].str()?.ifBlank { null })
        }
    }
}

/** When a task runs, in words. A clock time means the computer's zone, which is named when it is not this phone's. */
fun scheduleText(schedule: TaskSchedule, zone: String?, next: String?, resources: Resources, context: Context): String = when (schedule.kind) {
    TaskWhen.Webhook -> resources.getString(R.string.settings_when_webhook)
    TaskWhen.Once -> schedule.runAt?.let { resources.getString(R.string.settings_when_once, momentText(it, context)) } ?: resources.getString(R.string.settings_when_once_only)
    TaskWhen.Interval -> intervalText(schedule.intervalMs ?: 60_000, resources)
    TaskWhen.Time -> {
        val time = wallTime(schedule.time, context, zoneText(zone, next))
        when {
            schedule.days.size == 7 -> resources.getString(R.string.settings_when_daily, time)
            schedule.days == Weekdays -> resources.getString(R.string.settings_when_weekdays, time)
            else -> resources.getString(R.string.settings_when_days, daysText(schedule.days, resources), time)
        }
    }
}

private val Weekdays = setOf(1, 2, 3, 4, 5)

fun daysText(days: Set<Int>, resources: Resources): String = when {
    days.size == 7 -> resources.getString(R.string.settings_every_day)
    days == Weekdays -> resources.getString(R.string.settings_weekdays)
    else -> listed(days.sorted().map { dayName(it, if (days.size == 1) TextStyle.FULL_STANDALONE else TextStyle.SHORT_STANDALONE) })
}

/** 0 is Sunday. */
fun dayName(day: Int, style: TextStyle): String = DayOfWeek.of(if (day == 0) 7 else day).getDisplayName(style, Locale.getDefault())

/** The computer's zone in short, or null when it is the same as here or unknown. */
fun zoneText(zone: String?, at: String?): String? {
    val there = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: return null
    val moment = at?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.now()
    if (there.rules.getOffset(moment) == ZoneId.systemDefault().rules.getOffset(moment)) return null
    return DateTimeFormatter.ofPattern("zzz", Locale.getDefault()).format(moment.atZone(there))
}

/** A whole number of one unit in the words for that unit, anything else as its parts, the largest first. */
fun intervalText(ms: Long, resources: Resources): String {
    val single = listOf(604_800_000L to R.plurals.settings_every_weeks, 86_400_000L to R.plurals.settings_every_days, 3_600_000L to R.plurals.settings_every_hours, 60_000L to R.plurals.settings_every_minutes)
        .firstOrNull { (size, _) -> ms % size == 0L }
    if (single != null) return (ms / single.first).toInt().let { resources.getQuantityString(single.second, it, it) }
    var left = ms
    val parts = listOf(MeasureUnit.WEEK to 604_800_000L, MeasureUnit.DAY to 86_400_000L, MeasureUnit.HOUR to 3_600_000L, MeasureUnit.MINUTE to 60_000L, MeasureUnit.SECOND to 1_000L)
        .map { (unit, size) -> (unit to left / size).also { left %= size } }.filter { it.second > 0 }
    return resources.getString(R.string.settings_every, measured(MeasureFormat.FormatWidth.WIDE, parts))
}

/** A time of day on the computer's clock, with that clock's [zone] behind it when it has a name. */
fun wallTime(time: String, context: Context, zone: String? = null): String {
    val (hour, minute) = time.split(':').map { it.toIntOrNull() ?: 0 }.let { it.getOrElse(0) { 9 } to it.getOrElse(1) { 0 } }
    val shown = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)).format(clockPattern(context, "m"))
    return if (zone == null) shown else "$shown $zone"
}

/** Hours, and minutes when [minutes] asks for them, by the phone's 12 or 24 hour clock. */
internal fun clockPattern(context: Context, minutes: String = ""): DateTimeFormatter = Locale.getDefault().let { locale ->
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, (if (DateFormat.is24HourFormat(context)) "H" else "h") + minutes), locale)
}

fun momentText(at: Instant, context: Context): String =
    DateUtils.formatDateTime(context, at.toEpochMilli(), DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

/** How long until the next run while it is near, then the day and time. */
fun nextRunText(next: String, now: Long, resources: Resources, context: Context): String? {
    val at = runCatching { Instant.parse(next) }.getOrNull() ?: return null
    val left = at.toEpochMilli() - now
    if (left <= 0) return resources.getString(R.string.settings_next_due)
    val zone = ZoneId.systemDefault()
    val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), at.atZone(zone).toLocalDate())
    return when {
        days == 0L && left < 60_000 -> resources.getString(R.string.settings_next_soon)
        days == 0L -> DateUtils.getRelativeTimeSpanString(at.toEpochMilli(), now, DateUtils.MINUTE_IN_MILLIS).toString()
        days == 1L -> resources.getString(R.string.settings_next_tomorrow, DateFormat.getTimeFormat(context).format(Date.from(at)))
        days <= 7 -> DateUtils.formatDateTime(context, at.toEpochMilli(), DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME)
        else -> momentText(at, context)
    }
}

package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What came of asking a computer to read something with its account. */
internal sealed interface Access {
    data class Granted(val name: String) : Access

    /** The computer answered, and the account or the thing itself is the reason. */
    data class Refused(val why: String?) : Access

    /** Nobody answered. That says nothing about the account. */
    data object Away : Access
}

/** Asks with [ask]. A computer that is not there is never taken for missing access. */
internal suspend fun accessOf(ask: suspend () -> Access): Access = attempt(ask).getOrElse { if (it is IOException) Access.Away else Access.Refused(it.message) }

internal suspend fun repositoryAccess(kind: String, repository: String, call: suspend (String, JsonObject) -> JsonObject?): Access = accessOf {
    val found = call("sourceControl.lookupRepository", buildJsonObject { put("provider", kind); put("repository", repository) })
    found?.get("nameWithOwner").str()?.let { Access.Granted(it) } ?: Access.Refused(null)
}

/**
 * Reads one issue of [project] from [tracker]. The project's repository can have issues of its own, whose failure would say
 * nothing about this tracker. So a failure counts only once the tracker's host was asked alone.
 */
internal suspend fun trackerAccess(tracker: String, project: String, call: suspend (String, JsonObject) -> JsonObject?): Access = accessOf {
    suspend fun read(host: String?) = call("issues.list", buildJsonObject {
        put("projectId", project)
        put("state", "open")
        put("limit", 1)
        host?.let { put("host", it) }
    })
    fun JsonObject?.own() = this?.get("trackers").arr().orEmpty().mapNotNull { it.obj() }.find { it["tracker"].str() == tracker }
    fun JsonObject?.error() = this?.get("errors").arr().orEmpty().mapNotNull { it.obj() }.firstOrNull { it["projectId"].str() == project }
    val all = read(null)
    val own = all.own() ?: return@accessOf Access.Refused(all.error()?.get("message").str())
    val several = all?.get("trackers").arr().orEmpty().size > 1
    val answer = if (several && all.error() != null) read(own["host"].str()) else all
    val now = answer.own() ?: own
    val error = answer.error()
    when {
        now["configured"].bool() == false -> Access.Refused(now["detail"].str())
        error != null -> Access.Refused(error["message"].str())
        else -> Access.Granted(project)
    }
}

private suspend fun Machine.ask(method: String, input: JsonObject) = connection.call(method, input).obj()

/** The repository a check begins with: one this computer has of that host. */
internal fun repositoryOf(projects: Collection<ProjectShell>, kind: String): String? =
    projects.firstNotNullOfOrNull { project -> project.repositoryIdentity?.takeIf { it.provider == kind && it.owner != null && it.name != null }?.let { "${it.owner}/${it.name}" } }

/** Looks one repository up with the account of this computer. */
@Composable
internal fun RepositoryCheck(machine: Machine, kind: String) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val work = rememberCoroutineScope()
    var repository by remember(machine.id, kind) { mutableStateOf(repositoryOf(machine.projects.values, kind).orEmpty()) }
    var asked by remember(machine.id, kind) { mutableStateOf("") }
    var answer by remember(machine.id, kind) { mutableStateOf<Access?>(null) }
    var running by remember(machine.id, kind) { mutableStateOf<Job?>(null) }
    fun check() {
        val name = repository.trim()
        if (name.isEmpty() || running != null) return
        asked = name
        answer = null
        running = work.launch {
            answer = if (machine.ready) repositoryAccess(kind, name, machine::ask) else Access.Away
            running = null
        }
    }
    Text(stringResource(R.string.audit_access_title), Vita.type.label, Modifier.padding(start = 12.dp, top = 8.dp), color = Vita.colors.muted)
    Text(stringResource(R.string.audit_access_about, machine.label), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.muted)
    TextBox(
        repository, {
            repository = it
            // An answer about another name would be read as one about this.
            running?.cancel(); running = null; answer = null
        },
        stringResource(R.string.audit_access_field), keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), onDone = { check() },
    )
    Button(stringResource(if (running != null) R.string.settings_checking else R.string.audit_access_check), Modifier.fillMaxWidth(), Tone.Quiet, running == null && repository.isNotBlank()) { check() }
    answer?.let { now ->
        val says = when (now) {
            is Access.Granted -> stringResource(R.string.audit_access_ok, machine.label, now.name)
            is Access.Refused -> listOfNotNull(stringResource(R.string.audit_access_no, machine.label, asked), now.why).joinToString(" ")
            Access.Away -> stringResource(R.string.audit_access_offline, machine.label)
        }
        Text(says, Vita.type.small, Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = when (now) { is Access.Granted -> Vita.colors.ink; is Access.Refused -> Vita.colors.rose; Access.Away -> Vita.colors.amber })
    }
}

/** Reads from every project that is linked to a tracker, and says for each whether that works. */
@Composable
internal fun TrackerCheck(machine: Machine, tracker: String, account: String?, linked: List<ProjectShell>) {
    val work = rememberCoroutineScope()
    val ids = linked.map { it.id }
    var answers by remember(machine.id, tracker, account, ids) { mutableStateOf(emptyMap<String, Access>()) }
    var running by remember(machine.id, tracker, account, ids) { mutableStateOf<Job?>(null) }
    // A project linked meanwhile has not been asked, and what still runs is about the old ones.
    LaunchedEffect(running) { running?.join(); running = null }
    val away = answers.values.any { it == Access.Away }
    Rows(Modifier.padding(top = 12.dp)) {
        ValueRow(
            stringResource(R.string.audit_lookup), if (running != null) stringResource(R.string.settings_checking) else null, enabled = running == null,
            note = if (away) stringResource(R.string.audit_access_offline, machine.label) else stringResource(R.string.audit_lookup_about, machine.label),
        ) {
            answers = emptyMap()
            running = work.launch {
                for (project in linked) {
                    val now = if (machine.ready) trackerAccess(tracker, project.id, machine::ask) else Access.Away
                    answers = answers + (project.id to now)
                    // The others would only wait for the same computer.
                    if (now == Access.Away) break
                }
            }
        }
        linked.forEach { project ->
            when (val now = answers[project.id]) {
                is Access.Granted -> ValueRow(project.title, stringResource(R.string.audit_lookup_ok))
                is Access.Refused -> ValueRow(project.title, stringResource(R.string.audit_lookup_no), note = now.why)
                else -> Unit
            }
        }
    }
}

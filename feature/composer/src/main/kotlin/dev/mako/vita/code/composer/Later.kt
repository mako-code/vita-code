package dev.mako.vita.code.composer

import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.TimeDial
import dev.mako.vita.code.ui.kit.ValueRow
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.IndefiniteSnooze
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.SnoozeSetting
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.snoozeChoices
import dev.mako.vita.protocol.wireTime
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** When a new task starts: with the tap, once its computer is back, or at a time of the user's choice. */
@Composable
internal fun LaterSheet(machine: String, online: Boolean, chosen: Long?, problem: String?, onPick: (Long?) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val locale = remember { context.resources.configuration.locales[0] }
    val clock = remember { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hmm" else "hmm"), locale) }
    val choices = remember { snoozeChoices(SnoozeSetting.Default, ZonedDateTime.now(), { it.format(clock) }, locale).filter { it.until != IndefiniteSnooze } }
    var own by remember { mutableStateOf<Long?>(null) }
    val focus = LocalFocusManager.current
    var dialing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.composer_when_should_it_start), Vita.type.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        val at = own
        if (at != null) {
            TimeDial(at, Modifier.onFocusChanged { dialing = it.hasFocus }, days = 60) { own = it }
            Button(stringResource(R.string.composer_done_2), Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), enabled = at > System.currentTimeMillis()) {
                // Whoever still types is done with it, and what was typed counts. A sheet lets the focus go only by force.
                // Otherwise the message beneath has the focus, and its keyboard comes back after this.
                if (dialing) focus.clearFocus(force = true)
                onPick(own)
                close()
            }
            return@Column
        }
        Rows {
            ValueRow(if (online) stringResource(R.string.composer_now) else stringResource(R.string.composer_when_back, machine), chosen = chosen == null) { onPick(null); close() }
            choices.forEach { choice ->
                ValueRow(choice.label, choice.detail, enabled = problem == null, chosen = chosen != null && choice.setting !is SnoozeSetting.After && chosen / 60_000 == choice.until / 60_000) {
                    onPick(choice.pickedAt(System.currentTimeMillis()))
                    close()
                }
            }
            // The dial opens at the time chosen before, or an hour ahead.
            ValueRow(stringResource(R.string.composer_choose_a_time), chosen?.let { moment(Instant.ofEpochMilli(it).toString()) }, enabled = problem == null) { own = chosen ?: (System.currentTimeMillis() + 60 * 60_000L) }
        }
        if (problem != null) Text(problem, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
    }
}

/** The request that lets a computer start this task by itself, once. Sent again with the same [commandId] it is still one task. */
internal fun laterTask(commandId: String, place: TaskPlace, title: String, prompt: String, model: ModelSelection, runtimeMode: String, plan: Boolean, at: Long, defaultBranch: String?, threadModes: Boolean, gates: Boolean): JsonObject = buildJsonObject {
    put("commandId", commandId)
    put("title", title)
    put("prompt", prompt)
    put("projectId", place.projectId)
    put("modelSelection", WireJson.encodeToJsonElement(ModelSelection.serializer(), model))
    putJsonObject("schedule") { put("type", "once"); put("runAt", wireTime(at)) }
    put("enabled", true)
    put("threadId", JsonNull)
    if (threadModes) put("threadMode", "new_thread")
    putJsonObject("workspaceStrategy") {
        when {
            place.newWorktree -> { put("type", "worktree"); put("baseRef", place.branch ?: defaultBranch ?: "HEAD"); put("startFromOrigin", place.fromRemote) }
            place.worktreePath != null -> { put("type", "existing_worktree"); put("worktreePath", place.worktreePath) }
            else -> put("type", "root")
        }
    }
    put("runtimeMode", runtimeMode)
    put("interactionMode", if (plan) "plan" else "default")
    if (gates) put("gateScript", JsonNull)
    put("creationSource", "mobile")
}

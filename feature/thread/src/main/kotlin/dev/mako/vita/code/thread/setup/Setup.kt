package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.cardRow
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.PlannedSetupStages
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SetupMode
import dev.mako.vita.protocol.SetupSnapshot
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.launchFields
import dev.mako.vita.protocol.obj
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A new worktree being made for this thread. No [snapshot] means the machine has not said how far it is. */
@Immutable
data class SetupState(val snapshot: SetupSnapshot?, val mode: SetupMode, val turnStarted: Boolean)

/** The setup worth showing right now, if there is one. */
@Composable
fun rememberSetup(host: ThreadHost): SetupState? {
    val setup by host.parts.setup.collectAsStateWithLifecycle()
    return setup
}

/** The card under the first prompt. It is a single red line once something went wrong, and nothing when all is well. */
@Composable
fun WorktreeSetup(host: ThreadHost, modifier: Modifier = Modifier) {
    val state = rememberSetup(host) ?: return
    when (state.mode) {
        SetupMode.Card -> SetupCard(host, state.snapshot, modifier) { host.openSetup() }
        SetupMode.Summary -> SetupFailure(host, state.snapshot ?: return, modifier) { host.openSetup() }
        // The line above the composer carries it from here.
        SetupMode.Chip -> Unit
    }
}

@Composable
private fun SetupCard(host: ThreadHost, snapshot: SetupSnapshot?, modifier: Modifier, onOpen: () -> Unit) {
    val colors = Vita.colors
    val failed = snapshot?.wentWrong == true
    val running = snapshot == null || snapshot.phase == "running"
    Column(
        modifier.fillMaxWidth().press(enabled = snapshot != null, label = say(R.string.thread_show_setup_details), onClick = onOpen)
            .background(colors.raised, Shapes.card).animateContentSize(Springs.spatial()).padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(snapshot?.headline ?: ThreadWords.current.setupRunning(), Vita.type.row, Modifier.weight(1f), color = if (failed) colors.rose else colors.ink, maxLines = 2)
            Elapsed(host, snapshot?.startedAt, snapshot?.endedAt, running)
        }
        (snapshot?.shown ?: PlannedSetupStages).forEach { StageRow(host, it, (snapshot ?: Placeholder).label(it), snapshot?.endedAt, 32) }
    }
}

private val Placeholder = SetupSnapshot("", "running", 0)

@Composable
private fun SetupFailure(host: ThreadHost, snapshot: SetupSnapshot, modifier: Modifier, onOpen: () -> Unit) {
    Row(
        modifier.fillMaxWidth().touchRow(label = say(R.string.thread_show_setup_details), inset = 0.dp, onClick = onOpen).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(snapshot.headline, Vita.type.small, Modifier.weight(1f), color = Vita.colors.rose, maxLines = 2)
        Elapsed(host, snapshot.startedAt, snapshot.endedAt, running = false)
    }
}

@Composable
private fun StageRow(host: ThreadHost, stage: SetupSnapshot.Stage, label: String, setupEndedAt: Long?, height: Int) {
    val colors = Vita.colors
    val note = when {
        stage.status == "pending" -> null
        stage.status == "skipped" -> stage.detail ?: say(R.string.thread_skipped)
        stage.id == "checkout" && stage.status == "running" && stage.percent != null -> "${stage.percent}%"
        else -> stage.detail
    }
    Row(
        Modifier.cardRow(26.dp).fillMaxWidth().heightIn(min = height.dp).semantics(mergeDescendants = true) { contentDescription = listOfNotNull(label, stage.status, note).joinToString(", ") },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            when (stage.status) {
                "running" -> Pulse(ThreadStatus.Working, size = 14.dp)
                "done" -> Icon(Icons.Check, size = 15.dp, color = colors.muted)
                "failed" -> Pulse(ThreadStatus.Failed, size = 14.dp)
                "warning" -> Pulse(ThreadStatus.Action, size = 14.dp)
                else -> Unit
            }
        }
        Text(
            label, Vita.type.small, Modifier.weight(1f), maxLines = 1,
            color = when (stage.status) {
                "failed" -> colors.rose
                "running" -> colors.ink
                "pending", "skipped" -> colors.faint
                else -> colors.muted
            },
        )
        if (note != null) Text(note, Vita.type.small.copy(fontFeatureSettings = "tnum"), Modifier.weight(0.6f, fill = false), color = colors.muted, maxLines = 1)
        if (stage.status != "pending" && stage.status != "skipped") Elapsed(host, stage.startedAt, stage.endedAt ?: setupEndedAt, stage.status == "running")
    }
}

internal fun ThreadHost.openSetup() = navigator.sheet { close ->
    val state = rememberSetup(this)
    val colors = Vita.colors
    val snapshot = state?.snapshot
    Panel(say(R.string.thread_worktree_setup), snapshot?.branch) {
        if (snapshot == null) return@Panel Note(say(R.string.thread_the_worktree_is_ready))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            snapshot.shown.forEach { stage ->
                StageRow(this@openSetup, stage, snapshot.label(stage), snapshot.endedAt, 44)
                val failed = stage.status == "failed"
                if (stage.id == "setup-script" && (failed || stage.status == "running" || stage.tail.isNotEmpty())) {
                    // Always four lines, so the sheet stands still while the script talks.
                    val lines = List(4) { stage.tail.getOrNull(stage.tail.size - 4 + it).orEmpty().ifEmpty { "\u00a0" } }
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).background(colors.lifted, Shapes.tile).padding(12.dp).semantics { contentDescription = say(R.string.thread_setup_script_output) }) {
                            lines.forEach { Text(it, Vita.type.code, color = if (failed) colors.rose else colors.muted, maxLines = 1) }
                        }
                    }
                }
            }
            if (snapshot.phase == "failed" && snapshot.error != null) SelectionContainer { Text(snapshot.error.orEmpty(), Vita.type.small, Modifier.padding(vertical = 8.dp), color = colors.rose) }
        }
        if (snapshot.phase == "running" && !state.turnStarted && may(Scope.OrchestrationOperate)) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val first = states.value.messages.firstOrNull { it.role == "user" }
                val row = shell
                if (first != null && row != null) Button(say(R.string.thread_work_locally_instead), Modifier.fillMaxWidth(), Tone.Quiet) {
                    close()
                    workLocally(row, first)
                }
                Button(say(R.string.thread_cancel_setup), Modifier.fillMaxWidth(), Tone.Danger) {
                    close()
                    act { cancelSetup() }
                }
            }
        }
    }
}

private suspend fun ThreadHost.cancelSetup(): Boolean =
    connection.call("worktreeSetup.cancel", buildJsonObject { put("threadId", threadId) }).obj()?.get("cancelled").bool() == true

/** The same prompt as a new thread in the project's own folder. The prompt and its files are already on the machine. */
internal fun localRestart(environmentId: String, from: ThreadShell, first: Message, threadId: String): JsonObject = launchFields(
    UUID.randomUUID().toString(), threadId, UUID.randomUUID().toString(), TaskPlace(environmentId, from.projectId), from.title, first.text,
    first.attachments.map { WireJson.encodeToJsonElement(Attachment.serializer(), it) }, first.context?.get("records").arr().orEmpty().mapNotNull { it.obj() },
    from.modelSelection, from.runtimeMode, from.interactionMode,
)

private fun ThreadHost.workLocally(from: ThreadShell, first: Message) = act {
    if (!cancelSetup()) {
        navigator.toast(say(R.string.thread_the_worktree_was_ready_already_so))
        return@act
    }
    val next = UUID.randomUUID().toString()
    connection.call("orchestration.launchThread", localRestart(environmentId, from, first, next))
    navigator.back()
    navigator.open(Route.Thread(environmentId, next, from.title))
}

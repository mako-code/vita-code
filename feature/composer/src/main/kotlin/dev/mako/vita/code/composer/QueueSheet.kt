package dev.mako.vita.code.composer

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.AssetImage
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.QueuedMessage
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadControl
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.plainComposerText
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put

/** What becomes of a waiting message that is sent at once. While the agent works it goes to that, else its own turn begins. */
private enum class Sends(val words: Int, val icon: String) {
    Steers(R.string.composer_steer_the_agent_with_this, Icons.Steer),
    Starts(R.string.composer_send_now, Icons.SendNow),
}

/** Messages that wait for the agent, in the order it will get them. */
@Composable
internal fun QueueSheet(
    connection: EnvironmentConnection,
    threadId: String,
    control: ThreadControl,
    models: Map<String, String>,
    enabled: Boolean,
    blocked: String?,
    onEdit: (QueuedMessage) -> Unit,
    onResume: () -> Unit,
    close: () -> Unit,
) {
    val colors = Vita.colors
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val menus = LocalMenus.current
    // A long-press menu captures its entry, neighbors and active turn. Dismiss it if they change.
    DisposableEffect(control.queue, control.activeRun?.id, enabled, blocked) { onDispose { menus.close() } }
    val access = remember(connection, threadId) { QueueAccess(connection, threadId) }
    fun mayWrite(): Boolean = enabled && access.canWrite()
    val answering = rememberAnswering(connection, "queue/$threadId")
    /** Messages that were just taken out. Each keeps its place as a line for as long as it can be brought back. */
    val removed = remember { mutableStateListOf<TakenOut>() }
    val waiting = control.queue.filter { one -> removed.none { it.entry.run.id == one.run.id || it.messageId == one.run.userMessageId } }
    val empty = waiting.isEmpty() && removed.isEmpty()
    val had = remember { booleanArrayOf(!empty) }
    LaunchedEffect(empty) { if (empty && had[0]) close() else if (!empty) had[0] = true }
    val open = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { open[0] = false } }
    val standsMs = undoTime()
    removed.forEach { taken -> key(taken) { LaunchedEffect(taken.step) { if (taken.step == TakenOut.Step.Gone || taken.step == TakenOut.Step.Told) { delay(standsMs); removed -= taken } } } }
    val needsNames = control.queue.any { it.message?.scheduledTaskId != null }
    val automations by produceState(emptyMap<String, String>(), needsNames) {
        if (needsNames) connection.follow("scheduledTasks.subscribe").collect { event ->
            val rows = event.obj()?.get("tasks").arr() ?: event.arr() ?: return@collect
            value = rows.mapNotNull { it.obj() }.associate { it["id"].str().orEmpty() to (it["title"].str() ?: it["name"].str().orEmpty()) }
        }
    }

    fun dispatch(key: String, type: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = answering.run(key) {
        if (!mayWrite()) return@run
        connection.dispatch(type) { put("threadId", threadId); build() }
    }

    fun sendNow(entry: QueuedMessage) = control.activeRun.let { active ->
        if (active == null) dispatch(entry.run.id, "queued-run.start") { put("runId", entry.run.id) }
        else dispatch(entry.run.id, "queued-message.promote-to-steer") { put("queuedRunId", entry.run.id); put("targetRunId", active.id) }
    }

    fun move(entry: QueuedMessage, before: String?) = dispatch(entry.run.id, "queued-run.reorder") {
        put("runId", entry.run.id)
        if (before == null) put("beforeRunId", JsonNull) else put("beforeRunId", before)
    }

    /** The messages and the lines of those that were taken out, each where it stood. */
    val rows = removed.fold(waiting.map { it to null as TakenOut? }) { all, taken ->
        val at = all.indexOfLast { (entry, line) -> entry.run.id in taken.ahead || entry.run.userMessageId in taken.ahead || line?.messageId in taken.ahead } + 1
        all.subList(0, at) + (taken.entry to taken) + all.subList(at, all.size)
    }

    /** The row turns into its line at once, and is back if the computer refuses. */
    fun remove(entry: QueuedMessage) {
        if (!mayWrite() || removed.any { it.entry.run.id == entry.run.id }) return
        val ahead = rows.takeWhile { (one, _) -> one.run.id != entry.run.id }.flatMap { (one, line) -> listOfNotNull(one.run.id, line?.messageId) }
        val taken = TakenOut(entry, ahead.toHashSet())
        removed += taken
        answering.problem = null
        // It goes also when the sheet is closed meanwhile.
        taken.going = graph.scope.launch(Dispatchers.Main) {
            val problem = try {
                access.insist("queued-run.cancel") { put("threadId", threadId); put("runId", entry.run.id) }
                null
            } catch (error: RpcException) {
                error.message ?: Language.resources.getString(R.string.composer_refused_this, connection.saved.label)
            } catch (_: IOException) {
                Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label)
            }
            if (!access.canWrite()) { removed -= taken; return@launch }
            if (problem == null) { if (taken.step == TakenOut.Step.Goes) taken.step = TakenOut.Step.Gone; return@launch }
            removed -= taken
            if (open[0]) answering.problem = problem else navigator.toast(problem)
        }
    }

    fun undo(taken: TakenOut) {
        taken.step = TakenOut.Step.Returns
        graph.scope.launch(Dispatchers.Main) {
            taken.going?.join()
            if (taken !in removed) {
                // It has never left, or nobody can tell any more.
                if (access.canWrite()) return@launch
                val changed = Language.resources.getString(R.string.composer_undo_access_changed)
                if (open[0]) answering.problem = changed else navigator.toast(changed)
                return@launch
            }
            val told = access.putBack(graph, taken)
            when {
                told == null -> removed -= taken
                open[0] -> { taken.told = told; taken.step = TakenOut.Step.Told }
                else -> navigator.toast(told)
            }
        }
    }

    @Composable
    fun senderOf(entry: QueuedMessage): String? {
        val guest = entry.message?.context?.get("guest").obj()
        return when {
            guest != null -> guest["name"].str() ?: stringResource(R.string.composer_guest)
            entry.message?.scheduledTaskId != null -> automations[entry.message?.scheduledTaskId] ?: stringResource(R.string.composer_automation)
            entry.message?.senderThreadId != null -> connection.shell.value.threads[entry.message?.senderThreadId]?.title ?: stringResource(R.string.composer_another_thread)
            entry.message?.createdBy == "system" -> stringResource(R.string.composer_added_automatically)
            else -> null
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Text(if (control.held) stringResource(R.string.composer_queue_paused) else stringResource(R.string.composer_waiting_to_be_sent), Vita.type.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (empty) Text(stringResource(R.string.composer_nothing_is_waiting), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 16.dp), color = colors.muted)
        val list = rememberLazyListState()
        val problem = answering.problem
        LaunchedEffect(problem) { if (problem != null) list.requestScrollToItem(0) }
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 460.dp), state = list) {
            if (problem != null) item {
                Text(problem, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = colors.rose)
            }
            items(rows, key = { (entry, _) -> entry.run.id }) { (entry, taken) ->
                val sender = senderOf(entry)
                if (taken != null) return@items RemovedRow(taken, sender, models, connection.id, Modifier.animateItem(), enabled) { undo(taken) }
                val index = waiting.indexOf(entry)
                val guest = entry.message?.context?.get("guest").obj()
                val editable = guest == null && blocked == null
                val sendable = enabled && entry.sendable && answering.busy == null
                val sends = if (control.running) Sends.Steers else Sends.Starts
                QueueRow(
                    entry, sender, models, connection.id, sends.takeIf { sendable }, Modifier.animateItem(), enabled, onRemove = { remove(entry) }, onSend = { sendNow(entry) },
                    onOpen = open@{
                        if (!mayWrite()) return@open
                        if (blocked != null) navigator.toast(blocked)
                        else if (guest != null) navigator.toast(Language.resources.getString(R.string.composer_a_guest_wrote_this_it_can_be))
                        else { close(); onEdit(entry) }
                    },
                    onMenu = { origin ->
                        fun say(id: Int) = Language.resources.getString(id)
                        if (mayWrite()) menus.open(
                            Menu(
                                MenuHead(plainComposerText(entry.text, models).trim().lineSequence().first().ifEmpty { say(R.string.composer_attachments) }),
                                groups = listOf(
                                    listOfNotNull(
                                        if (sendable) Act(say(sends.words), icon = sends.icon) { sendNow(entry) } else null,
                                        if (editable) Act(say(R.string.composer_edit), icon = Icons.Rename) { if (mayWrite()) { close(); onEdit(entry) } } else null,
                                        if (index > 0) Act(say(R.string.composer_move_up), icon = Icons.Up) { move(entry, waiting[index - 1].run.id) } else null,
                                        if (index < waiting.lastIndex) Act(say(R.string.composer_move_down), icon = Icons.Down) { move(entry, waiting.getOrNull(index + 2)?.run?.id) } else null,
                                        // One step from the end the two above do the same.
                                        if (index > 1) Act(say(R.string.composer_move_to_front), icon = Icons.ToFront) { move(entry, waiting.first().run.id) } else null,
                                        if (index < waiting.lastIndex - 1) Act(say(R.string.composer_move_to_end), icon = Icons.ToEnd) { move(entry, null) } else null,
                                    ),
                                    listOf(Act(say(R.string.composer_remove_4), icon = Icons.Remove, danger = true) { remove(entry) }),
                                ),
                            ),
                            origin,
                        )
                    },
                )
            }
        }
        if (control.held) Button(stringResource(R.string.composer_resume_queue), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Tone.Primary, enabled && control.canResume) { if (mayWrite()) { onResume(); close() } }
    }
}

/** Swiping left takes a message out. The row follows the finger and says when letting go removes it. */
@Composable
private fun QueueRow(
    entry: QueuedMessage,
    sender: String?,
    models: Map<String, String>,
    environmentId: String,
    sends: Sends?,
    modifier: Modifier,
    enabled: Boolean,
    onRemove: () -> Unit,
    onSend: () -> Unit,
    onOpen: () -> Unit,
    onMenu: (Origin) -> Unit,
) {
    val colors = Vita.colors
    val view = LocalView.current
    val origin = rememberOrigin(22.dp, 12.dp)
    val remove by rememberUpdatedState(onRemove)
    var shift by remember(enabled) { mutableFloatStateOf(0f) }
    // A tablet's sheet is narrower than its window. Use a share of the actual row in both layers,
    // updating the translation directly under the finger without launching a job for every move.
    val swipe = if (!enabled) Modifier else Modifier.pointerInput(view) {
        coroutineScope {
            val speed = VelocityTracker()
            var settling: Job? = null
            var armed = false
            fun release(drop: Boolean, velocity: Float) {
                settling?.cancel()
                armed = false
                settling = launch {
                    val spring = if (drop) Springs.settle<Float>() else Springs.spatial<Float>()
                    animate(shift, if (drop) -1f else 0f, velocity, spring) { value, _ -> shift = value.coerceIn(-1f, 0f) }
                    if (drop) remove()
                }
            }
            detectHorizontalDragGestures(
                onDragStart = { settling?.cancel(); speed.resetTracking() },
                onDragCancel = { release(false, 0f) },
                onDragEnd = { release(armed, speed.calculateVelocity().x / size.width.coerceAtLeast(1)) },
            ) { change, delta ->
                speed.addPosition(change.uptimeMillis, change.position)
                shift = (shift + delta / size.width.coerceAtLeast(1)).coerceIn(-1f, 0f)
                val past = shift < -0.35f
                if (past != armed) { armed = past; Haptics.tick(view) }
            }
        }
    }
    Box(modifier.fillMaxWidth().clipToBounds()) {
        if (enabled) Text(
            stringResource(R.string.composer_remove_4), Vita.type.label,
            Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).clearAndSetSemantics { }
                .graphicsLayer { alpha = (-shift / 0.35f).coerceIn(0f, 1f) },
            color = colors.rose,
        )
        Row(
            Modifier.fillMaxWidth().then(swipe).graphicsLayer { translationX = shift * size.width }.background(colors.raised)
                .touchRow(enabled = enabled, label = stringResource(R.string.composer_edit), onLongPress = { onMenu(origin) }, onClick = onOpen).menuOrigin(origin).heightIn(min = 60.dp).padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QueueWords(entry, sender, models, environmentId)
            if (sends != null) IconButton(sends.icon, stringResource(sends.words), onClick = onSend)
        }
    }
}

/** What a waiting message says, and who wrote it. */
@Composable
private fun RowScope.QueueWords(entry: QueuedMessage, sender: String?, models: Map<String, String>, environmentId: String) {
    val colors = Vita.colors
    val images = entry.message?.attachments.orEmpty().filter { it.type == "image" }
    if (images.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        images.take(3).forEach { AssetImage(AssetRef.attachment(environmentId, it.id), it.name, Modifier.size(32.dp).clip(Shapes.icon)) }
        if (images.size > 3) Text("+${images.size - 3}", Vita.type.small, color = colors.muted)
    }
    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
        if (sender != null) Text(sender, Vita.type.small, color = colors.muted, maxLines = 1)
        Text(remember(entry.text) { plainComposerText(entry.text, models) }.ifEmpty { stringResource(R.string.composer_attachments) }, Vita.type.body, maxLines = 2)
    }
}

/** A message that was taken out: one quiet line with the way back, then what became of that. While it is on its way back it is there again. */
@Composable
private fun RemovedRow(taken: TakenOut, sender: String?, models: Map<String, String>, environmentId: String, modifier: Modifier, enabled: Boolean, onUndo: () -> Unit) {
    val colors = Vita.colors
    val returns = taken.step == TakenOut.Step.Returns
    Row(
        modifier.fillMaxWidth().heightIn(min = if (returns) 60.dp else 48.dp).padding(start = 24.dp, end = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (returns) return@Row QueueWords(taken.entry, sender, models, environmentId)
        if (taken.step == TakenOut.Step.Told) return@Row Text(taken.told, Vita.type.small, Modifier.weight(1f).padding(vertical = 10.dp), color = colors.muted)
        Text(stringResource(R.string.composer_removed), Vita.type.small, Modifier.weight(1f), color = colors.muted, maxLines = 1)
        // Without its message there would be nothing to bring back.
        if (enabled && taken.entry.message != null) Text(stringResource(R.string.composer_undo), Vita.type.label, Modifier.touchRow(inset = 0.dp, onClick = onUndo).padding(horizontal = 12.dp, vertical = 14.dp))
    }
}

/** How long something can be undone, as with what is said for a moment elsewhere. Whoever moves from thing to thing by swiping has to get there first. */
@Composable
private fun undoTime(): Long {
    val context = LocalContext.current
    val manager = LocalAccessibilityManager.current
    return remember(context, manager) {
        val time = if (context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) 15_000L else 5_000L
        manager?.calculateRecommendedTimeoutMillis(time, containsText = true, containsControls = true) ?: time
    }
}

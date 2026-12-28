package dev.mako.vita.code.thread

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.sign.AgentSign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.protocol.ModelSwitch
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.effortChanged
import dev.mako.vita.protocol.instanceName
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadReference
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.contextCompactionTokenCounts
import dev.mako.vita.protocol.formatModelSlugName
import dev.mako.vita.protocol.getQuestionAnswerHistory
import dev.mako.vita.protocol.linkTargetName
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.stoppedBy
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.workspacePreparationRetryRunIds
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.json.put

private val Margin = 24.dp

/** A quiet line about the conversation itself. */
@Composable
internal fun Aside(words: String, modifier: Modifier, color: Color = Vita.colors.faint, live: Boolean = false) =
    Text(words, Vita.type.small, modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 14.dp).shimmer(live), color = color)

/** Whether [SoloRow] draws this as a step like any other. */
internal val FeedActivity.isPlainStep: Boolean
    get() = when (item.type) {
        "compaction", "handoff", "system_notice", "run_interrupt_result", "secret_request", "link_request", "handoff_request", "feedback_request", "fork", "thread_created" -> false
        "error" -> item.status != "failed"
        "user_input_request" -> entry.questionAnswer == null
        "notification" -> item.threads.isEmpty() && item.source.obj()?.let { it["childThreadId"].str() ?: it["launchedThreadId"].str() } == null
        else -> true
    }

/** A single entry that stands outside of any group. */
@Composable
internal fun SoloRow(host: ThreadHost, group: FeedEntry.Group, reason: Pair<String, String>?, rail: StepRail, open: Boolean, modifier: Modifier, peeks: Boolean = false, onToggle: () -> Unit) {
    val step = group.first
    val item = step.item
    val colors = Vita.colors
    when (item.type) {
        "compaction" -> Compaction(item, reason, modifier)
        "handoff" -> Handoff(host, item, modifier)
        "error" -> if (item.status == "failed") Failure(host, step, modifier) else StepRow(host, step, rail, open, modifier, onToggle)
        "system_notice" -> if (item.mcpSignIn != null) McpNotice(host, item, modifier) else Aside(step.summary, modifier, if (item.level == "error") colors.rose else if (item.level == "info") colors.muted else colors.amber)
        "user_input_request" -> if (step.entry.questionAnswer != null) Answered(host, step, open, modifier, onToggle) else StepRow(host, step, rail, open, modifier, onToggle)
        "run_interrupt_result" -> Interrupted(host, step, modifier)
        "notification" -> Notification(host, step, rail, open, modifier, onToggle)
        "secret_request" -> Settled(item.label.orEmpty(), item.secretStatus, item.reason, modifier)
        "link_request" -> Settled(say(R.string.thread_link, linkTargetName(item)), item.linkStatus, item.failure.str() ?: item.reason, modifier)
        "handoff_request" -> Settled(say(R.string.thread_move_to, item.acceptedLabel ?: item.label ?: say(R.string.thread_another_computer)), item.handoffStatus, item.failure.str(), modifier)
        "feedback_request" -> Report(item, open, modifier, onToggle)
        "fork" -> Aside(say(R.string.thread_forked_from_another_thread), modifier)
        "thread_created" -> Opens(say(R.string.thread_started_another_thread), say(R.string.thread_open), modifier) { item.targetThreadId?.let { host.navigator.open(Route.Thread(host.environmentId, it)) } }
        else -> StepRow(host, step, rail, open, modifier, onToggle, peeks)
    }
}

@Composable
private fun Opens(words: String, action: String, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.fillMaxWidth().touchRow(label = action, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = Margin), verticalAlignment = Alignment.CenterVertically) {
        Text(words, Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 2)
        Text(action, Vita.type.label)
    }
}

@Composable
private fun Compaction(item: TurnItem, reason: Pair<String, String>?, modifier: Modifier) {
    val running = item.status == "running" || item.status == "pending"
    val counts = remember(item) { contextCompactionTokenCounts(item) }
    val words = when {
        running -> reason?.second ?: ThreadWords.current.compacting()
        item.status == "failed" -> (item.failure.obj()?.get("message").str() ?: item.summary)?.let { say(R.string.thread_context_compaction_failed, it) } ?: ThreadWords.current.compactionFailed()
        item.status == "cancelled" || item.status == "interrupted" -> ThreadWords.current.compactionStopped()
        else -> reason?.first ?: ThreadWords.current.compacted()
    }
    if (running || item.status == "failed") Aside(words, modifier, if (item.status == "failed") Vita.colors.rose else Vita.colors.faint, live = running)
    else Seam(words, counts?.let { "${short(it.before)} → ${short(it.after)}" }, modifier)
}

/** Enough to compare two numbers at a glance. */
private fun short(tokens: String): String = Regex("^(\\d+\\.\\d\\d+)(\\D*)$").find(tokens)?.let { (Math.round(it.groupValues[1].toDouble() * 10) / 10.0).toString().removeSuffix(".0") + it.groupValues[2] } ?: tokens

/** From here on the agent knows what came before only as a summary. A line across the conversation says where, and [much] how far it came down. */
@Composable
private fun Seam(words: String, much: String?, modifier: Modifier) {
    val colors = Vita.colors
    Row(modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 18.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val line = Modifier.weight(1f).height(0.75.dp).background(colors.line)
        Spacer(line)
        val said = buildAnnotatedString {
            append(words)
            if (much != null) withStyle(SpanStyle(colors.faint)) { append("  $much") }
        }
        BasicText(said, Modifier.widthIn(max = 290.dp), Vita.type.small.copy(color = colors.muted, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"))
        Spacer(line)
    }
}

internal data class HandoffSide(val name: String, val sign: AgentSign, val account: String?)

/** A configured instance name distinguishes two accounts even if both report the same sign-in type. */
private fun ServerConfig.accountName(provider: ServerProvider): String {
    val name = instanceName(provider)
    val label = provider.auth.label?.takeIf { it.isNotBlank() && '@' !in it }
    val same = providers.filter { it.instanceId != provider.instanceId && it.driver == provider.driver && instanceName(it) == name }
    if (same.isEmpty()) return name
    if (label != null && same.none { it.auth.label == label }) return label
    return if (same.all { !it.auth.label.isNullOrBlank() && it.auth.label != label }) name else provider.instanceId
}

internal fun handoffSide(config: ServerConfig?, instance: String?, model: String?): HandoffSide {
    val provider = config?.providers?.find { it.instanceId == instance }
    val shown = provider?.models?.find { it.slug == model }?.let { it.shortName ?: it.name }
        ?: model?.takeIf { it.isNotBlank() }?.let(::formatModelSlugName)
    val account = provider?.let { config.accountName(it) }
    return HandoffSide(shown ?: account ?: instance ?: say(R.string.thread_another_agent), AgentSign.of(provider?.driver ?: instance), account)
}

/** Keep the same destination before sending and in the history. Mention an unchanged model only once. */
internal fun handoffTarget(config: ServerConfig?, change: ModelSwitch): String {
    val (from, to) = change
    val side = handoffSide(config, to.instanceId, to.model)
    return when {
        side.account == null -> side.name
        from.model == to.model || side.account == side.name -> side.account
        else -> "${side.account} · ${side.name}"
    }
}

internal fun switchLabel(config: ServerConfig?, change: ModelSwitch): String? {
    val (from, to) = change
    if (from.instanceId != to.instanceId) return say(R.string.thread_now_with, handoffTarget(config, change))
    val provider = config?.providers?.find { it.instanceId == to.instanceId }
    val model = provider?.models?.find { it.slug == to.model }
    val name = model?.name ?: formatModelSlugName(to.model)
    return when {
        from.model != to.model -> say(R.string.thread_now_with, name)
        change.effortChanged(model?.options) -> say(R.string.thread_effort_changed_for, name)
        else -> null
    }
}

@Composable
internal fun Handoff(host: ThreadHost, item: TurnItem, modifier: Modifier) {
    val config by host.connection.config.collectAsStateWithLifecycle()
    val source = item.fromProviderInstanceIds.firstOrNull() ?: item.fromModelSelections.firstOrNull()?.instanceId
    val from = source?.let { id -> handoffSide(config, id, item.fromModelSelections.find { it.instanceId == id }?.model) }
    val to = handoffSide(config, item.toProviderInstanceId, item.toModel)
    val showAccounts = source != item.toProviderInstanceId && from?.account != to.account
    val sharedModel = showAccounts && from?.name == to.name && from.account != null && to.account != null
    val failed = item.status == "failed"
    val tone = if (failed) Vita.colors.rose else Vita.colors.muted
    val title = when {
        failed -> say(R.string.thread_the_handoff_to_failed, to.name)
        from == null -> say(R.string.thread_handed_over_to, to.name)
        else -> ThreadWords.current.contextHandedOff()
    }
    Column(modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val caption = Vita.type.small.copy(textAlign = TextAlign.Center)
        if (sharedModel && !failed) {
            HandoffPair(arrow = false) {
                Text(title, caption, color = tone)
                Text("·", caption, color = tone)
                BasicText(to.name, style = caption.copy(color = tone), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        } else Text(title, caption, color = tone)
        @Composable fun Side(side: HandoffSide) {
            val account = side.account
            val show = if (account == null) Modifier else Modifier.press(label = account) { host.navigator.toast(account) }
            Row(show.heightIn(min = 48.dp).widthIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(side.sign.path, size = 16.dp, color = if (failed) tone else side.sign.color(Vita.colors.dark) ?: tone)
                if (sharedModel && account != null) {
                    BasicText(account, style = Vita.type.label.copy(color = if (failed) tone else Vita.colors.ink), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                } else Column {
                    BasicText(side.name, style = Vita.type.small.copy(color = tone), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                    if (showAccounts && account != null && account != side.name) {
                        BasicText(account, style = Vita.type.tiny.copy(color = Vita.colors.muted), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                    }
                }
            }
        }
        if (from == null) Side(to) else HandoffPair(arrow = true) {
            Side(from)
            Icon(Icons.Next, size = 14.dp, color = tone)
            Side(to)
        }
    }
}

/** Give both names their natural width. If they cannot share a line, keep the direction of the handoff clear. */
@Composable
private fun HandoffPair(arrow: Boolean, content: @Composable () -> Unit) {
    Layout(content) { parts, constraints ->
        val (before, separator, after) = parts.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val gap = (if (arrow) 8.dp else 4.dp).roundToPx()
        val width = before.width + after.width + separator.width + 2 * gap
        if (width <= constraints.maxWidth) {
            val height = maxOf(before.height, separator.height, after.height)
            layout(width, height) {
                before.placeRelative(0, (height - before.height) / 2)
                separator.placeRelative(before.width + gap, (height - separator.height) / 2)
                after.placeRelative(width - after.width, (height - after.height) / 2)
            }
        } else {
            val wide = maxOf(before.width, after.width)
            val turn = if (layoutDirection == LayoutDirection.Rtl) -90f else 90f
            layout(wide, before.height + after.height) {
                before.placeRelative(if (arrow) 0 else (wide - before.width) / 2, 0)
                if (arrow) separator.placeRelativeWithLayer(1.dp.roundToPx(), before.height - separator.height / 2) { rotationZ = turn }
                after.placeRelative(if (arrow) 0 else (wide - after.width) / 2, before.height)
            }
        }
    }
}

/** Attribute a failure to its own run, even after the composer has moved to the next account. */
internal fun failureAccount(config: ServerConfig?, state: ThreadState, item: TurnItem): String? {
    if (config == null) return null
    val id = item.providerInstanceId ?: item.runId?.let { runId ->
        val run = state.runs.lastOrNull { it.id == runId }
        run?.providerInstanceId ?: run?.modelSelection?.instanceId
    } ?: return null
    val provider = config.providers.find { it.instanceId == id } ?: return null
    if (config.providers.none { it.driver == provider.driver && it.instanceId != id }) return null
    return config.accountName(provider)
}

@Composable
private fun Failure(host: ThreadHost, step: FeedActivity, modifier: Modifier) {
    val colors = Vita.colors
    val item = step.item
    val config by host.connection.config.collectAsStateWithLifecycle()
    val account = remember(host, config, item) { failureAccount(config, host.states.value, item) }
    fun attributed(label: String) = if (account == null) label else "$account · $label"
    val failure = item.failure.obj()
    val limited = failure?.get("class").str() == "usage_limit"
    val reset = failure?.get("resetAt").str()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val verify = failure?.get("verificationUrl").str()
    Column(modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (limited) {
            val zone = ZoneId.systemDefault().getDisplayName(TextStyle.SHORT, Locale.getDefault())
            val words = if (reset == null) say(R.string.thread_usage_limit_reached) else say(R.string.thread_usage_limit_reached_retry_after, timeLabel(reset.toEpochMilli()), zone)
            Text(attributed(words), Vita.type.small, color = colors.amber)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(attributed(step.summary), Vita.type.label, Modifier.weight(1f), color = colors.rose)
                Text(timeLabel(step.createdAt), Vita.type.small, color = colors.faint)
            }
            Text(step.detail.orEmpty(), Vita.type.small, color = colors.muted)
        }
        if (verify != null) Word(say(R.string.thread_verify_google_account), Modifier.align(Alignment.Start)) {
            runCatching { host.graph.context.openLink(verify) }.onFailure { host.navigator.toast(say(R.string.thread_no_browser_on_this_phone_opens)) }
        }
        Retry(host, item, Modifier.align(Alignment.Start))
    }
}

/** A turn whose workspace could not be prepared can be tried again. */
@Composable
private fun Retry(host: ThreadHost, item: TurnItem, modifier: Modifier) {
    val runId = item.runId ?: return
    val can = remember(item) { host.states.value.let { runId in workspacePreparationRetryRunIds(it.runs, it.items) } }
    if (!can || !host.may(Scope.OrchestrationOperate)) return
    var busy by remember { mutableStateOf(false) }
    Word(if (busy) say(R.string.thread_trying_again) else say(R.string.thread_try_again), modifier, enabled = !busy) {
        busy = true
        host.act({ busy = false }) { host.command("prepared-run.retry") { put("runId", runId) } }
    }
}

@Composable
private fun Interrupted(host: ThreadHost, step: FeedActivity, modifier: Modifier) {
    val reason = step.detail
    val by = remember(step) { stoppedBy(host.states.value, step.item) }
    Column(modifier) {
        if (by != null) Opens(say(R.string.thread_stopped_by, rememberName(by)), say(R.string.thread_open), Modifier) { host.open(by) }
        else Aside(if (reason == null || reason == "Stopped by user") say(R.string.thread_you_stopped_this) else say(R.string.thread_stopped_2, reason), Modifier)
        Retry(host, step.item, Modifier.padding(start = 12.dp))
    }
}

internal fun noticeStatus(outcome: String?) = when (outcome) {
    "completed" -> ThreadStatus.Done
    "cancelled" -> ThreadStatus.Offline
    "failed" -> ThreadStatus.Failed
    else -> ThreadStatus.Ready
}

internal fun noticeWord(state: ThreadStatus) = when (state) {
    ThreadStatus.Done -> say(R.string.thread_completed_2)
    ThreadStatus.Failed -> say(R.string.thread_failed)
    ThreadStatus.Offline -> say(R.string.thread_stopped)
    else -> say(R.string.thread_result)
}

// The host can supply only a sentence for a child outside this computer.
// Preserve unfamiliar summaries verbatim, including quotes inside a task name.
internal fun agentNoticeTitle(summary: String): String {
    val prefix = listOf("Delegated task ", "Subagent ").firstOrNull { summary.startsWith(it) } ?: return summary
    val suffix = listOf(" finished", " failed", " completed", " stopped", " cancelled").firstOrNull {
        summary.endsWith(it)
    } ?: return summary
    return summary.removePrefix(prefix).removeSuffix(suffix).trim()
        .removeSurrounding("\"").removeSurrounding("“", "”").ifBlank { summary }
}

@Composable
private fun Notification(host: ThreadHost, step: FeedActivity, rail: StepRail, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val source = step.item.source.obj()
    val child = source?.let { it["childThreadId"].str() ?: it["launchedThreadId"].str() }
    val about = step.item.threads
    val kind = source?.get("kind").str()
    if (kind == "delegated_task" || kind == "subagent") {
        val known = child?.let { LocalThreadLinks.current.titleOf(it) } ?: about.singleOrNull()?.title
        val title = known?.takeIf { it.isNotBlank() } ?: remember(step.summary) { agentNoticeTitle(step.summary) }
        val state = noticeStatus(step.item.outcome)
        val detail = noticeWord(state)
        val action: (() -> Unit)? = when {
            child != null -> { { host.navigator.open(Route.Thread(host.environmentId, child)) } }
            about.size == 1 -> { { host.open(about.first()) } }
            about.isNotEmpty() -> { { host.choose(title, about.map { thread -> Action(host.nameOf(thread), Icons.Threads) { host.open(thread) } }) } }
            else -> null
        }
        AgentTile(title, detail, state, modifier, rail,
            if (child == null && about.size != 1) say(R.string.thread_all_agents) else say(R.string.thread_open_this_agents_thread),
            action, preview = step.item.detail)
        return
    }
    if (child != null) return Opens(step.summary, say(R.string.thread_open), modifier) { host.navigator.open(Route.Thread(host.environmentId, child)) }
    if (about.isEmpty()) return StepRow(host, step, rail, open, modifier, onToggle)
    Opens(step.summary, say(R.string.thread_open), modifier) {
        if (about.size == 1) host.open(about[0])
        else host.choose(step.summary, about.map { thread -> Action(host.nameOf(thread), Icons.Threads) { host.open(thread) } })
    }
}

/** What a thread is called now, or was when it was mentioned. */
private fun ThreadHost.nameOf(thread: ThreadReference): String =
    graph.environments.find(thread.environmentId ?: environmentId)?.shell?.value?.threads?.get(thread.threadId)?.title ?: thread.title?.ifEmpty { null } ?: say(R.string.thread_another_agent_2)

@Composable
internal fun rememberName(thread: ThreadReference): String {
    val host = LocalThread.current
    val here = if (thread.environmentId == null || thread.environmentId == host.environmentId) LocalThreadLinks.current.titleOf(thread.threadId) else null
    return here ?: host.nameOf(thread)
}

/** Opens a thread here or on another computer, also on one that only the thread's own computer can reach. */
internal fun ThreadHost.open(thread: ThreadReference) {
    val environment = thread.environmentId ?: environmentId
    if (environment == environmentId || graph.environments.find(environment) != null) navigator.open(Route.Thread(environment, thread.threadId, thread.title.orEmpty()))
    else openLinkedThread(environmentId, environment, thread.threadId, thread.title.orEmpty())
}

/** What was asked for and how it ended, in one line. */
@Composable
private fun Settled(name: String, status: String?, reason: String?, modifier: Modifier) {
    val ended = when (status) {
        "saved" -> say(R.string.thread_saved)
        "linked" -> say(R.string.thread_linked)
        "accepted" -> say(R.string.thread_moved)
        "sent" -> say(R.string.thread_sent)
        "declined" -> say(R.string.thread_declined)
        "cancelled" -> say(R.string.thread_cancelled)
        "failed" -> say(R.string.thread_failed)
        else -> say(R.string.thread_waiting_for_you)
    }
    val failed = status == "failed" || (status == "accepted" && reason != null)
    Column(modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$name · $ended", Vita.type.small, color = if (failed) Vita.colors.rose else if (status == "pending") Vita.colors.amber else Vita.colors.muted)
        if (failed && reason != null) Text(reason, Vita.type.small, color = Vita.colors.muted)
    }
}

@Composable
private fun Report(item: TurnItem, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val preview = item.preview.obj()
    val ended = when (item.feedbackStatus) { "sent" -> say(R.string.thread_sent); "declined" -> say(R.string.thread_not_sent); "cancelled" -> say(R.string.thread_cancelled); else -> say(R.string.thread_waiting_for_you) }
    Column(modifier.fillMaxWidth().touchRow(onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = Margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(say(R.string.thread_report, preview?.get("subject").str().orEmpty(), ended), Vita.type.small, color = Vita.colors.muted, maxLines = if (open) Int.MAX_VALUE else 2)
        if (open) for ((name, key) in listOf(say(R.string.thread_expected) to "expected", say(R.string.thread_what_happened) to "actual", say(R.string.thread_workaround) to "workaround")) {
            preview?.get(key).str()?.takeIf { it.isNotBlank() }?.let { Text("$name: $it", Vita.type.small) }
        }
    }
}

/** A question the agent asked and what the user said. */
@Composable
private fun Answered(host: ThreadHost, step: FeedActivity, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val history = remember(step) { getQuestionAnswerHistory(step.entry.questionAnswer!!, step.item.questions) }
    val colors = Vita.colors
    val by = step.item.answeredBy
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().touchRow(label = if (open) say(R.string.thread_show_less) else say(R.string.thread_show_all_of_it), onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = Margin, vertical = 12.dp).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(if (open) 14.dp else 4.dp),
        ) {
            for (entry in if (open) history.entries else history.entries.take(1)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    entry.question?.let { Text(it, Vita.type.small, color = colors.muted, maxLines = if (open) Int.MAX_VALUE else 2) }
                    if (entry.text.isNotEmpty()) Text(entry.text, Vita.type.row, maxLines = if (open) Int.MAX_VALUE else 3)
                    if (open && entry.attachments.isNotEmpty()) SentMedia(host, entry.attachments, null, Modifier.fillMaxWidth())
                }
            }
            if (!open && history.entries.size > 1) Text(many(R.plurals.thread_and_more, history.entries.size - 1), Vita.type.small, color = colors.faint)
        }
        if (by != null) Opens(say(R.string.thread_answered_by, rememberName(by)), say(R.string.thread_open), Modifier) { host.open(by) }
    }
}

/** The way to older activity. It loads by itself when the reader comes near, so it only speaks up when that failed. */
@Composable
internal fun EarlierRow(top: Boolean, loading: Boolean, error: String?, modifier: Modifier, onLoad: () -> Unit) {
    Column(modifier.fillMaxWidth().touchRow(!loading, onClick = onLoad).heightIn(min = 48.dp).padding(horizontal = Margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(if (loading) say(R.string.thread_loading) else if (top) say(R.string.thread_load_earlier_activity) else say(R.string.thread_load_skipped_activity), Vita.type.small, Modifier.shimmer(loading), color = Vita.colors.muted)
        if (error != null && !loading) Text(error, Vita.type.small, color = Vita.colors.rose)
    }
}

/** Three lines in the shape of the work that is on its way, or the way to ask for it again. */
@Composable
internal fun WaitingRow(failed: Boolean, modifier: Modifier, onRetry: () -> Unit) {
    if (failed) {
        Box(modifier.fillMaxWidth().touchRow(onClick = onRetry).heightIn(min = 48.dp).padding(horizontal = Margin), contentAlignment = Alignment.CenterStart) {
            Text(say(R.string.thread_couldnt_load_work_tap_to_retry), Vita.type.small, color = Vita.colors.rose)
        }
    } else {
        Column(modifier.padding(horizontal = Margin, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            for (width in listOf(210, 260, 170)) Skeleton(Modifier.width(width.dp).heightIn(min = 14.dp))
        }
    }
}

@Composable
internal fun WidgetRow(modifier: Modifier) = Aside(say(R.string.thread_the_agent_made_a_home_screen), modifier)

private fun isToday(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()

/** The same where a name needs the room: the time of day, and of an earlier day only its date. */
internal fun shortTimeLabel(at: Long): String = if (isToday(at)) timeLabel(at) else DateUtils.formatDateTime(Language.context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)

/** The time of day as the phone writes it, with the date once that is needed to tell. */
internal fun timeLabel(at: Long): String {
    val date = if (isToday(at)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(Language.context, at, DateUtils.FORMAT_SHOW_TIME or date)
}

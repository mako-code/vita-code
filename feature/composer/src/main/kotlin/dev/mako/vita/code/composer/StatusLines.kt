package dev.mako.vita.code.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.name
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CatalogProvider
import dev.mako.vita.protocol.LimitReport
import dev.mako.vita.protocol.ResetCredit
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadControl
import dev.mako.vita.protocol.formatDuration
import dev.mako.vita.protocol.isCompactCommand
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.resetCredits
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A hairline under what stands above the message, from where its words begin to where they end. */
@Composable
internal fun Modifier.ruledOff(): Modifier = if (!LocalDocked.current) this else Vita.colors.line.let { line ->
    drawBehind {
        val y = size.height - 0.5.dp.toPx()
        drawLine(line, Offset(DockText.toPx(), y), Offset(size.width - DockText.toPx(), y), 0.75.dp.toPx().coerceAtLeast(1f))
    }
}

/** One quiet sentence above the message, with at most one thing to do about it. */
@Composable
internal fun StatusLine(text: String, action: String? = null, color: Color = Vita.colors.muted, urgent: Boolean = false, onDismiss: (() -> Unit)? = null, maxLines: Int = 8, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().ruledOff().padding(start = if (LocalDocked.current) DockText else 24.dp, end = if (onDismiss != null) 12.dp else 18.dp).semantics { liveRegion = if (urgent) LiveRegionMode.Assertive else LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Beside(Modifier.weight(1f)) {
            val style = if (action == null) Vita.type.small else Vita.type.small.copy(lineBreak = LineBreak.Heading)
            Text(text, style, Modifier.padding(vertical = 14.dp), color = color, maxLines = maxLines)
            if (action != null) Text(action, Vita.type.label, Modifier.press(onClick = onAction).heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 15.dp), maxLines = 1)
        }
        if (onDismiss != null) IconButton(Icons.Close, stringResource(R.string.composer_dismiss_3), tint = Vita.colors.faint, onClick = onDismiss)
    }
}

/** Words with what can be done about them at their end, or below them where that would leave the words too little room. */
@Composable
internal fun Beside(modifier: Modifier, content: @Composable () -> Unit) =
    Beside(modifier, gap = 0.dp, actionInset = 6.dp, content = content)

@Composable
private fun Beside(modifier: Modifier, gap: Dp, actionInset: Dp, content: @Composable () -> Unit) = Layout(content, modifier) { parts, constraints ->
    val width = constraints.maxWidth
    val action = parts.getOrNull(1)?.measure(Constraints(maxWidth = width))
    val space = gap.roundToPx()
    val below = action != null && action.width + space > width * 0.42f
    val words = parts[0].measure(Constraints(maxWidth = if (below || action == null) width else width - action.width - space))
    val height = when {
        action == null -> words.height
        below -> words.height + space + action.height
        else -> maxOf(words.height, action.height)
    }.coerceAtLeast(constraints.minHeight)
    layout(width, height) {
        words.placeRelative(0, if (below) 0 else (height - words.height) / 2)
        // Its own padding would make it stand further in than the words above it.
        action?.placeRelative(if (below) -actionInset.roundToPx() else width - action.width, if (below) words.height + space else (height - action.height) / 2)
    }
}

/**
 * After a long pause the computer sums a long conversation up before it goes on, unless it is told to load all of it.
 * It is a choice like any other: both are in sight, and the bar lies on the one that counts.
 */
@Composable
internal fun ContextChoice(size: String, all: Boolean, onAll: (Boolean) -> Unit) {
    val explains = if (all) stringResource(R.string.composer_your_next_message_loads_all_tokens_again, size) else stringResource(R.string.composer_long_idle_conversation_tokens_are_summarized, size)
    val choices = listOf(stringResource(R.string.composer_summary), stringResource(R.string.composer_all_of_it, size))
    val measurer = rememberTextMeasurer()
    val label = Vita.type.label
    val widest = remember(choices, label, measurer) { choices.maxOf { measurer.measure(it, label).size.width } }
    Layout(
        {
            Text(stringResource(R.string.composer_continue_with), label, Modifier.semantics { contentDescription = explains }, color = Vita.colors.muted, maxLines = 1)
            Segments(choices, if (all) 1 else 0) { onAll(it == 1) }
        },
        Modifier.fillMaxWidth().ruledOff().padding(start = DockText, end = DockText, top = 10.dp, bottom = 10.dp),
    ) { (name, choice), constraints ->
        val width = constraints.maxWidth
        val words = name.measure(Constraints(maxWidth = width))
        val gap = 16.dp.roundToPx()
        val beside = width - words.width - gap
        // Both stay on one line, or the choice gets the whole width below its name.
        val needs = (widest + 28.dp.roundToPx()) * choices.size
        if (needs <= beside) {
            val bar = choice.measure(Constraints.fixedWidth(needs.coerceAtLeast(220.dp.roundToPx()).coerceAtMost(beside)))
            val high = maxOf(words.height, bar.height)
            layout(width, high) { words.placeRelative(0, (high - words.height) / 2); bar.placeRelative(width - bar.width, (high - bar.height) / 2) }
        } else {
            val bar = choice.measure(Constraints.fixedWidth(width))
            layout(width, words.height + 8.dp.roundToPx() + bar.height) { words.placeRelative(0, 0); bar.placeRelative(0, words.height + 8.dp.roundToPx()) }
        }
    }
}

/** The account ran dry in the middle of the work. */
@Composable
internal fun LimitCard(limit: UsageLimit, provider: String, enabled: Boolean, answering: Answering, onResume: (Boolean) -> Unit, onSnooze: (Boolean) -> Unit, onUsage: (() -> Unit)?) {
    val reset = moment(limit.resetAt)
    // The buttons can stack into three rows, so they scroll with the error on a short screen.
    val scroll = rememberScrollState()
    RequestSurface(if (LocalDocked.current) Modifier.leavesRoom().softEdges(scroll, Vita.colors.sheet).verticalScroll(scroll) else Modifier) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.composer_reached_its_limit, provider), Vita.type.title)
            Text(if (reset != null) stringResource(R.string.composer_next_reset, reset) else stringResource(R.string.composer_the_agent_goes_on_once_the_limit), Vita.type.small, color = Vita.colors.muted)
            answering.problem?.let { Text(it, Vita.type.small, color = Vita.colors.rose) }
        }
        val ready = enabled && limit.resetAt != null && answering.busy == null
        Button(if (limit.autoResume) stringResource(R.string.composer_dont_resume_by_itself) else stringResource(R.string.composer_resume_when_it_resets), Modifier.fillMaxWidth(), if (limit.autoResume) Tone.Quiet else Tone.Primary, ready) { onResume(!limit.autoResume) }
        val snooze: @Composable (Modifier) -> Unit = { place ->
            Button(if (limit.snooze) stringResource(R.string.composer_wake_now) else stringResource(R.string.composer_snooze_until_then), place, Tone.Quiet, ready) { onSnooze(!limit.snooze) }
        }
        if (onUsage != null) ButtonPair(
            back = snooze,
            ahead = { place ->
                Button(stringResource(R.string.composer_see_usage), place, Tone.Quiet, onClick = onUsage)
            },
        ) else snooze(Modifier.fillMaxWidth())
    }
}

/** What is left on the account that does the work here. */
@Composable
internal fun UsageSheet(connection: EnvironmentConnection, provider: CatalogProvider?) {
    val colors = Vita.colors
    val limits by produceState<LimitReport?>(null, provider?.instanceId) {
        connection.config.collect { config -> value = config?.providers?.find { it.instanceId == provider?.instanceId }?.limits }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(provider?.let { stringResource(R.string.composer_usage_of, it.name) } ?: stringResource(R.string.composer_usage), Vita.type.title)
        val windows = limits?.windows.orEmpty()
        if (windows.isEmpty()) {
            val why = limits?.unavailable?.message ?: if (limits?.needsUsageAccess == true) stringResource(R.string.composer_allow_usage_access_for_this_account_on, connection.saved.label) else stringResource(R.string.composer_this_account_reports_no_limits)
            Text(why, Vita.type.body, color = colors.muted)
        }
        windows.forEach { window ->
            val used = window.usedPercent.toFloat() / 100f
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row {
                    Text(window.name(LocalResources.current), Vita.type.row, Modifier.weight(1f))
                    Text(stringResource(R.string.composer_left, percent(1 - used)), Vita.type.label, color = if (used > 0.9f) colors.rose else colors.muted)
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 6.dp).drawBehind {
                    drawRoundRect(colors.line, cornerRadius = CornerRadius(size.height / 2))
                    drawRoundRect(if (used > 0.9f) colors.rose else colors.ink, size = Size(size.width * used.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(size.height / 2))
                })
                moment(window.resetsAt)?.let { Text(stringResource(R.string.composer_next_reset, it), Vita.type.small, color = colors.muted) }
            }
        }
        val credits = remember(limits) { resetCredits(limits) }
        if (credits.any { it.count > 0 }) ResetCredits(connection, provider?.instanceId.orEmpty(), credits)
    }
}

/** Saved resets clear the limits at once. Using one is final, so it asks first. */
@Composable
private fun ResetCredits(connection: EnvironmentConnection, instanceId: String, credits: List<ResetCredit>) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val colors = Vita.colors
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val may = scopes.allow(Scope.ProvidersManage)
    var using by remember { mutableStateOf<String?>(null) }
    var outcome by remember { mutableStateOf<String?>(null) }
    fun use(credit: ResetCredit) = navigator.confirm(Language.resources.getString(R.string.composer_use_a_saved_reset), if (credit.kind == null) Language.resources.getString(R.string.composer_this_cant_be_undone, credit.warning) else Language.resources.getString(R.string.composer_use_reset_of, credit.kind.orEmpty(), credit.warning), Language.resources.getString(R.string.composer_use_it), danger = false) {
        if (using != null) return@confirm
        using = credit.id.orEmpty()
        outcome = null
        // The answer matters even if the sheet is closed meanwhile.
        graph.scope.launch(Dispatchers.Main) {
            val said = try {
                val answer = connection.call("provider.consumeResetCredit", buildJsonObject { put("instanceId", instanceId); credit.id?.let { put("creditId", it) } }).obj()
                answer?.get("warning").str() ?: when (answer?.get("outcome").str()) {
                    "reset" -> Language.resources.getString(R.string.composer_done_the_limits_are_cleared)
                    "nothingToReset" -> Language.resources.getString(R.string.composer_there_is_nothing_to_reset_right_now)
                    "alreadyRedeemed" -> Language.resources.getString(R.string.composer_that_reset_was_already_used)
                    else -> Language.resources.getString(R.string.composer_there_is_no_saved_reset_left)
                }
            } catch (_: IOException) {
                Language.resources.getString(R.string.composer_isnt_connected_check_the_limits_before_you, connection.saved.label)
            } catch (error: RpcException) {
                error.message ?: Language.resources.getString(R.string.composer_the_reset_could_not_be_used)
            }
            outcome = said
            using = null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        credits.forEach { credit ->
            Beside(Modifier.fillMaxWidth().heightIn(min = 54.dp), gap = 12.dp, actionInset = 0.dp) {
                Column {
                    Text(credit.summary, Vita.type.row)
                    moment(credit.expiresAt)?.let { Text(stringResource(R.string.composer_expires, it), Vita.type.small, color = colors.muted) }
                }
                if (credit.count > 0) Button(if (using == credit.id.orEmpty()) stringResource(R.string.composer_using) else stringResource(R.string.composer_use), tone = Tone.Quiet, enabled = may && using == null) { use(credit) }
            }
        }
        if (!may) Text(stringResource(R.string.composer_this_phone_may_not_manage_accounts_on, connection.saved.label), Vita.type.small, color = colors.muted)
        outcome?.let { Text(it, Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

private fun goalTitle(status: String?, working: Boolean) = when (status) {
    "active" -> if (working) Language.resources.getString(R.string.composer_pursuing_goal) else Language.resources.getString(R.string.composer_goal_set)
    "paused" -> Language.resources.getString(R.string.composer_goal_paused)
    "blocked" -> Language.resources.getString(R.string.composer_goal_blocked)
    "usage_limited" -> Language.resources.getString(R.string.composer_goal_hit_a_usage_limit)
    "budget_limited" -> Language.resources.getString(R.string.composer_goal_reached_its_token_budget)
    "complete" -> Language.resources.getString(R.string.composer_goal_complete)
    else -> Language.resources.getString(R.string.composer_goal)
}

internal fun goalLine(goal: JsonObject, working: Boolean) = goalTitle(goal["status"].str(), working) + "\n" + goal["objective"].str().orEmpty()

@Composable
internal fun GoalSheet(goal: JsonObject, driver: String?, working: Boolean, enabled: Boolean, onCommand: (String) -> Unit, close: () -> Unit) {
    val used = goal["tokensUsed"].long()?.takeIf { it > 0 }
    val facts = listOfNotNull(
        used?.let { goal["tokenBudget"].long()?.let { stringResource(R.string.composer_of_tokens, tokens(used), tokens(it)) } ?: stringResource(R.string.composer_tokens, tokens(used)) },
        goal["timeUsedSeconds"].long()?.takeIf { it >= 60 }?.let { formatDuration(it * 1000) },
        goal["checks"].long()?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.composer_checks, it.toInt(), it.toInt()) },
    ).joinToString(" · ")
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(goalTitle(goal["status"].str(), working), Vita.type.title)
        Text(goal["objective"].str().orEmpty(), Vita.type.body)
        if (facts.isNotEmpty()) Text(facts, Vita.type.small, color = Vita.colors.muted)
        val status = goal["status"].str()
        val clears = driver != "antigravity"
        if (clears && driver != "claudeAgent" && !working && status != "active" && status != "complete") Button(stringResource(R.string.composer_resume_goal), Modifier.fillMaxWidth(), enabled = enabled) { onCommand("/goal resume"); close() }
        if (clears) Button(stringResource(R.string.composer_clear_goal), Modifier.fillMaxWidth(), Tone.Quiet, enabled) { onCommand("/goal clear"); close() }
    }
}

/** Bound the notices before measuring the text field. A new task has a heading and a project row as well. */
@Composable
internal fun Modifier.noticeArea(reserveSetup: Boolean = false): Modifier {
    val scroll = rememberScrollState()
    val background = if (LocalDocked.current) Vita.colors.sheet else Vita.colors.ground
    val header = Vita.type.small.lineHeight
    val line = Vita.type.ask.lineHeight
    return fillMaxWidth().layout { measurable, constraints ->
        // Leave two lines above the compact project row. Account for the actual font scale.
        val reserve = if (reserveSetup) 136.dp.roundToPx() + header.roundToPx() + line.roundToPx() * 2 else 132.dp.roundToPx()
        val limit = (constraints.maxHeight - reserve).coerceIn(48.dp.roundToPx(), 280.dp.roundToPx())
        val lines = measurable.measure(constraints.copy(maxHeight = minOf(limit, constraints.maxHeight)))
        layout(lines.width, lines.height) { lines.placeRelative(0, 0) }
    }.animateContentSize(Springs.spatial(), Alignment.BottomStart).softEdges(scroll, background).verticalScroll(scroll)
}

/** Everything there is to say above the message, in order of how much it matters. Usually nothing. */
@Composable
internal fun StatusLines(
    control: ThreadControl,
    compactTokens: Long?,
    draft: Draft,
    editing: Boolean,
    advisory: CatalogProvider.Advisory?,
    problem: String?,
    permission: String?,
    blockedMode: Pair<RuntimeModeChoice, RuntimeModeChoice?>?,
    keepsAll: Boolean,
    /** The message is being written. */
    writes: Boolean,
    waiting: Pair<Int, Boolean>,
    machine: String,
    feedback: Feedback?,
    onKeepAll: () -> Unit,
    onForceStop: () -> Unit,
    onQueue: () -> Unit,
    onEndEdit: () -> Unit,
    onMode: (String) -> Unit,
    onModel: () -> Unit,
    onGoal: (JsonObject) -> Unit,
    onFeedbackDone: () -> Unit,
    refused: Boolean = false,
    onBackgroundStop: (() -> Unit)? = null,
    onDismissRefusal: () -> Unit = {},
    needsScreen: Boolean = false,
) {
    val colors = Vita.colors
    val queued = control.queue.size
    Column(Modifier.noticeArea()) {
        permission?.let { StatusLine(it) }
        when (control.stop) {
            ThreadControl.Stop.Unresponsive -> StatusLine(stringResource(R.string.composer_the_agent_is_not_responding_to_stop), stringResource(R.string.composer_force_stop), colors.rose, urgent = true, onAction = onForceStop)
            ThreadControl.Stop.Stopping -> StatusLine(stringResource(R.string.composer_stopping))
            null -> Unit
        }
        // The live status below already explains what blocks Send and offers another account.
        val returned = draft.notes.singleOrNull()?.kind == DraftNote.Kind.MessageReturned
        val notice = if (returned && problem != null) null else draft.notice
        val refusal = if (refused && draft.notes.none { it.kind == DraftNote.Kind.BackgroundWork })
            stringResource(CoreR.string.core_background_held) else null
        if (notice != null || refusal != null) StatusLine(
            if (notice == null) refusal.orEmpty() else if (refusal == null) notice else "$notice\n\n$refusal",
            action = stringResource(R.string.composer_stop).takeIf { onBackgroundStop != null },
            color = colors.ink, urgent = true, maxLines = Int.MAX_VALUE,
            onDismiss = { draft.notice = null; onDismissRefusal() },
            onAction = { onBackgroundStop?.invoke() },
        )
        when {
            problem != null -> StatusLine(problem, stringResource(R.string.composer_choose_a_model), colors.ink, maxLines = Int.MAX_VALUE, onAction = onModel)
            advisory != null -> StatusLine(advisory.text, color = if (advisory.broken) colors.rose else colors.muted, urgent = advisory.broken, maxLines = Int.MAX_VALUE)
        }
        blockedMode?.let { (now, instead) ->
            StatusLine(stringResource(R.string.composer_is_no_longer_allowed_here, now.label, now.blocked.orEmpty()), instead?.let { stringResource(R.string.composer_use_2, it.label) }, colors.ink) { instead?.let { onMode(it.mode) } }
        }
        feedback?.let {
            when {
                it.id != null -> StatusLine(stringResource(R.string.composer_feedback_sent_to_openai_its_number_is, it.id), color = colors.ink, onDismiss = onFeedbackDone)
                it.error != null -> StatusLine(stringResource(R.string.composer_feedback_was_not_sent, it.error), color = colors.rose, maxLines = Int.MAX_VALUE, onDismiss = onFeedbackDone)
                else -> StatusLine(stringResource(R.string.composer_sending_feedback_to_openai))
            }
        }
        control.goal?.let { goal -> StatusLine(goalLine(goal, control.running), stringResource(R.string.composer_goal)) { onGoal(goal) } }
        when {
            editing -> StatusLine(stringResource(R.string.composer_editing_a_queued_message), stringResource(R.string.composer_cancel_2), colors.ink, onAction = onEndEdit)
            queued > 0 && control.held -> StatusLine(pluralStringResource(R.plurals.composer_queue_paused_messages_wait, queued, queued), stringResource(R.string.composer_show_2), onAction = onQueue)
        }
        val (unsent, online) = waiting
        if (unsent > 0 && !online) StatusLine(
            if (needsScreen) stringResource(R.string.composer_keep_open, machine)
            else pluralStringResource(R.plurals.composer_messages_are_sent_once_is_back, unsent, unsent, machine),
        )
        if (draft.freshSession) StatusLine(stringResource(R.string.composer_your_next_message_starts_a_fresh_session), stringResource(R.string.composer_keep_it), colors.ink) { draft.freshSession = false }
        // It only matters to somebody who writes. Whoever just reads is not asked.
        if (compactTokens != null) {
            val manualCompact by remember(draft) { derivedStateOf { isCompactCommand(draft.string) } }
            AnimatedVisibility(writes && !draft.freshSession && !editing && !manualCompact, enter = expandVertically(Springs.spatial(), Alignment.Bottom) + fadeIn(Springs.settle()), exit = shrinkVertically(Springs.spatial(), Alignment.Bottom) + fadeOut(Springs.quick())) {
                ContextChoice(tokens(compactTokens), keepsAll) { if (it != keepsAll) onKeepAll() }
            }
        }
    }
}

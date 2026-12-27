package dev.mako.vita.code.thread

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.WorkflowChoice
import dev.mako.vita.protocol.WorkflowFact
import dev.mako.vita.protocol.WorkflowPlace
import dev.mako.vita.protocol.WorkflowQuestion
import dev.mako.vita.protocol.WorkflowSubject
import dev.mako.vita.protocol.WorkflowTone
import dev.mako.vita.protocol.issue
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.threadId
import dev.mako.vita.protocol.workflowMark
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
internal fun toneColor(tone: WorkflowTone): Color = when (tone) {
    WorkflowTone.Input -> Vita.asks
    WorkflowTone.Failed -> Vita.colors.rose
    WorkflowTone.Working -> Vita.colors.iris
    WorkflowTone.Quiet, WorkflowTone.Done -> Vita.colors.muted
}

/** Two letters in one of a few grays, the same every time, so that a list can be read by its marks. */
@Composable
internal fun WorkflowMark(name: String, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    val mark = remember(name) { workflowMark(name) }
    val (fill, ink) = when (mark.tone) {
        0 -> colors.lifted to colors.ink
        1 -> colors.muted to colors.ground
        2 -> colors.line to colors.ink
        3 -> colors.lifted to colors.muted
        else -> colors.ink to colors.ground
    }
    Box(
        modifier.widthIn(min = 26.dp).background(fill, Shapes.icon).padding(horizontal = 5.dp, vertical = 1.dp).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) { Text(mark.letters, Vita.type.small.copy(fontSize = Vita.type.small.fontSize * 0.82f, fontWeight = FontWeight(600)), color = ink, maxLines = 1) }
}

internal fun agoWords(at: Long, now: Long): String =
    if (now - at < 60_000) say(R.string.thread_just_now) else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()

private val emphasisMarks = Regex("\\*\\*|__|`")

/** Emphasis marks would show as asterisks and backticks. */
internal fun withoutEmphasis(text: String) = text.replace(emphasisMarks, "")

internal fun openAddress(context: Context, navigator: Navigator, url: String) {
    try {
        context.openLink(url)
    } catch (_: ActivityNotFoundException) {
        navigator.toast(say(R.string.thread_no_app_on_this_phone_opens))
    }
}

/** What a run is about, leading there. Plain words where this phone can't open it. */
@Composable
internal fun WorkflowAbout(subject: WorkflowSubject, connection: EnvironmentConnection, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val open = subjectOpener(subject, connection)
    Box((if (open == null) Modifier else Modifier.press(label = say(R.string.thread_open), onClick = open).heightIn(min = 48.dp).widthIn(min = 48.dp)).then(modifier).padding(vertical = 3.dp), contentAlignment = Alignment.CenterStart) {
        Text(subject.line, Vita.type.small, color = if (open == null) Vita.colors.muted else Vita.colors.iris, maxLines = maxLines)
    }
}

@Composable
private fun subjectOpener(subject: WorkflowSubject, connection: EnvironmentConnection): (() -> Unit)? {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    return remember(subject, connection) {
        val issue = subject.issue
        val pull = subject.pull
        val thread = subject.threadId
        val url = subject.url
        when {
            issue != null -> ({ navigator.open(Route.Issue(connection.id, issue.projectId, issue.tracker, issue.scope, issue.key, subject.title, issue.host)) })
            pull != null -> ({ navigator.open(Route.PullRequest(connection.id, pull.projectId, pull.repository, pull.number, subject.title, pull.host, url)) })
            thread != null -> ({ navigator.open(Route.Thread(connection.id, thread, subject.title)) })
            url != null -> ({ openAddress(context, navigator, url) })
            else -> null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkflowFacts(facts: List<WorkflowFact>, modifier: Modifier = Modifier) {
    if (facts.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        facts.forEach { fact ->
            Column {
                if (fact.label != null) Text(fact.label.orEmpty(), Vita.type.small, color = Vita.colors.muted)
                Text(fact.value, Vita.type.label)
            }
        }
    }
}

/** A result as its facts, then whatever has no name. */
@Composable
internal fun WorkflowResult(lines: List<WorkflowFact>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WorkflowFacts(lines.filter { it.label != null })
        lines.filter { it.label == null }.forEach { Text(it.value, Vita.type.body) }
    }
}

/** Why, in the user's words. It goes along with whichever answer is picked next. */
internal data class QuestionReason(val choice: String, val text: String)

/** A question a run asks. The card stands under its step, or by itself before the steps are read. */
@Composable
internal fun WorkflowQuestionCard(
    question: WorkflowQuestion,
    connection: EnvironmentConnection,
    act: WorkflowActs,
    reason: QuestionReason?,
    onReason: (QuestionReason) -> Unit,
    openThread: ((WorkflowPlace) -> (() -> Unit)?),
    modifier: Modifier = Modifier,
    askedAgo: String? = null,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val may = mayOperate(connection)
    val online = isOnline(connection)
    val view = question.view
    val key = "${question.name}:${question.askedAt}"
    val sending = act.answers[key]

    fun choose(choice: WorkflowChoice) {
        if (key in act.answers) return
        val given = reason?.text?.trim().orEmpty()
        if (choice.requireReason && given.isEmpty()) return onReason(QuestionReason(choice.value, reason?.text.orEmpty()))
        act.answers[key] = choice.value
        act.run(onEnd = { act.answers -= key }, beside = true) {
            connection.call("workflows.answer", buildJsonObject {
                put("runId", question.runId)
                put("name", question.name)
                put("choice", choice.value)
                if (given.isNotEmpty()) put("reason", given)
            })
        }
    }

    Column(modifier.fillMaxWidth().background(Vita.colors.raised, Shapes.card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (askedAgo != null) Text(say(R.string.thread_asked, askedAgo), Vita.type.small, color = Vita.asks)
        Text(view.title, Vita.type.row)
        view.body?.let { Text(withoutEmphasis(it), Vita.type.body, color = Vita.colors.muted) }
        view.links.forEach { link ->
            Row(Modifier.heightIn(min = 48.dp).press(label = say(R.string.thread_open)) { openAddress(context, navigator, link.url) }, verticalAlignment = Alignment.CenterVertically) {
                Text(link.label, Vita.type.label, color = Vita.colors.iris)
            }
        }
        view.choices.forEachIndexed { index, choice ->
            Choice(choice, first = index == 0, enabled = online && may && sending == null, sending = sending == choice.value) { choose(choice) }
        }
        if (reason != null) {
            TextBox(reason.text, { onReason(reason.copy(text = it)) }, say(R.string.thread_why_in_a_sentence), singleLine = false)
            if (reason.text.isBlank()) Text(say(R.string.thread_needs_a_reason, reason.choice), Vita.type.small, color = Vita.asks)
        }
        question.thread?.let(openThread)?.let { open -> Button(say(R.string.thread_ask_the_agent_first), Modifier.fillMaxWidth(), tone = Tone.Quiet, onClick = open) }
        if (!may) Text(say(R.string.thread_this_phone_may_read_runs_on, connection.saved.label), Vita.type.small, color = Vita.colors.muted)
    }
}

/** An answer, which can be longer than a button's one line. */
@Composable
private fun Choice(choice: WorkflowChoice, first: Boolean, enabled: Boolean, sending: Boolean, onClick: () -> Unit) {
    val colors = Vita.colors
    val strong = first && (enabled || sending)
    val ink = if (strong) colors.onAccent else if (enabled || sending) colors.ink else colors.faint
    Column(
        Modifier.fillMaxWidth().press(enabled, onClick = onClick).background(if (strong) colors.accent else colors.lifted, Shapes.button)
            .heightIn(min = 50.dp).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Text(if (sending) say(R.string.thread_sending_2, choice.value) else choice.value, Vita.type.label, color = ink)
        choice.description?.let { Text(it, Vita.type.small, color = if (strong) colors.onAccent.copy(alpha = 0.72f) else colors.muted) }
    }
}

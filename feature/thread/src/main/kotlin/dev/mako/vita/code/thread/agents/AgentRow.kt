package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.sign.AgentSign
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ChildAsk
import dev.mako.vita.protocol.Subagent
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.isTerminalSubagentStatus
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.spokenProgress
import dev.mako.vita.protocol.subagentCardPreview
import dev.mako.vita.protocol.subagentStatusLabel
import dev.mako.vita.protocol.subagentTitle
import dev.mako.vita.protocol.waitingForWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal val LocalCompactAgents = compositionLocalOf { false }

private val roleIntro = Regex("""^(?:act as|you are|you're) (?:the |an? )?([\p{L}\d /&+-]{1,48}?) (?:sub[- ]?)?agent(?: for (?:this|the) task)?[.!:]?(?:\s|$)""", RegexOption.IGNORE_CASE)
private val whitespace = Regex("""\s+""")

/** Some hosts give the child its entire launch prompt as a name. */
internal fun agentHeading(raw: String): String {
    val line = raw.trim().take(512).replace(whitespace, " ")
    val role = roleIntro.find(line)?.groupValues?.get(1)?.trim()
    return if (role.isNullOrEmpty()) line.ifBlank { say(R.string.thread_subagent) }
    else role.replaceFirstChar { it.uppercase() } + " agent"
}

/** One agent as a sentence: who, and what it is doing or how it ended. */
@Immutable
internal data class AgentSentence(val title: String, /** The whole sentence, with the title in it. */ val says: String, val word: String, val pulse: ThreadStatus, val running: Boolean, val startedAt: Long?, val completedAt: Long?, val place: AgentPlace?, val driver: String? = null, val preview: String? = null)

internal fun agentSentence(environmentId: String, item: TurnItem, live: Subagent?): AgentSentence {
    val status = live?.status ?: item.status
    val remote = live?.remoteChild ?: item.remoteChild
    // The launch item can still have an old progress update after the child has replied.
    val progress = live?.progress ?: item.progress?.takeUnless { isTerminalSubagentStatus(status) && status != item.status }
    val preview = subagentCardPreview(status, live?.result ?: item.result, progress)?.let { if (status == "running") spokenProgress(it) else it }
    val title = agentHeading(live?.title ?: item.title ?: subagentTitle(null, item.prompt.orEmpty()))
    val machine = remote?.label?.ifEmpty { null }
    fun said(plain: Int, there: Int) = if (machine == null) say(plain, title) else say(there, title, machine)
    val parked = live?.waitingForWork == true
    val waits = status == "waiting" || parked
    val says = when (status) {
        "pending" -> said(R.string.thread_agent_starts, R.string.thread_agent_starts_on)
        "running" -> when {
            preview == null -> said(R.string.thread_agent_works, R.string.thread_agent_works_on)
            machine == null -> say(R.string.thread_agent_says, title, preview)
            else -> say(R.string.thread_agent_says_on, title, machine, preview)
        }
        "completed" -> said(R.string.thread_agent_finished, R.string.thread_agent_finished_on)
        "failed" -> when {
            preview == null -> said(R.string.thread_agent_failed, R.string.thread_agent_failed_on)
            machine == null -> say(R.string.thread_agent_failed_with, title, preview)
            else -> say(R.string.thread_agent_failed_on_with, title, machine, preview)
        }
        "cancelled", "interrupted" -> said(R.string.thread_agent_stopped, R.string.thread_agent_stopped_on)
        else -> if (waits) said(R.string.thread_agent_waits, R.string.thread_agent_waits_on) else said(R.string.thread_agent_idle, R.string.thread_agent_idle_on)
    }
    return AgentSentence(
        title, says, preview?.takeIf { status == "running" } ?: subagentStatusLabel(status, live?.parked == true), when (status) {
            "completed" -> ThreadStatus.Done
            "cancelled", "interrupted" -> ThreadStatus.Offline
            else -> if (parked) ThreadStatus.Waiting else pulseOf(status)
        }, isRunning(status), live?.startedAt ?: item.startedAt,
        if (parked) null else live?.completedAt ?: item.completedAt, placeOf(environmentId, live?.childThreadId ?: item.childThreadId, remote),
        live?.driver?.takeIf { it.isNotBlank() } ?: item.driver?.takeIf { it.isNotBlank() },
        preview?.takeIf { status == "completed" || status == "failed" },
    )
}

private fun AgentSentence.asking(asks: List<ChildAsk>): AgentSentence {
    val ask = asks.find { it.key == place?.key } ?: return this
    return copy(word = say(if (ask.approval) R.string.thread_needs_your_approval else R.string.thread_has_a_question_for_you), says = say(if (ask.approval) R.string.thread_agent_needs_approval else R.string.thread_agent_has_question, title), pulse = ThreadStatus.Input)
}

/** Use the same task as the agents card. Older turns can have a previous assignment to the same child. */
internal fun AgentsNow.forItem(item: TurnItem): Subagent? {
    val id = item.subagentId ?: return null
    return tree.lines.firstOrNull { it.subagent?.id == id }?.subagent ?: core.subagents.find { it.id == id }
}

/** Keep the title and touch target still while progress changes. */
@Composable
internal fun AgentRow(host: ThreadHost, item: TurnItem, rail: StepRail, modifier: Modifier = Modifier) {
    val locales = LocalConfiguration.current.locales
    val agents = host.parts.agents
    val now by remember(host, item, locales) {
        agents.filterNotNull().map { it.forItem(item) }.distinctUntilChanged()
            .map { agentSentence(host.environmentId, item, it) }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(remember(host, item, locales) {
        val last = agents.value?.forItem(item) ?: host.states.value.subagents.find { it.id == item.subagentId }
        agentSentence(host.environmentId, item, last)
    })
    val asks by host.parts.asks.collectAsStateWithLifecycle()
    val agent = remember(now, asks) { now.asking(asks) }
    val place = agent.place
    val label = if (place?.machine != null && !host.reaches(place.environmentId)) {
        say(R.string.thread_read_this_agents_thread_on, place.machine)
    } else say(R.string.thread_open_this_agents_thread)
    AgentTile(
        title = agent.title,
        detail = listOfNotNull(place?.machine, agent.word).joinToString(" · "),
        status = agent.pulse,
        driver = agent.driver,
        preview = agent.preview,
        at = agent.startedAt ?: item.updatedAt,
        modifier = modifier,
        rail = rail,
        label = label,
        onClick = place?.let { { host.openPlace(it, agent.title) } },
        spoken = agent.driver?.let { "${providerName(it)}, ${agent.says}" } ?: agent.says,
    ) {
        Elapsed(host, agent.startedAt, agent.completedAt, agent.running)
    }
}

@Composable
internal fun AgentTile(
    title: String, detail: String, status: ThreadStatus, modifier: Modifier, rail: StepRail,
    label: String, onClick: (() -> Unit)?, driver: String? = null, spoken: String? = null,
    preview: String? = null, at: Long? = null, trailing: @Composable () -> Unit = {},
) {
    val colors = Vita.colors
    val active = status == ThreadStatus.Working
    val accent = when (status) {
        ThreadStatus.Input, ThreadStatus.Waiting -> colors.amber
        ThreadStatus.Failed -> colors.rose
        ThreadStatus.Offline -> colors.muted
        else -> colors.teal
    }
    val compact = LocalCompactAgents.current && status == ThreadStatus.Done
    val inset = if (rail.above || rail.below) StepStart else 16.dp
    val sign = driver?.let { AgentSign.of(it) }
    val short = remember(title) { agentHeading(title) }
    val summary = remember(preview, short) {
        preview?.take(320)?.trim()?.replace(whitespace, " ")?.takeUnless { it.isBlank() || it == short }
    }
    // The spoken sentence already includes the name and current activity. Keep timing and results separate.
    val described = if (spoken == null) Modifier else Modifier.clearAndSetSemantics { }
    Row(
        modifier.fillMaxWidth().railBeside(rail).padding(start = inset, end = 16.dp, top = 4.dp, bottom = 4.dp)
            .clip(Shapes.tile).then(if (compact) Modifier else Modifier.background(colors.raised))
            .then(if (onClick != null) Modifier.touchRow(label = label, inset = 0.dp, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { if (spoken != null) contentDescription = spoken }
            .padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 13.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when (status) {
            ThreadStatus.Failed, ThreadStatus.Input -> Icons.Warning
            ThreadStatus.Waiting -> Icons.Pause
            ThreadStatus.Offline -> Icons.Stop
            ThreadStatus.Done -> Icons.Check
            else -> Icons.Agent
        }
        if (compact) {
            Icon(icon, size = 16.dp, color = accent)
            Text(short, Vita.type.label, Modifier.weight(1f).then(described), color = colors.muted, maxLines = 1)
            if (at != null) ChatTime(at, clockOnly = true)
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.weight(1f).then(described), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(sign?.path ?: Icons.Agents, size = 18.dp, color = sign?.color(colors.dark) ?: colors.muted)
                        Text(short, Vita.type.label, Modifier.weight(1f), color = colors.ink, maxLines = 2)
                    }
                    if (at != null) ChatTime(at, clockOnly = true)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (active) {
                        val breath = rememberBreath(true)
                        Box(Modifier.size(7.dp).graphicsLayer { alpha = 0.55f + 0.45f * breath.value }.background(accent, CircleShape))
                    } else Icon(icon, size = 14.dp, color = accent)
                    AnimatedContent(detail, Modifier.weight(1f, fill = false).then(described), transitionSpec = { WordsChange }, label = "agent progress") {
                        Text(it, Vita.type.small, color = if (active) colors.muted else accent, maxLines = 2)
                    }
                    trailing()
                }
                if (summary != null) Text(
                    summary, Vita.type.small, if (status == ThreadStatus.Failed) described else Modifier,
                    color = colors.muted, maxLines = 2,
                )
            }
        }
        if (onClick != null) Icon(Icons.Next, size = 16.dp, color = colors.faint)
    }
}

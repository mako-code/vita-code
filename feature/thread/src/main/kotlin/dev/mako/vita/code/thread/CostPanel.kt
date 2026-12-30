package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Costs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.ThreadCost
import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.data.costOf
import dev.mako.vita.code.data.dollars
import dev.mako.vita.code.data.tokens
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.formatModelSlugName

/** What this chat has used so far. It is read when somebody asks, and not before. */
internal fun ThreadHost.costPanel(): Panel? =
    if (may(Scope.OrchestrationRead)) Panel(say(R.string.thread_cost), icon = Icons.Gauge) { CostPanel(connection, threadId) } else null

/** A price that nobody knows is a dash and never a zero. */
private fun Costs.price(): String = worth?.let { (if (unpriced) "≥ " else "≈ ") + dollars(it) } ?: "—"

@Composable
internal fun CostPanel(connection: EnvironmentConnection, threadId: String) {
    val graph = LocalGraph.current
    var cost by remember(connection, threadId) { mutableStateOf<ThreadCost?>(null) }
    var reading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(connection, threadId, tries) {
        reading = true
        failed = false
        attempt { UsageStore.of(graph).costOf(connection, threadId) { cost = it } }.onSuccess { cost = it }.onFailure { failed = true }
        reading = false
    }
    val names = connection.config.value?.providers.orEmpty().flatMap { it.models }.associate { it.slug to it.name }
    Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        val known = cost
        when {
            known == null && failed -> {
                Note(say(R.string.thread_cost_failed))
                ValueRow(say(R.string.thread_try_again)) { tries++ }
            }
            known == null -> Note(say(R.string.thread_cost_reading), live = true)
            known.all.tokens == 0L -> Note(say(R.string.thread_cost_none))
            else -> {
                ValueRow(say(R.string.thread_cost_worth), if (reading && known.all.worth == null) "…" else known.all.price())
                ValueRow(say(R.string.thread_cost_tokens), tokens(known.all.tokens.toDouble()))
                known.helpers?.takeIf { it.tokens > 0 }?.let { ValueRow(say(R.string.thread_cost_helpers), it.price(), note = tokens(it.tokens.toDouble())) }
                if (known.models.size > 1) known.models.forEach { (model, costs) -> ValueRow(names[model] ?: formatModelSlugName(model), costs.price(), note = tokens(costs.tokens.toDouble())) }
                Note(say(if (known.all.worth == null && !reading) R.string.thread_cost_unknown else if (known.all.unpriced && !reading) R.string.thread_cost_partly else R.string.thread_cost_about))
            }
        }
    }
}

@Composable
private fun Note(text: String, live: Boolean = false) =
    Text(text, Vita.type.small, Modifier.padding(horizontal = 20.dp, vertical = 10.dp).then(if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier), color = Vita.colors.muted)

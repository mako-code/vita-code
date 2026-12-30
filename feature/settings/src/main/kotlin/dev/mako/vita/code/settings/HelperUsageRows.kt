package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.dollars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.HelpUses
import dev.mako.vita.code.data.HelperUsage
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.TokenPrices
import dev.mako.vita.protocol.UsageReport
import dev.mako.vita.protocol.usageBook
import java.text.NumberFormat
import java.time.LocalDate
import kotlinx.coroutines.launch

@Composable
internal fun HelperUsageRows(uses: HelpUses, machines: List<Machine>) {
    val today = LocalDate.now().toEpochDay()
    val counts = uses.recent(today)
    if (counts.isEmpty()) {
        ValueRow(stringResource(R.string.settings_help_used_none))
        return
    }
    val rows = remember(uses, today) { counts.associate { it.first to uses.details(today, it.first) } }
    val all = rows.values.flatten()
    val graph = LocalGraph.current
    val store = remember(graph) { UsageStore.of(graph) }
    val answers by store.answers.collectAsStateWithLifecycle()
    val sources = all.map { it.machine }.toSet()
    val active = machines.filter { it.id in sources }
    LaunchedEffect(active.map { it.connection }) {
        active.forEach { launch { store.load(it.connection, UsageAsk.Recent) } }
    }
    val prices = remember(answers, sources) {
        sources.associateWith { id ->
            val summary = answers[id to UsageAsk.Recent]?.summary
            if (summary == null) emptyMap()
            else TokenPrices.of(usageBook(listOf(UsageReport(id, "", summary))).entries)
        }
    }
    UsageRow(stringResource(R.string.settings_helpers_total), counts.sumOf { it.second }, all, prices)
    var expanded by rememberSaveable { mutableStateOf(false) }
    ValueRow(stringResource(if (expanded) R.string.settings_show_less else R.string.settings_details)) { expanded = !expanded }
    if (!expanded) return
    counts.forEach { (feature, count) ->
        UsageRow(stringResource(feature.text.title), count, rows.getValue(feature), prices)
    }
    Note(stringResource(R.string.settings_helpers_note))
}

@Composable
private fun UsageRow(title: String, requests: Int, rows: List<HelperUsage>, prices: Map<String, Map<String, TokenPrices>>) {
    val number = NumberFormat.getIntegerInstance()
    fun coverage(n: Int) = if (n == requests) "" else " (${number.format(n)}/${number.format(requests)})"
    val tokens = if (rows.isEmpty()) "—" else {
        val approximate = if (rows.any { it.estimated }) "≈" else ""
        approximate + number.format(rows.sumOf { it.tokens.total }) + coverage(rows.sumOf { it.requests })
    }
    var priced = 0
    var cost = 0.0
    for (row in rows) {
        val rates = prices[row.machine] ?: continue
        val rate = rates[row.model] ?: rates[row.model.substringBefore('[')] ?: continue
        val value = rate.coveredWorth(row.tokens) ?: continue
        priced += row.requests
        cost += value
    }
    val amount = if (priced == 0) "—" else "≈" + dollars(cost) + coverage(priced)
    val note = stringResource(R.string.settings_helpers_tokens) + " " + tokens + "  ·  " + stringResource(R.string.settings_helpers_cost) + " " + amount
    ValueRow(title, stringResource(R.string.settings_helpers_requests) + " " + number.format(requests), note = note, noteBelow = true)
}

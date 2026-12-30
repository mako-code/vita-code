package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.dollars
import android.content.Intent
import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as Core
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RecapYear
import dev.mako.vita.protocol.YearHighlight
import dev.mako.vita.protocol.YearReport
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun YearPage(onBack: (() -> Unit)?) {
    val graph = LocalGraph.current
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val scope = remember(graph) { SettingsScope.of(graph) }
    val state by scope.observe()
    val store = remember(graph) { UsageStore.of(graph) }
    val selected by store.computers.collectAsStateWithLifecycle()
    val machines = state.machines.filter { selected == null || it.id in selected.orEmpty() }
    val sources = machines.map { it.yearSource() }
    var attempt by remember { mutableIntStateOf(0) }
    var older by remember { mutableStateOf(emptySet<String>()) }
    // A changed identity or grant removes the prior totals before another frame can show them.
    var read by remember(sources, attempt, older) { mutableStateOf(YearRead()) }
    val zone = ZoneId.systemDefault()
    LaunchedEffect(sources, attempt, older, zone) { readYear(sources, older, zone) { read = it } }
    val current = read
    val report = current.report
    val loading = current.pending.isNotEmpty()
    val partial = current.included.size != sources.size
    val locale = resources.configuration.locales[0]
    val format = remember(locale, context) { YearFormat(locale, DateFormat.is24HourFormat(context)) }
    val edge = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)

    SettingPage(stringResource(Core.string.core_year_review), onBack, actions = {
        if (sources.isNotEmpty()) IconButton(
            Icons.Refresh, stringResource(R.string.settings_refresh), enabled = !loading, busy = loading,
        ) {
            machines.filter { !it.ready && !it.pending }.forEach { it.connection.wake() }
            attempt++
        }
    }) {
        if (report != null && report.prompts > 0) {
            item("year") { MonthChart(report, format) }
            if (partial) item("limited") { Note(stringResource(R.string.year_limited)) }
            if (report.prompts < RecapYear.Minimum) item("small") { Note(stringResource(R.string.year_small, RecapYear.Minimum)) }
        } else item("start") {
            val message = when {
                state.machines.isEmpty() -> R.string.year_nothing
                sources.isEmpty() -> R.string.settings_scope_no_machine_title
                loading -> R.string.settings_usage_reading
                report != null -> R.string.year_empty
                else -> R.string.year_window
            }
            Column {
                Note(stringResource(message))
                if (message == R.string.year_empty) Note(stringResource(R.string.year_window))
            }
        }
        when {
            state.machines.isEmpty() -> item("connect") {
                Button(stringResource(R.string.settings_add_machine), edge, Tone.Quiet) { navigator.open(Route.Pair()) }
            }
            machines.isEmpty() -> item("select") {
                Button(stringResource(R.string.settings_usage_all_machines), edge, Tone.Quiet) { store.computers.value = null }
            }
        }
        if (partial || loading || report == null || report.prompts == 0) yearSources(machines, sources, current, older) { if (older == it) attempt++ else older = it }
        if (report != null && report.prompts > 0) {
            yearDetails(report, current.included.none { it in older }, resources, format)
            if (!partial && !loading) yearSources(machines, sources, current, older) { older = it }
            item("share") {
                Button(stringResource(R.string.year_share), edge, Tone.Quiet, enabled = !loading) {
                    val text = report.sharedTotals(resources, partial, format)
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    runCatching { context.startActivity(Intent.createChooser(send, null)) }
                        .onFailure { navigator.toast(resources.getString(R.string.year_share_failed)) }
                }
            }
        }
    }
}

private fun LazyListScope.yearSources(
    machines: List<Machine>,
    sources: List<YearSource>,
    read: YearRead,
    older: Set<String>,
    choose: (Set<String>) -> Unit,
) {
    if (sources.isEmpty()) return
    val legacy = sources.any { it.access == HistoryAccess.Older }
    item("sources") {
        Section(stringResource(R.string.usage_computers), if (legacy) stringResource(R.string.year_read_note) else null) {
            sources.forEachIndexed { index, source ->
                val label = machines[index].label
                val id = source.id
                val old = source.access == HistoryAccess.Older
                val status = when {
                    id in read.failed -> stringResource(R.string.year_failed)
                    id in read.included -> stringResource(R.string.year_included)
                    read.scanning == id && read.total > 0 -> stringResource(R.string.usage_threads_reading, read.scanned, read.total)
                    id in read.pending -> stringResource(R.string.settings_usage_reading)
                    source.access == HistoryAccess.Waiting -> stringResource(R.string.settings_link_connecting)
                    source.access == HistoryAccess.Restricted -> stringResource(R.string.year_access)
                    source.access == HistoryAccess.Offline -> stringResource(R.string.settings_link_offline)
                    old -> stringResource(R.string.year_older)
                    else -> stringResource(R.string.settings_usage_reading)
                }
                if (old && id !in read.included) {
                    val cancel = id in read.pending
                    val action = if (cancel) Core.string.core_cancel else R.string.year_read
                    ValueRow(label, stringResource(action), note = status, onClick = {
                        choose(if (cancel) older - id else older + id)
                    })
                } else ValueRow(label, note = status)
            }
        }
    }
}

private class YearFormat(val locale: Locale, is24Hour: Boolean) {
    private val counts = NumberFormat.getIntegerInstance(locale)
    private val day = pattern("MMMd")
    private val hour = pattern(if (is24Hour) "Hm" else "hm")
    private fun pattern(skeleton: String) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    fun date(value: LocalDate): String = day.format(value)
    fun time(value: Int): String = hour.format(LocalTime.of(value, 0))
    fun count(value: Number): String = counts.format(value)
    fun month(index: Int, style: TextStyle) = Month.of(index + 1).getDisplayName(style, locale)
}

@Composable
private fun MonthChart(report: YearReport, format: YearFormat) {
    val colors = Vita.colors
    val months = report.months
    val peak = months.max().coerceAtLeast(1)
    val motion = remember { Animatable(0f) }
    LaunchedEffect(motion) { motion.animateTo(1f, Springs.scene()) }
    val chart = stringResource(R.string.year_month)
    val detail = remember(months, format, chart) {
        months.indices.joinToString(", ", prefix = "$chart. ") { index ->
            format.month(index, TextStyle.FULL_STANDALONE) + " " + format.count(months[index])
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.year_window), Vita.type.label, color = colors.muted)
        Text(format.count(report.prompts), Vita.type.headline, Modifier.padding(top = 12.dp))
        Text(stringResource(R.string.year_prompts), Vita.type.row, color = colors.muted)
        Canvas(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp).height(112.dp).semantics { contentDescription = detail }) {
            val step = size.width / 12
            val width = minOf(step * 0.62f, 20.dp.toPx())
            val base = size.height - width / 2
            val progress = motion.value
            for (i in months.indices) {
                val x = step * (i + 0.5f)
                val from = Offset(x, base)
                val amount = months[i]
                val reveal = (progress * 1.25f - i / 44f).coerceIn(0f, 1f)
                val color = when (amount) {
                    0 -> colors.line
                    peak -> colors.accent
                    else -> colors.iris
                }
                val height = (size.height - width) * amount / peak * reveal
                drawLine(color, from, Offset(x, base - height), width, StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val labels = if (LocalDensity.current.fontScale > 1.5f) listOf(0, 11) else listOf(0, 4, 7, 11)
            for (month in labels) {
                Text(format.month(month, TextStyle.SHORT_STANDALONE), Vita.type.tiny, color = colors.muted)
            }
        }
    }
}

private fun LazyListScope.yearDetails(report: YearReport, showPhone: Boolean, resources: Resources, format: YearFormat) {
    val text = { key: Int -> resources.getString(key) }
    section("days", text(R.string.year_calendar), text(R.string.year_day_note)) {
        ValueRow(text(R.string.year_days), format.count(report.daily.size))
        ValueRow(text(R.string.year_streak), format.count(report.streak))
        val most = report.months.indices.maxBy { report.months[it] }
        ValueRow(text(R.string.year_top_month), format.month(most, TextStyle.FULL_STANDALONE), note = format.count(report.months[most]) + " · " + text(R.string.year_prompts))
        report.busiest?.let { day ->
            ValueRow(text(R.string.year_day), format.date(day), note = format.count(report.daily.getValue(day)) + " · " + text(R.string.year_prompts))
        }
        report.busiestHour?.let { ValueRow(text(R.string.year_hour), format.time(it)) }
    }
    section("threads", text(R.string.usage_threads)) {
        ValueRow(text(R.string.year_thread_totals), format.count(report.conversations))
        ValueRow(text(R.string.year_settled), format.count(report.settled))
        ValueRow(text(R.string.year_longest), format.count(report.longest))
        if (showPhone) ValueRow(text(R.string.year_phone), format.count(report.phone))
        if (report.handoffs > 0) ValueRow(text(R.string.year_tasks), format.count(report.handoffs))
    }
    if (report.models.isNotEmpty()) section("models", text(R.string.year_models)) {
        var all by remember(report) { mutableStateOf(false) }
        report.models.entries.take(if (all) report.models.size else 5).forEach { (name, count) ->
            ValueRow(name, format.count(count))
        }
        if (!all && report.models.size > 5) LinkRow(text(R.string.year_more)) { all = true }
    }
    if (report.pairs.isNotEmpty()) section("hand-offs", text(R.string.year_duos)) {
        report.pairs.entries.take(5).forEach { (pair, count) ->
            ValueRow("${pair.first} → ${pair.second}", format.count(count))
        }
    }
    report.spend?.let { spend ->
        val start = Instant.ofEpochMilli(maxOf(RecapYear.start, spend.since)).atZone(ZoneOffset.UTC).toLocalDate()
        section("cost", text(R.string.year_value), resources.getString(R.string.year_value_note, format.date(start))) {
            ValueRow(text(R.string.year_value_total), dollars(spend.usd, format.locale))
            spend.models.entries.take(3).forEach { (model, cost) -> ValueRow(model, dollars(cost, format.locale)) }
            val high = spend.peakUsd
            if (high != null) ValueRow(text(R.string.year_peak_spend), dollars(high, format.locale), note = spend.peakDay?.let(format::date))
        }
    }
    if (report.peak > 0 || report.highlights.isNotEmpty()) section(
        "recent", text(R.string.year_recent), if (report.highlights.isEmpty()) null else text(R.string.year_comparison),
    ) {
        if (report.peak > 0) {
            ValueRow(text(R.string.year_peak), format.count(report.peak))
            ValueRow(text(R.string.year_time), span(report.recentWorkMs))
        }
        report.highlights.forEach { highlight ->
            val label = when (highlight.measure) {
                YearHighlight.Measure.Peak -> R.string.year_peak
                YearHighlight.Measure.Handoffs -> R.string.year_tasks
                YearHighlight.Measure.Busiest -> R.string.year_day
                YearHighlight.Measure.Phone -> R.string.year_share_phone
                YearHighlight.Measure.Night -> R.string.year_share_night
                YearHighlight.Measure.Weekend -> R.string.year_share_weekend
                YearHighlight.Measure.Morning -> R.string.year_share_morning
                YearHighlight.Measure.Minutes -> R.string.year_per_prompt
            }
            ValueRow(text(label), resources.getString(R.string.year_top, highlight.top))
        }
    }
}

// Explicit allowlist. No source labels, custom model names, costs, or prompts are sent to another app.
private fun YearReport.sharedTotals(resources: Resources, partial: Boolean, format: YearFormat) = buildString {
    appendLine(resources.getString(Core.string.core_year_review))
    appendLine(resources.getString(R.string.year_window))
    if (partial) appendLine(resources.getString(R.string.year_partial))
    appendLine()
    for ((name, value) in listOf(
        R.string.year_prompts to prompts, R.string.usage_threads to conversations,
        R.string.year_days to daily.size, R.string.year_streak to streak,
    )) appendLine(resources.getString(name) + " · " + format.count(value))
}.trimEnd()

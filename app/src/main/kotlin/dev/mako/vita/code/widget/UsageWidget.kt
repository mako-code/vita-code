package dev.mako.vita.code.widget

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import dev.mako.vita.code.R
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.settings.UsageBrief
import dev.mako.vita.code.settings.readTime
import dev.mako.vita.code.vita
import kotlinx.coroutines.flow.first
import dev.mako.vita.code.settings.R as SettingsR

/** How much of an account a row shows. Each has all that the one before it has. */
internal enum class Detail {
    /** Its name and what is left. */
    Name,

    /** And that as a bar. */
    Bar,

    /** And when it is empty or given back. */
    Note,

    /** And its other limits, each in a row of its own. */
    All,
}

/** One limit in a row: of an account, or below it one more of its [others]. */
internal class LimitLine(val name: String, val note: String, val limit: UsageBrief.Limit, val others: List<LimitLine> = emptyList())

/** What stands in the widget at one size. */
internal class UsagePlan(
    val frame: FramePlan, val headline: Headline, val line: String?, val lineRows: Int, val rows: List<LimitLine>, val columns: Int, val detail: Detail, /** With how many lines each takes. */ val missing: List<Pair<String, Int>>, val foot: String?,
) {
    companion object {
        /** [brief] is null before any computer has said anything. */
        fun of(context: Context, brief: UsageBrief?, now: Long, showUsed: Boolean, size: DpSize, text: Resources): UsagePlan {
            val ruler = Ruler(context)
            val width = size.width.value - 2 * Edge
            val height = size.height.value
            val low = height < Low
            val good = brief?.at(now)
            val head = good?.head(showUsed, now, text)
            val lost = brief?.missing(now, text).orEmpty()
            val title = head?.title ?: text.getString(if (brief == null) R.string.app_usage else SettingsR.string.settings_limits_none_title)
            val said = head?.line ?: if (brief == null) text.getString(R.string.app_usage_connect) else lost.firstOrNull() ?: text.getString(SettingsR.string.settings_limits_none)
            val headline = ruler.fit(title, headlineSize(size), width, height - 2 * Edge, 2)
            val lineHigh = ruler.line(LinePoints)

            val accounts = good?.accounts.orEmpty()
            val only = accounts.singleOrNull()
            // The headline has named a single account, so there are only its limits to tell.
            val all = if (low || accounts.isEmpty()) emptyList()
            else if (only != null) only.limits.mapIndexed { index, it -> LimitLine(it.name(text), it.note(now, index == 0, text), it) }
            else accounts.mapIndexed { index, one ->
                val old = text.getString(R.string.app_usage_as_of, readTime(one.readAt, now)).takeIf { good!!.readAt - one.readAt > ApartMs }
                LimitLine(one.name, listOfNotNull(one.note(now, index == 0, text), old).joinToString(NoteDot), one.tightest, one.limits.drop(1).map { LimitLine(it.name(text), "", it) })
            }
            val columns = if (size.width.value >= Broad && all.size > 1) 2 else 1

            // Old numbers are better than none, as long as they say how old they are.
            val stale = good != null && accounts.isNotEmpty() && now - good.readAt > StaleMs
            val footed = accounts.isNotEmpty() && (!low || stale)
            val footHigh = if (footed) ruler.line(FootPoints) + FootGap else 0f
            // Rows say what is left of each. Only that it ends early needs another line then.
            val early = head != null && accounts.first().tightest.let { it.left > 0 && (it.runsOut ?: 0) > now }
            val lineRows = if (low) 1 else ruler.lines(said, LinePoints, width).coerceAtMost(2)
            val linesHigh = LineGap + lineRows * lineHigh

            val roomy = height - 2 * Edge - headline.high - footHigh - RowsGap - if (low) 0f else waveLeast(height)
            fun rowHigh(detail: Detail) = ruler.line(NamePoints) + RowGap + (if (detail >= Detail.Bar) BarHigh + 3 else 0f) + if (detail >= Detail.Note) lineHigh else 0f
            fun high(rows: List<LimitLine>, detail: Detail) = if (rows.isEmpty()) 0f else rows.chunked(perColumn(rows.size, columns)).maxOf { part -> part.map { it.high(detail, ::rowHigh) }.sum() }
            // Better every account than one more sentence about the first.
            val tells = early && all.isNotEmpty() && high(all, Detail.Bar) <= roomy - linesHigh
            val room = if (tells) roomy - linesHigh else roomy
            val detail = Detail.entries.reversed().firstOrNull { high(all, it) <= room && (it != Detail.All || all.any { one -> one.others.isNotEmpty() }) } ?: Detail.Name
            val rows = if (high(all, detail) <= room) all else all.take((room / rowHigh(detail)).toInt().coerceAtLeast(0) * columns)
            val left = all.size - rows.size
            val asOf = { at: Long -> text.getString(R.string.app_usage_as_of, readTime(at, now)) }
            val tight = low && stale && height - 2 * Edge - headline.high - linesHigh < footHigh
            val shownLine = when {
                rows.isNotEmpty() -> said.takeIf { tells }
                // With room for a single line, one that is whole. Old numbers say that they are.
                tight -> asOf(accounts.minOf { it.readAt })
                low && accounts.isNotEmpty() -> ruler.first(listOf(said) + good!!.shorter(showUsed, text), LinePoints, width)
                low -> ruler.first(listOf(said), LinePoints, width)
                else -> said.ifEmpty { null }
            }?.takeIf { headline.high + linesHigh <= height - 2 * Edge }

            val used = headline.high + (if (rows.isEmpty()) 0f else RowsGap + high(rows, detail))
            val spare = height - 2 * Edge - used - (if (shownLine != null) linesHigh else 0f)
            // Only where the numbers have all the room they want.
            var free = room - high(rows, detail) - MissingGap
            val missing = if (rows.isEmpty() || left > 0) emptyList() else lost.map { it to ruler.lines(it, LinePoints, width) }.takeWhile { (_, lines) ->
                free -= lines * lineHigh + LineGap
                free >= 0 && lines <= 2
            }.take(MostMissing)
            val missingHigh = if (missing.isEmpty()) 0f else MissingGap + missing.sumOf { it.second } * lineHigh + missing.size * LineGap
            val keepsFoot = footed && spare >= footHigh && !tight
            // Where no row says that it is older than the others, the time is that of the oldest.
            val time = if (accounts.isEmpty()) 0 else if (detail >= Detail.Note && rows.isNotEmpty()) good!!.readAt else accounts.minOf { it.readAt }
            val foot = when {
                !keepsFoot -> null
                left > 0 && rows.isNotEmpty() -> ruler.first(listOf(text.getQuantityString(R.plurals.app_usage_as_of_more, left, left, readTime(time, now)), text.getQuantityString(R.plurals.app_and_more, left, left)), FootPoints, width) ?: asOf(time)
                else -> asOf(time)
            }

            val tall = used + (if (shownLine != null) linesHigh else 0f) + missingHigh + if (keepsFoot) footHigh else 0f
            fun aloud(row: LimitLine): List<String> = listOf((listOf(row.name, row.limit.said(showUsed, text)) + row.note.split(NoteDot).filter { it.isNotEmpty() }).reduce { a, b -> text.getString(SettingsR.string.usage_join, a, b) }) +
                if (detail == Detail.All) row.others.flatMap(::aloud) else emptyList()
            val spoken = readOut(listOf(title, said) + rows.flatMap(::aloud) + missing.map { it.first } + (foot ?: asOf(time).takeIf { footed }))
            // The wave measures here what is left of the limit the sentence is about: high while there is much, and calm as it ends.
            val energy = accounts.firstOrNull()?.let { it.tightest.left / 100f } ?: 0f
            return UsagePlan(FramePlan("vitacode://settings/usage", spoken, tall, WaveRoom.above(tall, size), energy, waits = false), headline, shownLine, lineRows, rows, columns, detail, missing, foot)
        }

        private fun LimitLine.high(detail: Detail, rowHigh: (Detail) -> Float): Float = rowHigh(if (detail == Detail.All) Detail.Note else detail) + if (detail == Detail.All) others.size * rowHigh(Detail.Bar) else 0f
    }
}

private const val NoteDot = "  ·  "
private const val NamePoints = 14f
private const val LinePoints = 12.5f
private const val FootPoints = 11f
private const val RowsGap = 2f
private const val RowGap = 11f
private const val LineGap = 3f
private const val FootGap = 9f
private const val MostMissing = 3

/** Between what is known and who is silent. */
private const val MissingGap = 7f

/** Numbers older than this always say from when they are, also where there is little room. */
internal const val StaleMs = 60 * 60_000L

/** An account read so much before the others says so itself. Computers are asked every five minutes while the app is open. */
private const val ApartMs = 15 * 60_000L

/** What is left of each subscription, in the words of the usage page. */
class UsageWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode = SizeMode.Responsive(PreviewSizes)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val feed = context.vita.widgets
        feed.seen(usage = true)
        feed.prepare()
        val first = feed.usage.first()
        for (size in runCatching { GlanceAppWidgetManager(context).getAppWidgetSizes(id) }.getOrDefault(emptyList())) {
            feed.stills.prepare(context, first.look, UsagePlan.of(context, first.brief, first.now, first.look.showUsed, size, Language.resources).frame, size)
        }
        provideContent {
            val shown by remember { feed.usage }.collectAsState(first)
            WidgetTheme(shown.look, feed.stills) { Usage(shown.brief, shown.now) }
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val feed = context.vita.widgets
        val look = WidgetLook.of(context, context.vita.graph.prefs)
        val now = System.currentTimeMillis()
        val example = Examples.usage(now)
        for (size in PreviewSizes) feed.stills.prepare(context, look, UsagePlan.of(context, example, now, look.showUsed, size, Language.resources).frame, size)
        provideContent { WidgetTheme(look, feed.stills) { Usage(example, now) } }
    }

    private companion object { val PreviewSizes = setOf(DpSize(180.dp, 110.dp), DpSize(320.dp, 240.dp)) }
}

/** What is known of the limits, the time by which it is judged, and how it looks. */
internal class UsageShown(val brief: UsageBrief?, val now: Long, val look: WidgetLook)

@Composable
internal fun Usage(brief: UsageBrief?, now: Long) {
    val plan = UsagePlan.of(LocalContext.current, brief, now, look.showUsed, LocalSize.current, Language.resources)
    val width = LocalSize.current.width.value - 2 * Edge
    val across = if (plan.columns == 1) width else (width - Between) / 2
    Frame(plan.frame) {
        Text(plan.headline.words, style = style(plan.headline.size, FontWeight.Medium), maxLines = plan.headline.lines)
        if (plan.line != null) Text(plan.line, GlanceModifier.padding(top = LineGap.dp), style(LinePoints, color = Muted), maxLines = plan.lineRows)
        if (plan.rows.isNotEmpty()) {
            Spacer(GlanceModifier.height(RowsGap.dp))
            InColumns(plan.rows, plan.columns) { row ->
                Column(GlanceModifier.fillMaxWidth()) {
                    LimitRow(row, if (plan.detail == Detail.All) Detail.Note else plan.detail, across, now)
                    if (plan.detail == Detail.All) row.others.forEach { LimitRow(it, Detail.Bar, across, now, below = true) }
                }
            }
        }
        if (plan.missing.isNotEmpty()) Spacer(GlanceModifier.height(MissingGap.dp))
        plan.missing.forEach { (words, lines) -> Text(words, GlanceModifier.padding(top = LineGap.dp), style(LinePoints, color = Muted), maxLines = lines) }
        if (plan.foot != null) Text(plan.foot, GlanceModifier.padding(top = FootGap.dp), style(FootPoints, color = Muted), maxLines = 1)
    }
}

/** A name and what is left, the same as a bar, and what becomes of it. Amber says that somebody has to think of it. One [below] another belongs to the same account. */
@Composable
private fun LimitRow(row: LimitLine, detail: Detail, width: Float, now: Long, below: Boolean = false) {
    val limit = row.limit
    val tight = limit.tight(now)
    val used = look.showUsed
    val ink: (WidgetLook.Side) -> androidx.compose.ui.graphics.Color = { if (tight) it.colors.amber else it.colors.ink }
    Column(GlanceModifier.fillMaxWidth().padding(top = RowGap.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(row.name, GlanceModifier.defaultWeight(), if (below) style(NamePoints, color = Muted) else style(NamePoints, FontWeight.Medium), maxLines = 1)
            Text(limit.said(used, Language.resources), GlanceModifier.padding(start = 10.dp), style(NamePoints, FontWeight.Medium, ink), maxLines = 1)
        }
        if (detail >= Detail.Bar) {
            val dp = LocalContext.current.resources.displayMetrics.density
            fun turned(percent: Int) = if (used) 100 - percent else percent
            val bars = look.sides.map { side -> limitBar(turned(limit.left), limit.even(now)?.let(::turned), (width * dp).toInt(), dp, ink(side).toArgb(), side.colors.lifted.toArgb(), side.colors.muted.toArgb()) }
            Spacer(GlanceModifier.height(3.dp))
            Still(bars.first(), bars.last(), GlanceModifier.fillMaxWidth().height(BarHigh.dp))
        }
        if (detail >= Detail.Note) Text(row.note, style = style(LinePoints, color = Muted), maxLines = 1)
    }
}

class UsageWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = UsageWidget()

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        context.vita.widgets.seen(usage = false)
    }
}

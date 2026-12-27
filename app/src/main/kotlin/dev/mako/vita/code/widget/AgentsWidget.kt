package dev.mako.vita.code.widget

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import dev.mako.vita.code.R
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.ActivityRow
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.links.threadLink
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.vita
import dev.mako.vita.code.watch.stateIn
import dev.mako.vita.code.watch.stateOf
import java.util.Date
import dev.mako.vita.code.home.R as HomeR
import dev.mako.vita.code.settings.R as SettingsR
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** One agent, what it said last, and the tile of its project. */
internal class AgentLine(val row: ActivityRow, val says: String? = null, val sign: Sign? = null)

/** What the agents do, as far as anybody knows. */
internal sealed interface AgentsNow {
    /** There is no computer yet. */
    data object Nobody : AgentsNow

    /** No computer was heard lately. */
    data object Away : AgentsNow

    /** Nobody works. [last] are those that have, the latest first. */
    class Quiet(val last: List<AgentLine> = emptyList()) : AgentsNow

    /** Whoever needs the user comes first, then what failed. [card] has its words about all of them. */
    class Busy(val card: ActivityCard, lines: List<AgentLine>, last: List<AgentLine> = emptyList()) : AgentsNow {
        /** Those that were done before, for where there is still room. */
        val last = last.filter { one -> lines.none { it.row.environmentId == one.row.environmentId && it.row.threadId == one.row.threadId } }
        val lines = lines.sortedBy { it.row.phase.priority }
    }
}

/** What stands in the widget at one size. Worked out before it is put together, so that the wave can be drawn for it. */
internal class AgentsPlan(
    val frame: FramePlan, val headline: Headline, /** One line, where there are no rows. */ val sub: String?,
    val rows: List<AgentLine>, val columns: Int, /** Rows have a second line for what the agent does. */ val tall: Boolean, val high: Float, /** Those there was no room for. */ val left: Int,
    /** What the only agent there is said last, in so many lines. */ val says: Int, /** Below all who work, what was done before. */ val last: List<AgentLine>,
) {
    companion object {
        fun of(context: Context, now: AgentsNow, size: DpSize, text: Resources, low: Boolean = size.height.value < Low): AgentsPlan {
            val ruler = Ruler(context)
            val width = size.width.value - 2 * Edge
            val height = size.height.value
            val busy = now as? AgentsNow.Busy
            val one = busy?.lines?.singleOrNull()
            val words = when (now) {
                AgentsNow.Nobody -> text.getString(R.string.app_widget_connect)
                AgentsNow.Away -> text.getString(R.string.app_widget_away)
                is AgentsNow.Quiet -> text.getString(R.string.app_widget_quiet)
                is AgentsNow.Busy -> one?.row?.title ?: now.card.summary(text)
            }
            val lines = if (low || one != null) emptyList() else busy?.lines ?: (now as? AgentsNow.Quiet)?.last.orEmpty()
            // Of ours the longest that has room on one line, and none rather than half of one.
            val beside = if (one?.row?.since != null && !one.row.phase.needsUser) ClockRoom else 0f
            val sub = when (now) {
                AgentsNow.Nobody -> text.getString(R.string.app_widget_connect_about).takeIf { !low || ruler.lines(it, SubPoints, width) == 1 }
                AgentsNow.Away -> text.getString(R.string.app_usage_connect)
                is AgentsNow.Quiet -> text.getString(if (lines.isEmpty()) R.string.app_widget_quiet_about else HomeR.string.home_board_finished)
                is AgentsNow.Busy -> if (one == null) now.lines.first().row.title else ruler.first(listOf(stateIn(one.row.phase, one.row.project, text), stateOf(one.row.phase, text)), SubPoints, width - beside) ?: "".takeIf { beside > 0 }
            }.takeIf { lines.isEmpty() || now is AgentsNow.Quiet }
            // A name may be cut. It keeps its size, so that it reads as a name.
            val headline = ruler.fit(words, headlineSize(size), width, height - 2 * Edge - if (sub == null) 0f else ruler.line(SubPoints), if (low || height < 240) 2 else 3, least = if (one != null) headlineSize(size) * 0.8f else 13f, whole = one == null)
            val subHigh = if (sub == null) 0f else ruler.line(SubPoints) * if (one == null && !low && ruler.lines(sub, SubPoints, width) > 1) 2 else 1
            val room = height - 2 * Edge - headline.high - RowsGap - waveLeast(height) - if (lines.isEmpty()) 0f else subHigh
            val flat = maxOf(48f, ruler.line(RowPoints) + 23)
            val tallRow = maxOf(48f, ruler.line(RowPoints) + ruler.line(LinePoints) + 21)
            val columns = if (size.width.value >= Broad && lines.size + (busy?.last?.size ?: 0) > 1) 2 else 1
            fun hold(high: Float, room: Float) = (room / high).toInt().coerceAtLeast(1) * columns
            val tall = lines.size <= hold(tallRow, room)
            val high = if (tall) tallRow else flat
            val shown = if (lines.size <= hold(high, room)) lines else lines.take(hold(high, room - ruler.line(LinePoints) - MoreGap))
            // Of what is over nobody counts how much more there was, and the headline does not count it either.
            val left = if (busy == null) 0 else lines.drop(shown.size).count { it.row.phase != Phase.Completed }
            val says = if (one?.says == null || low) 0 else ((room - subHigh - SaysGap + RowsGap) / ruler.line(SaysPoints)).toInt().coerceIn(0, MostSaid).coerceAtMost(ruler.lines(one.says, SaysPoints, width))
            val rowsHigh = subHigh + if (shown.isEmpty()) 0f else RowsGap + perColumn(shown.size, columns) * high
            val saysHigh = if (says > 0) SaysGap + says * ruler.line(SaysPoints) else 0f
            // Once everybody at work has all there is to say, what was done before has the room the wave does not need.
            val spare = height - 2 * Edge - headline.high - rowsHigh - saysHigh - LastGap - ruler.line(LinePoints) - size.width.value * WaveShare
            val last = if (busy == null || low || left > 0 || !tall || spare < tallRow) emptyList() else busy.last.take((spare / tallRow).toInt() * columns)
            val lastHigh = if (last.isEmpty()) 0f else LastGap + ruler.line(LinePoints) + perColumn(last.size, columns) * tallRow
            val tallWords = headline.high + rowsHigh + saysHigh + lastHigh + if (left > 0) ruler.line(LinePoints) + MoreGap else 0f
            // A first row is always tried, even without room for the wave. Fall back to the short widget if it clips.
            if (shown.isNotEmpty() && tallWords > height - 2 * Edge) return of(context, now, size, text, low = true)
            val link = if (now is AgentsNow.Nobody) "vitacode://connections" else "vitacode://home"
            val spoken = readOut(listOf(words, if (one != null) stateIn(one.row.phase, one.row.project, text) else sub, one?.says?.takeIf { says > 0 }, if (left > 0) text.getQuantityString(R.plurals.app_and_more, left, left) else null))
            return AgentsPlan(
                FramePlan(link, spoken, tallWords, WaveRoom.above(tallWords, size), waveEnergy(busy?.card?.active ?: 0), (busy?.card?.attention ?: 0) > 0),
                headline, sub, shown, columns, tall, if (lines.isEmpty()) tallRow else high, left, says, last,
            )
        }
    }
}

private const val RowsGap = 6f
private const val MoreGap = 4f
private const val SaysGap = 8f
private const val RowPoints = 14f
private const val LinePoints = 12f
private const val SubPoints = 13f
private const val SaysPoints = 14f
private const val MostSaid = 6

/** Above what was done before. */
private const val LastGap = 12f

/** So much of its width a wave wants as its height before there is more to read. */
private const val WaveShare = 0.45f

/** What a clock takes beside a line. */
private const val ClockRoom = 70f

/** Whatever stands behind a title needs a row at least this wide, or little would be left of the title. */
private const val WideRow = 248f

/** What every agent is doing. */
class AgentsWidget : GlanceAppWidget() {
    // Every size gets a layout of its own. With a few fixed ones a larger widget would only have a larger hole.
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode = SizeMode.Responsive(PreviewSizes)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val feed = context.vita.widgets
        feed.seen(agents = true)
        // Glance keeps a widget it has just drawn alive and does not ask here again, so what is shown has to be followed.
        // A process that has just started for the widget reads what it knew last within moments.
        val first = withTimeoutOrNull(3_000) { feed.agents.first { (now) -> now !is AgentsNow.Away } } ?: feed.agents.first()
        for (size in runCatching { GlanceAppWidgetManager(context).getAppWidgetSizes(id) }.getOrDefault(emptyList())) {
            feed.stills.prepare(context, first.second, AgentsPlan.of(context, first.first, size, Language.resources).frame, size)
        }
        provideContent {
            val (now, look) = remember { feed.agents }.collectAsState(first).value
            WidgetTheme(look, feed.stills) { Agents(now) }
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val feed = context.vita.widgets
        val look = WidgetLook.of(context, context.vita.graph.prefs)
        val example = Examples.agents(context, look, Language.resources)
        for (size in PreviewSizes) feed.stills.prepare(context, look, AgentsPlan.of(context, example, size, Language.resources).frame, size)
        provideContent { WidgetTheme(look, feed.stills) { Agents(example, runs = false) } }
    }

    private companion object { val PreviewSizes = setOf(DpSize(180.dp, 110.dp), DpSize(230.dp, 180.dp), DpSize(320.dp, 240.dp)) }
}

/** [runs] is whether the clocks go on, which they do not in an example. */
@Composable
internal fun Agents(now: AgentsNow, runs: Boolean = true) {
    val text = Language.resources
    val size = LocalSize.current
    val plan = AgentsPlan.of(LocalContext.current, now, size, text)
    val asks = plan.frame.waits
    Frame(plan.frame) {
        val first = (now as? AgentsNow.Busy)?.lines?.first()
        val one = (now as? AgentsNow.Busy)?.lines?.size == 1
        // With several agents the short widget puts the leading task below the summary.
        val task = if (first != null && plan.rows.isEmpty()) GlanceModifier.clickable(open(threadLink(first.row.environmentId, first.row.threadId))) else GlanceModifier
        Text(plan.headline.words, if (one) task else GlanceModifier, style = style(plan.headline.size, FontWeight.Medium, if (asks) Asks else { side -> side.colors.ink }), maxLines = plan.headline.lines)
        if (plan.sub != null) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Without a word beside it a clock stands where the words begin.
            if (plan.sub.isNotEmpty()) Text(plan.sub, (if (one) GlanceModifier else task).defaultWeight(), style(SubPoints, color = first?.row?.phase?.takeIf { one }?.tint ?: Muted), maxLines = if (size.height.value < Low || first != null) 1 else 2)
            if (first != null && first.row.phase.tint == null) End(first.row, wide = false, over = false, runs, SubPoints, gap = if (plan.sub.isEmpty()) 0f else 10f)
        }
        if (plan.says > 0) Text(first!!.says!!, GlanceModifier.padding(top = SaysGap.dp), style(SaysPoints), maxLines = plan.says)
        val across = if (plan.columns == 1) size.width.value - 2 * Edge else (size.width.value - 2 * Edge - Between) / 2
        if (plan.rows.isNotEmpty()) {
            Spacer(GlanceModifier.height(RowsGap.dp))
            InColumns(plan.rows, plan.columns) { AgentRow(it, plan.tall, plan.high, across >= WideRow, now is AgentsNow.Quiet, runs) }
        }
        if (plan.last.isNotEmpty()) {
            Text(text.getString(HomeR.string.home_board_finished), GlanceModifier.padding(top = LastGap.dp), style(LinePoints, color = Muted), maxLines = 1)
            InColumns(plan.last, plan.columns) { AgentRow(it, tall = true, plan.high, across >= WideRow, over = true, runs) }
        }
        if (plan.left > 0) Text(text.getQuantityString(R.plurals.app_and_more, plan.left, plan.left), GlanceModifier.padding(top = MoreGap.dp), style(LinePoints, color = Muted), maxLines = 1)
    }
}

/** Color only where it means something: what waits for the user, and what failed. */
private val Phase.tint: ((WidgetLook.Side) -> androidx.compose.ui.graphics.Color)? get() = if (needsUser) Asks else if (this == Phase.Failed) Rose else null

@Composable
private fun AgentRow(line: AgentLine, tall: Boolean, high: Float, wide: Boolean, over: Boolean, runs: Boolean) {
    val row = line.row
    val text = Language.resources
    Row(GlanceModifier.fillMaxWidth().height(high.dp).clickable(open(threadLink(row.environmentId, row.threadId))), verticalAlignment = Alignment.CenterVertically) {
        if (line.sign != null) {
            Still(line.sign.day, line.sign.night, GlanceModifier.size(Sign.Size.dp))
            Spacer(GlanceModifier.width(10.dp))
        }
        Column(GlanceModifier.defaultWeight()) {
            Text(row.title, style = style(RowPoints, FontWeight.Medium), maxLines = 1)
            // Without room behind the title its state stands below it.
            val state = if (!wide) row.phase.tint?.let { stateOf(row.phase, text) } else null
            val second = state ?: line.says ?: row.project
            if (tall) Row(GlanceModifier.fillMaxWidth().padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(second, GlanceModifier.defaultWeight(), style(LinePoints, color = if (state != null) row.phase.tint!! else Muted), maxLines = 1)
                if (state == null && !wide) End(row, wide = false, over, runs)
            }
        }
        // Of a title alone in a narrow row nothing is taken but what a dot needs.
        if (wide || !tall && row.phase.tint != null) End(row, wide, over, runs)
    }
}

/** Behind a title: how long the agent has worked, or what it waits for, or how it ended. */
@Composable
private fun End(row: ActivityRow, wide: Boolean, over: Boolean, runs: Boolean, points: Float = LinePoints, gap: Float = 10f) {
    val text = Language.resources
    val tint = row.phase.tint
    val gap = GlanceModifier.padding(start = gap.dp)
    val since = row.since
    when {
        tint != null && wide -> Text(stateOf(row.phase, text), gap, style(points, FontWeight.Medium, tint), maxLines = 1)
        // The word would leave nothing of the title. The headline says it, and a dot says of whom.
        tint != null -> Box(gap.semantics { contentDescription = stateOf(row.phase, text) }) { Box(GlanceModifier.size(8.dp).cornerRadius(4.dp).background(tone(tint))) {} }
        // The time of the day stays true, and hours ago would not.
        over && since != null -> {
            val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(since))
            // The heading above the rows can't be touched, so nobody would hear what the time is of.
            Text(time, gap.semantics { contentDescription = text.getString(SettingsR.string.usage_join, stateOf(row.phase, text), time) }, style(points, color = Muted), maxLines = 1)
        }
        row.phase == Phase.Completed -> if (wide) Text(stateOf(row.phase, text), gap, style(points, color = Muted), maxLines = 1)
        since != null -> Box(gap) { Clock(since, runs, points) }
        wide -> Text(stateOf(row.phase, text), gap, style(points, color = Muted), maxLines = 1)
    }
}

class AgentsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = AgentsWidget()

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        context.vita.widgets.seen(agents = false)
    }
}

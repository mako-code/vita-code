package dev.mako.vita.code.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.HeadRoom
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.IconTile
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.SearchTools
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.placeHeadline
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.tour.tourAccess
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.protocol.SectionCount
import kotlinx.coroutines.delay

/** Where something is on the screen, read when it is needed and never during layout. */
internal class Place {
    var at: LayoutCoordinates? = null
}

internal fun Modifier.placed(place: Place) = onGloballyPositioned { place.at = it }

/**
 * The headline says what matters now, so opening the app already answers the question: which thread waits, or how
 * many wait and work, each a sentence on a line of its own. It counts all of them, also those a filter hides. It takes
 * a new height at once: only the list moves what is below, or two springs would pull the lines apart. While somebody
 * looks it gives no height back, or the list would go up and down with every agent that begins or ends.
 */
@Composable
internal fun Head(state: HomeState, parts: HomeParts) {
    val ui = parts.ui
    // The list of a computer that is there already, like one that was just added, is read in less time than the word.
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(state.loaded) { slow = false; if (!state.loaded) { delay(ReadsMs); slow = true } }
    val headline = state.trouble ?: when {
        !state.loaded -> if (slow) stringResource(R.string.home_headline_connecting) else ""
        state.needsYou + state.working == 0 -> stringResource(R.string.home_headline_quiet)
        state.waiting != null -> stringResource(R.string.home_headline_waits, shortName(state.waiting))
        else -> listOfNotNull(
            if (state.working > 0) pluralStringResource(R.plurals.home_headline_working, state.working, state.working) else null,
            if (state.needsYou > 0) pluralStringResource(R.plurals.home_headline_needs_you, state.needsYou, state.needsYou) else null,
        ).joinToString("\n")
    }
    val heights = remember { HashMap<String, Int>() }
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(HeadRoom))
        Row(Modifier.fillMaxWidth().padding(start = Margin, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(
                headline,
                Modifier.weight(1f).padding(end = 8.dp).placeHeadline().semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }.layout { measurable, constraints ->
                    val words = measurable.measure(constraints)
                    val before = ui.headline.takeIf { it.width == constraints.maxWidth } ?: IntSize.Zero
                    val high = if (ui.awake) maxOf(before.height, words.height) else words.height
                    ui.headline = IntSize(constraints.maxWidth, high)
                    layout(words.width, high) { words.place(0, 0) }
                },
                transitionSpec = {
                    val before = heights[initialState] ?: Int.MAX_VALUE
                    // A taller one comes down with the list, so its last line never lies on the lines below.
                    (slideInVertically(Springs.spatial()) { if (it > before) before - it else it / 2 } + Calmly.come)
                        .togetherWith(slideOutVertically(Springs.spatial()) { -it / 2 } + Calmly.leave)
                        .using(SizeTransform(clip = false) { _, _ -> snap() })
                },
                label = "headline",
            ) { shown -> Text(shown, Vita.type.headline, Modifier.onSizeChanged { heights[shown] = it.height }) }
            GalleryButton(parts)
        }
    }
}

@Composable
private fun GalleryButton(parts: HomeParts) {
    IconButton(Icons.Pictures, stringResource(CoreR.string.core_gallery), Modifier.tourAccess()) {
        parts.navigator.open(Route.Pictures())
    }
}

private val Calmly = Handover()

/** So long nothing is said while the threads are read. */
private const val ReadsMs = 700L

/** A title can be a whole question. In a headline its beginning is enough to know it by, cut between two words. */
internal fun shortName(title: String): String {
    val name = title.trim()
    if (name.length <= LongName) return name
    val cut = name.lastIndexOf(' ', LongName).takeIf { it > LongName / 2 } ?: LongName
    return name.take(cut).trimEnd(' ', ',', '.', ':', ';', '-') + "…"
}

private const val LongName = 36

/**
 * Short drops are not worth a word, so trouble waits a moment before it shows. Under a headline that tells of it already,
 * it comes with that. What was [kept] from the last time is there from the first picture on, as the threads are, and stays
 * until something else is worth a word.
 */
@Composable
internal fun WaitForNotice(ui: HomeUi, notice: LinkNotice?, kept: LinkNotice?, told: Boolean) {
    remember(ui, kept) { if (ui.notice == null) ui.notice = kept }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(ui, notice, told, owner) {
        val now = ui.notice
        val waits = !told && notice != null && (now == null || now.kind == LinkNotice.Kind.Limit && notice.kind != LinkNotice.Kind.Limit)
        if (!waits) ui.notice = notice
        // It may be over by the time the page hears of anything again, so the moment is counted from then.
        else owner.repeatOnLifecycle(Lifecycle.State.STARTED) { delay(800); ui.notice = notice }
    }
}

/** Takes its place at once and gives it back once it has faded, for the same reason as the headline. */
@Composable
internal fun Notice(shown: LinkNotice?, modifier: Modifier = Modifier, onOpen: (LinkNotice) -> Unit) {
    var last by remember { mutableStateOf(shown) }
    if (shown != null) last = shown
    // The space below stays without a notice, since it also parts the headline from the list.
    Box(modifier.fillMaxWidth().padding(start = Margin, end = Margin, bottom = 12.dp)) {
        AnimatedVisibility(shown != null, enter = fadeIn(Springs.settle()), exit = fadeOut(Springs.quick())) {
            val now = last ?: return@AnimatedVisibility
            val colors = Vita.colors
            val leads = now.kind != LinkNotice.Kind.Limit
            Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }.then(if (leads) Modifier.press(label = stringResource(R.string.home_open_computers)) { onOpen(now) } else Modifier).heightIn(min = 40.dp).padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val tint = if (now.kind == LinkNotice.Kind.NeedsYou) colors.teal else colors.muted
                Icon(if (now.kind == LinkNotice.Kind.Offline) HomeIcons.Offline else if (now.kind == LinkNotice.Kind.NeedsYou) Icons.Machine else if (now.kind == LinkNotice.Kind.Limit) Icons.Gauge else Icons.Refresh, size = 15.dp, color = tint)
                Text(now.text, Vita.type.small, Modifier.weight(1f, fill = false), color = tint)
            }
        }
    }
}

/** What the page is narrowed to, and the way back to everything. Whoever needs the user and is hidden is counted here. */
@Composable
internal fun Narrowed(state: HomeState, modifier: Modifier, onAll: () -> Unit, section: HomeItem.Label? = null, choice: GroupChoice? = null, toggle: () -> Unit = {}) {
    val reset = Modifier.touchRow(onClick = onAll)
    Row(modifier.fillMaxWidth().then(if (section == null) reset else Modifier), verticalAlignment = Alignment.CenterVertically) {
        val label = if (section == null) Modifier else Modifier.disclosure(section.open, choice, toggle)
        Column(
            Modifier.weight(1f).then(label).heightIn(min = 48.dp).padding(start = Margin, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            val text = if (state.status != null) state.within.orEmpty() else stringResource(R.string.home_only, state.within.orEmpty())
            if (section == null) Text(text, Vita.type.value, maxLines = 2)
            else SectionTitle(section.count, section.open, choice) { Text(text, Vita.type.value, it) }
            if (state.hidden > 0) Text(pluralStringResource(R.plurals.home_hidden_needs_you, state.hidden, state.hidden), Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.asks)
        }
        Box((if (section == null) Modifier else reset.widthIn(max = 164.dp)).heightIn(min = 48.dp).padding(start = 16.dp, end = Margin), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.home_show_all), Vita.type.label)
        }
    }
}

/** How near the row with the search is to the upper edge of the [list], where it stays. [at] is its place among the items. */
@Stable
internal class UpperEdge(private val list: LazyListState, private val at: () -> Int) {
    /** Once the headline is out of sight its Gallery button moves into the sticky search row. */
    val pastHeadline by derivedStateOf { list.firstVisibleItemIndex > 0 }

    /** The pixels between the two. Read while drawing. */
    fun room(): Float {
        val index = at()
        if (list.firstVisibleItemIndex > index) return 0f
        val shown = list.layoutInfo.visibleItemsInfo
        for (place in shown.indices) shown[place].let { if (it.index == index) return (it.offset - list.layoutInfo.viewportStartOffset).toFloat().coerceAtLeast(0f) }
        return Float.MAX_VALUE
    }

    /** How far the list has gone on below it, up to [full] pixels, from 0 to 1. */
    fun passed(full: Float): Float {
        val index = at()
        return if (list.firstVisibleItemIndex > index) 1f else if (list.firstVisibleItemIndex == index) (list.firstVisibleItemScrollOffset / full).coerceIn(0f, 1f) else 0f
    }
}

/**
 * The field for a search of all threads, and at its end what the page shows. Once the list is past them they stay at
 * the [edge], and the rows go out below them.
 */
@Composable
internal fun ListTools(page: HomePage, parts: HomeParts, edge: UpperEdge, modifier: Modifier = Modifier) {
    val state = page.state
    val ui = parts.ui
    val field = remember { Place() }
    val menus = LocalMenus.current
    val ground = Vita.colors.ground
    val within = state.within
    SearchTools(
        when {
            within != null -> stringResource(R.string.home_search_in, within)
            LocalDensity.current.fontScale > 1.3f -> stringResource(R.string.home_search_short)
            else -> stringResource(R.string.home_search)
        },
        stringResource(R.string.home_search_threads),
        stringResource(if (state.filtered) R.string.home_filter_on else R.string.home_filter), state.filtered,
        modifier.zIndex(2f).onSizeChanged { ui.toolsHeight = it.height }.drawWithCache {
            val soft = 12.dp.toPx()
            val fade = Brush.verticalGradient(listOf(ground, ground.copy(alpha = 0f)), size.height, size.height + soft)
            onDrawBehind {
                val passed = edge.passed(soft)
                if (passed <= 0f) return@onDrawBehind
                drawRect(ground)
                drawRect(fade, Offset(0f, size.height), Size(size.width, soft), alpha = passed)
            }
        }.padding(start = 12.dp, end = 12.dp, top = ToolsRoom, bottom = 4.dp),
        field = Modifier.placed(field), onSearch = { ui.search(field.at?.takeIf { it.isAttached }?.positionInRoot()?.y) },
        action = {
            AnimatedVisibility(edge.pastHeadline, enter = fadeIn(Springs.settle()), exit = fadeOut(Springs.quick())) {
                GalleryButton(parts)
            }
        },
    ) { menus.openFilter(state, page.selectable.size, parts, parts.store.graph.prefs.arranges, it, page.entries) }
}

/** Between the clock and the field of a search. */
internal val ToolsRoom = 8.dp

/** Names what follows. A [count] of more than one rolls when it changes. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier, count: Int = 0) = Row(
    modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }.padding(start = Margin, end = Margin, top = 22.dp, bottom = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Text(text, Vita.type.label, color = Vita.colors.muted)
    if (count > 1) Count(count, Vita.type.label)
}

@Composable
private fun Count(count: Int, style: TextStyle, modifier: Modifier = Modifier) =
    Figures(sayNumber(count), style.copy(fontFeatureSettings = "tnum"), modifier, color = Vita.colors.faint, align = Alignment.Start)

@Composable
internal fun openLabel(open: Boolean) = stringResource(if (open) R.string.home_collapse else R.string.home_expand)

internal data class GroupChoice(val chosen: Int, val size: Int) {
    val all get() = chosen == size

    companion object {
        fun of(keys: List<String>, selected: Set<String>) = if (keys.isEmpty()) null else GroupChoice(keys.count { it in selected }, keys.size)
    }
}

/** The row owns both keyboard focus and the spoken action. Its chevron has no hit area of its own. */
@Composable
private fun Modifier.disclosure(open: Boolean, choice: GroupChoice?, toggle: () -> Unit, hold: (() -> Unit)? = null): Modifier {
    if (choice != null) {
        val action = stringResource(if (choice.all) R.string.home_deselect_all else R.string.home_select_all)
        val count = pluralStringResource(R.plurals.home_selected, choice.chosen, choice.chosen)
        return fillMaxWidth().semantics(mergeDescendants = true) {
            heading()
            stateDescription = count
            toggleableState = when {
                choice.all -> ToggleableState.On
                choice.chosen > 0 -> ToggleableState.Indeterminate
                else -> ToggleableState.Off
            }
        }.touchRow(label = action, onClick = toggle)
    }
    val state = stringResource(if (open) R.string.home_expanded else R.string.home_collapsed)
    val action = openLabel(open)
    return fillMaxWidth().semantics(mergeDescendants = true) {
        heading()
        stateDescription = state
        if (open) collapse(action) { toggle(); true } else expand(action) { toggle(); true }
        if (!open) liveRegion = LiveRegionMode.Polite
    }.touchRow(label = action, onLongPress = hold, onClick = toggle)
}

@Composable
private fun Turn(open: Boolean, choice: GroupChoice?, section: Boolean = false) {
    if (choice != null) {
        SelectMark(choice.all, Modifier.padding(start = 4.dp), partial = choice.chosen > 0 && !choice.all)
        return
    }
    val closed = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
    val turn by animateFloatAsState(if (open) 0f else closed, Springs.bouncy(), label = "chevron")
    Icon(
        Icons.Chevron, Modifier.padding(start = 6.dp).graphicsLayer { rotationZ = turn },
        if (section) 20.dp else 16.dp, if (section) Vita.colors.muted else Vita.colors.faint,
    )
}

@Composable
private fun Waiting(count: Int) = Text(pluralStringResource(R.plurals.home_count_waiting, count, count), Vita.type.small, color = Vita.asks)

@Composable
private fun News(count: SectionCount) {
    if (count.waiting > 0) Waiting(count.waiting)
    if (count.failed > 0) Text(pluralStringResource(CoreR.plurals.core_thread_count_failed, count.failed, count.failed), Vita.type.small, color = Vita.colors.rose)
    if (count.unread > 0) Text(pluralStringResource(R.plurals.home_count_unread, count.unread, count.unread), Vita.type.small, color = Vita.colors.ink)
}

@Composable
internal fun SectionHead(text: String, count: SectionCount, open: Boolean, modifier: Modifier, choice: GroupChoice?, toggle: () -> Unit) {
    val row = modifier.disclosure(open, choice, toggle).heightIn(min = 48.dp).padding(horizontal = Margin, vertical = 10.dp)
    SectionTitle(count, open, choice, row) { Text(text, Vita.type.row, it) }
}

@Composable
private fun SectionCountBadge(total: Int) {
    val type = Vita.type.tiny.copy(fontFeatureSettings = "tnum")
    val side = with(LocalDensity.current) { (type.lineHeight.toDp() + 4.dp).coerceAtLeast(22.dp) }
    Box(
        Modifier.padding(start = 8.dp).sizeIn(minWidth = side, minHeight = side)
            .background(Vita.colors.lifted, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Figures(sayNumber(total), type, color = Vita.colors.muted)
    }
}

@Composable
private fun SectionTitle(count: SectionCount, open: Boolean, choice: GroupChoice?, modifier: Modifier = Modifier, title: @Composable (Modifier) -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        FlowRow(
            Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                title(Modifier.weight(1f, fill = false))
                if (count.total > 0) SectionCountBadge(count.total)
            }
            // Only one question opens at a time. Show how many others need an answer.
            if (!open) News(count) else if (count.waiting in 2..<count.total) Waiting(count.waiting)
        }
        Turn(open, choice, section = true)
    }
}

/** The picture somebody gave a group, or the sign for one. */
@Composable
internal fun GroupMark(row: HeadingRow, size: Dp, modifier: Modifier = Modifier) =
    if (row.group.icon?.let { it.emoji ?: it.text } != null) ProjectIcon(ProjectMark.of(row.group), modifier, size) else IconTile(HomeIcons.Group, size, modifier)

@Composable
internal fun GroupHead(row: HeadingRow, modifier: Modifier = Modifier, at: CardPlace? = null, choice: GroupChoice? = null, onToggle: () -> Unit = {}, onMenu: ((Origin) -> Unit)? = null) {
    val origin = rememberOrigin(corner = CardRound)
    val colors = Vita.colors
    Row(
        modifier.disclosure(row.open, choice, onToggle, onMenu?.let { open -> { open(origin) } }).menuOrigin(origin)
            .cardEnds(at).heightIn(min = 60.dp).padding(start = CardText, end = 19.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(TextInset)) { GroupMark(row, MarkSize, Modifier.menuPart(origin, OriginPart.Tile)) }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.group.name, Vita.type.row, Modifier.weight(1f, fill = false).menuPart(origin, OriginPart.Title, colors.ink), maxLines = 2)
                Figures(row.count, Vita.type.value, Modifier.padding(start = 8.dp), color = colors.faint, align = Alignment.Start)
                if (row.signal != null && row.news.quiet) SignalDot(row.signal, Modifier.padding(start = 8.dp))
                Turn(row.open, choice)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!row.open) News(row.news)
                if (row.pulls > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.PullRequest, size = 14.dp, color = colors.faint)
                    Text(sayNumber(row.pulls), Vita.type.value, color = colors.muted)
                }
                if (row.wake != null) Text(row.wake, Vita.type.value, color = colors.muted)
            }
        }
        if (choice == null && onMenu != null) IconButton(Icons.More, stringResource(R.string.home_group_actions, row.group.name), tint = colors.faint) { onMenu(origin) } else Box(Modifier.size(13.dp, 48.dp))
    }
}

@Composable
internal fun FolderHead(row: FolderRow, modifier: Modifier = Modifier, at: CardPlace? = null, choice: GroupChoice? = null, onHold: (() -> Unit)? = null, onToggle: () -> Unit, onNew: () -> Unit) {
    val colors = Vita.colors
    Row(
        modifier.disclosure(row.open, choice, onToggle, onHold).cardEnds(at).heightIn(min = 60.dp).padding(start = CardText, end = 19.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(TextInset)) { ProjectIcon(row.mark) }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, Vita.type.row, Modifier.weight(1f, fill = false), maxLines = 2)
                if (!row.open || choice != null) Count(row.count.total, Vita.type.value, Modifier.padding(start = 8.dp))
                if (row.signal != null && (row.open || row.count.quiet)) SignalDot(row.signal, Modifier.padding(start = 8.dp))
                Turn(row.open, choice)
            }
            if (!row.open && !row.count.quiet) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { News(row.count) }
        }
        if (choice == null && row.newIn != null) IconButton(Icons.Plus, stringResource(R.string.home_new_thread_in, row.title), tint = colors.muted, onClick = onNew)
    }
}

/** The line at the end of something that goes on. */
@Composable
internal fun MoreLine(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, at: CardPlace? = null, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().touchRow(enabled, onClick = onClick).cardEnds(at).heightIn(min = 48.dp).padding(start = CardText + TextInset, end = CardText),
    contentAlignment = Alignment.CenterStart,
) { Text(text, Vita.type.label, color = Vita.colors.muted) }

/** A task that is still on this phone. Why it was not sent can take a sentence. */
@Composable
internal fun UnsentView(row: UnsentRow, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    val place = listOf(row.project, row.machine).filter { it.isNotEmpty() }.joinToString(Between)
    Beat(
        modifier, tile = { IconTile(if (row.draft) Icons.Pencil else HomeIcons.Queue, MarkSize, Modifier.menuPart(OriginPart.Tile)) },
        aside = if (!row.draft) null else ({ Text(row.state, Vita.type.value, it.menuPart(OriginPart.Aside), color = colors.teal, maxLines = 1) }),
        line = if (place.isEmpty() && row.draft) null else ({
            Column {
                if (place.isNotEmpty()) Text(place, Vita.type.small, Modifier.menuPart(OriginPart.Detail), color = colors.muted, maxLines = 1)
                if (!row.draft) Text(row.state, Vita.type.small, color = colors.muted, maxLines = 2)
            }
        }),
    ) { Text(row.title, Vita.type.row, it.menuPart(OriginPart.Title, colors.ink), maxLines = if (LocalDensity.current.fontScale >= LargeText) 3 else 2) }
}

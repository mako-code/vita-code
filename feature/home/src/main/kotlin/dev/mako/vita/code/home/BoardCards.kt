package dev.mako.vita.code.home

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.motion.Solid
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.timePattern
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.ListCards
import dev.mako.vita.code.ui.LocalHomeSlots
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.clockFormat
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.code.ui.tour.LightShape
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourSpot
import dev.mako.vita.protocol.BoardRow
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.replyEnd
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How far the upper and the lower end of a row are the ends of a card, from 0 to 1. */
@Stable
private class Ends(val top: State<Float>, val bottom: State<Float>)

@Composable
private fun rememberEnds(place: CardPlace): Ends {
    val top = animateFloatAsState(if (place.first) 1f else 0f, Springs.quick(), label = "top")
    val bottom = animateFloatAsState(if (place.last) 1f else 0f, Springs.quick(), label = "bottom")
    return remember(top, bottom) { Ends(top, bottom) }
}

/** The room `cardEnds` gives. The row has its new height at once, and its words go there with the corners. */
private fun Modifier.roomAtEnds(ends: Ends, place: CardPlace): Modifier = layout { measurable, constraints ->
    val room = 4.dp.roundToPx()
    val both = (if (place.first) room else 0) + if (place.last) room else 0
    val row = measurable.measure(constraints.offset(vertical = -both))
    layout(row.width, row.height + both) { row.place(0, (room * ends.top.value).roundToInt()) }
}

/** What a card in flight is, and throws its shadow with. */
private val FlyingShape = CardShape(CardPlace(first = true, last = true))

/** A thread in the light of the tour, inside of its card and between the lines to the others. */
private val ThreadLight = LightShape(CardRound - 4.dp, sides = 16.dp, ends = 4.dp)

/** What a card holds below its thread. */
private enum class Inside { Nothing, Question, News }

/**
 * A thread on Home, in whatever section it stands. It stays the same card when it changes section, so
 * it can be followed: it says what is new, rises, goes to its place and joins the cards there. A pinned thread
 * stays put. The top card [reflects] the wave.
 */
@Composable
internal fun BoardCard(
    card: HomeCard, row: BoardRow, place: CardPlace, parts: HomeParts, flights: Flights, cards: ListCards,
    modifier: Modifier, folded: Boolean, reflects: Boolean, body: Modifier, onUnfold: () -> Unit,
) {
    val thread = card.row
    val left = flights.from[card.key]
    val section = left ?: row.section
    val lift = remember { Animatable(0f) }
    val away = left != null || lift.value > 0.01f
    val bounds = remember { Place() }
    val radius = with(LocalDensity.current) { CardRound.toPx() }
    LaunchedEffect(left) {
        if (left == null) return@LaunchedEffect lift.animateTo(0f, Springs.spatial()).let { }
        flights.places[card.key] = bounds
        launch { lift.animateTo(1f, Springs.quick()) }
        bounds.comesToRest()
        flights.land(card.key)
    }
    val ui = parts.ui
    fun rect() = bounds.at?.takeIf { it.isAttached }?.boundsInRoot()
    val selecting = ui.selected != null
    val chosen = ui.selected?.contains(card.key) == true
    val view = LocalView.current
    fun open() {
        if (ui.openSwipe != null) ui.openSwipe = null else parts.actions.open(thread, rect(), radius)
    }
    fun choose() {
        if (thread.launching) return
        Haptics.tick(view)
        ui.toggle(card.key)
    }
    val origin = rememberOrigin(corner = CardRound)
    val failed = card.entry.status == ThreadStatus.Failed || card.entry.status == ThreadStatus.Limited
    // Over, but still where it worked.
    val done = section == BoardSection.Now && card.entry.section == BoardSection.Finished && !failed
    val aside = @Composable { Aside(thread, done = done, fine = true) }
    fun menu() = parts.menus.open(thread, origin, aside)
    fun act(action: RowAction) = if (action == RowAction.Snooze) parts.menus.snooze(thread, origin, aside) else parts.actions.run(action, card.key)
    val openWord = stringResource(if (selecting) R.string.home_choose else if (folded) R.string.home_board_unfold else R.string.home_open)

    val inside = when {
        section == BoardSection.Now && row.asks && !folded -> Inside.Question
        // Work that stopped is unfinished until somebody settles it. A result is news only once.
        section == BoardSection.Finished && (thread.unread || failed) -> Inside.News
        else -> Inside.Nothing
    }
    val ends = rememberEnds(place)
    val colors = Vita.colors
    // Whoever has got an answer shows on the same card what comes of it.
    val asked = remember { booleanArrayOf(false) }
    if (row.asks) asked[0] = true
    SwipeRow(
        card.key, thread.swipe, ui, enabled = left == null && !selecting, onAction = { act(it) },
        modifier = modifier.zIndex(if (away) 1f else 0f)
            // On its way to another section it is round on all sides and lies above the others. It joins them where it lands.
            .cardPart(cards, card.key, if (bare()) CardText else CardText + TextInset, CardText, free = away, clear = reflects).then(body)
            .tourSpot(if (asked[0]) TourSpot.Answer else TourSpot.Thread, ThreadLight)
            .graphicsLayer {
                val up = lift.value.coerceIn(0f, 1.2f)
                scaleX = 1f + 0.016f * up
                scaleY = scaleX
                shadowElevation = 14.dp.toPx() * up
                shape = FlyingShape
            }.then(if (away) Modifier.drawBehind {
                val up = lift.value.coerceIn(0f, 1f)
                // Where it joins those who work it gives way to the light on their card.
                drawOutline(FlyingShape.createOutline(size, layoutDirection, this), lerp(colors.raised, colors.lifted, 0.4f * up), if (left == null && reflects) (up * 3f).coerceAtMost(1f) else 1f)
            } else Modifier),
    ) {
        CompositionLocalProvider(LocalOrigin provides origin) { Column(Modifier.placed(bounds).fillMaxWidth().menuOrigin(origin).roomAtEnds(ends, place)) {
            BoardBeat(
                card, if (left == null) row else row.copy(section = left), parts, failed, done, news = inside == Inside.News, selecting, chosen,
                Modifier.touchRow(label = openWord, onLongPress = if (selecting) null else ({ menu() })) { if (selecting) choose() else if (folded && ui.openSwipe == null) onUnfold() else open() }.semantics {
                    // Beside an error, or a computer that does not answer, only a color would say so. While threads are chosen its place is taken by whether this one is.
                    if (!selecting && failed && (thread.note != null || card.silentSince != null)) thread.status?.let { stateDescription = it.text }
                    if (selecting) selected = chosen
                    else customActions = buildList {
                        thread.swipe?.spoken?.forEach { add(CustomAccessibilityAction(say(it.label)) { act(it); true }) }
                        if (thread.pull != null) add(CustomAccessibilityAction(say(R.string.home_open_pull)) { parts.actions.openPull(thread); true })
                        add(CustomAccessibilityAction(say(R.string.home_more_actions)) { menu(); true })
                    }
                },
            )
            Changing(inside) { now -> Beside(selecting, { choose() }) {
                when (now) {
                    Inside.Nothing -> Spacer(Modifier.fillMaxWidth())
                    // It keeps 12 dp to each side by itself.
                    Inside.Question -> LocalHomeSlots.current.requestAnswer(thread.environmentId, thread.threadId, Modifier.fillMaxWidth().padding(start = CardText - 12.dp, end = CardText - 12.dp, bottom = 14.dp)) { open() }
                    Inside.News -> News(card, parts, onReply = { open() }, onDraft = { parts.actions.draftReply(card, rect(), radius) })
                }
            } }
        } }
    }
}

/** What a card holds stays where it is while threads are chosen, but a touch on it only chooses the card. */
@Composable
private fun Beside(selecting: Boolean, onChoose: () -> Unit, content: @Composable () -> Unit) = Box {
    val quiet by animateFloatAsState(if (selecting) 0.4f else 1f, Springs.settle(), label = "beside")
    Box((if (selecting) Modifier.clearAndSetSemantics { } else Modifier).graphicsLayer { alpha = quiet }) { Solid({ quiet == 1f }, content) }
    val choose by rememberUpdatedState(onChoose)
    if (selecting) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { choose() } })
}

/** The thread itself, with the one thing that matters about it in its section. */
@Composable
private fun BoardBeat(card: HomeCard, row: BoardRow, parts: HomeParts, failed: Boolean, done: Boolean, news: Boolean, selecting: Boolean, chosen: Boolean, modifier: Modifier) {
    val thread = card.row
    // Over, but still where it worked. Its last words stay until it goes.
    val now = row.section == BoardSection.Now
    val ends = now && row.leaves
    val doing = doing(thread, parts, ends)
    val asks = card.entry.asks
    val word = when {
        card.silentSince != null -> Word(silence(card.silentSince), after = thread.place())
        ends -> (doing?.now ?: thread.place())?.let { Word(it) }
        row.section == BoardSection.Finished && !failed -> (result(card, parts) ?: thread.place())?.let { Word(it) }
        else -> thread.word(doing?.now)
    }
    ThreadBeat(
        thread, word, modifier,
        // A live update or a newly loaded recap must not move every card below it.
        lines = when {
            failed && news -> 3
            now && asks -> 2
            else -> 1
        },
        changes = true, selecting = selecting, selected = chosen,
        done = done, fine = true,
        // What is known of its list stays while its computer is away. One step alone measures nothing.
        steps = (doing?.plan ?: parts.store.facts.progress[card.key, card.runId]?.plan)?.takeIf { now && !asks && it.total > 1 },
        facts = when {
            news -> ({ })
            now && !asks -> ({ Helpers(thread) })
            else -> null
        },
    )
}

/** What came of the last turn, in the fewest words there are for it. */
@Composable
private fun result(card: HomeCard, parts: HomeParts): String? {
    val smart = parts.store.graph.smart
    val awake = parts.ui.awake
    val thread = remember(card.key) { ThreadKey(card.row.environmentId, card.row.threadId) }
    LaunchedEffect(thread, card.runId, awake) {
        if (!awake) return@LaunchedEffect
        // Not while the card is still on its way here.
        delay(600)
        smart.wantRecap(thread)
    }
    val last = if (card.row.said == null) smart.reply(thread) else null
    return smart.recap(thread) ?: card.row.said ?: remember(last) { last?.let(::replyEnd)?.ifEmpty { null } }
}

/** How many others help the agent. */
@Composable
internal fun Helpers(row: ThreadRow) {
    if (row.subagents == 0) return
    val words = pluralStringResource(R.plurals.home_subagents, row.subagents, row.subagents)
    Row(Modifier.clearAndSetSemantics { contentDescription = words }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(HomeIcons.Agents, size = 16.dp, color = Vita.colors.muted, stroke = 1.7f)
        Figures(sayNumber(row.subagents), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = Vita.colors.muted)
    }
}

/** A computer that does not answer: since when, by the clock on the wall. Nothing counts up, since nobody knows what goes on there. */
@Composable
private fun silence(since: Long): String {
    val context = LocalContext.current
    val words = remember(since, context) { if (since == 0L) null else silentSince(context, since) }
    return if (words == null) stringResource(R.string.home_board_silent) else stringResource(R.string.home_board_silent_since, words)
}

internal fun silentSince(context: Context, since: Long): String {
    val at = Instant.ofEpochMilli(since).atZone(ZoneId.systemDefault())
    if (at.toLocalDate() == LocalDate.now()) return clockFormat(context)(at.toLocalTime())
    val locale = context.resources.configuration.locales[0]
    return at.format(DateTimeFormatter.ofPattern(timePattern("yyMdjmm", locale), locale))
}

/** What a turn left behind, and what the user may do with it. */
@Composable
private fun News(card: HomeCard, parts: HomeParts, onReply: () -> Unit, onDraft: () -> Unit) {
    val thread = card.row
    val facts = parts.store.facts
    if (parts.ui.awake) LaunchedEffect(card.key, card.runId) {
        delay(600)
        card.runId?.let { facts.wantChanges(thread.environmentId, thread.threadId, card.key, it) }
    }
    Column(Modifier.fillMaxWidth()) {
        // A pull request tells its own size.
        if (thread.pull != null) PullLine(thread.pull) { parts.actions.openPull(thread) }
        else facts.changed(card.key, card.runId)?.let { changed ->
            val counts = lineCounts(changed.additions, changed.deletions)
            FactRow(pluralStringResource(R.plurals.home_board_files, changed.count, changed.count), remember(counts) { AnnotatedString("") + counts })
        }
        val ready by parts.store.graph.smart.ready.collectAsStateWithLifecycle()
        val place = Modifier.padding(start = CardText, end = CardText, top = 4.dp, bottom = 12.dp)
        val answer = @Composable { modifier: Modifier ->
            if (ready) Button(stringResource(R.string.home_board_draft), modifier, Tone.Quiet) { onDraft() } else Button(stringResource(R.string.home_board_reply), modifier, Tone.Quiet) { onReply() }
        }
        if (thread.swipe?.actions.orEmpty().any { it == RowAction.Settle }) ButtonPair(place, back = { Button(stringResource(R.string.home_settle), it, Tone.Quiet) { parts.actions.settle(listOf(card.key)) } }, ahead = answer)
        else answer(place.fillMaxWidth())
    }
}

/** A pull request as a name and its value: what stands in its way or how it ended, and its size. */
@Composable
internal fun PullLine(pull: PullBadge, onOpen: () -> Unit) {
    val colors = Vita.colors
    if (pull.count > 1) return FactRow(stringResource(R.string.home_menu_pulls), AnnotatedString(sayNumber(pull.count)), onOpen)
    val snapshot = pull.link.snapshot
    val counts = lineCounts(snapshot?.additions ?: 0, snapshot?.deletions ?: 0)
    val (words, tint) = when {
        pull.state != "open" || snapshot == null -> pullState(pull.state) to colors.muted
        snapshot.mergeability == "conflicting" -> R.string.home_pull_conflicts to colors.rose
        snapshot.checksState == "failing" -> R.string.home_pull_failing to colors.rose
        snapshot.reviewDecision == "changes-requested" -> R.string.home_pull_changes to colors.rose
        snapshot.checksState == "pending" -> R.string.home_pull_running to colors.iris
        snapshot.reviewDecision == "approved" -> R.string.home_pull_approved to colors.mint
        snapshot.checksState == "passing" -> R.string.home_pull_passed to colors.mint
        else -> R.string.home_pull_open to colors.muted
    }
    val state = stringResource(words)
    FactRow(stringResource(R.string.home_menu_pull, pull.link.number), buildAnnotatedString {
        withStyle(SpanStyle(tint)) { append(state) }
        if (counts.isNotEmpty()) append("  ")
        append(counts)
    }, onOpen)
}

@Composable
private fun lineCounts(added: Int, removed: Int): AnnotatedString {
    val colors = Vita.colors
    return remember(added, removed, colors) {
        buildAnnotatedString {
            if (added > 0) withStyle(SpanStyle(colors.mint)) { append("+${sayNumber(added)}") }
            if (added > 0 && removed > 0) append(" ")
            if (removed > 0) withStyle(SpanStyle(colors.rose)) { append("−${sayNumber(removed)}") }
        }
    }
}

/** A name and its value under a thread, on the lines the thread's own words stand on. The value goes below the name when there is no room beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactRow(name: String, value: AnnotatedString, onClick: (() -> Unit)? = null) = Box(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.touchRow(onClick = onClick) else Modifier).heightIn(min = 48.dp).padding(start = if (bare()) CardText else CardText + TextInset, end = CardText, top = 4.dp, bottom = 4.dp),
    contentAlignment = Alignment.CenterStart,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Text(name, Vita.type.value, Modifier.padding(end = 16.dp), maxLines = 2)
        BasicText(value, style = Vita.type.value.copy(color = Vita.colors.muted))
    }
}

/** What to do on a page that has nothing to show, on the lines the headline stands on. */
@Composable
internal fun Begin(empty: EmptyHome, modifier: Modifier = Modifier, onAction: () -> Unit) = Column(modifier.fillMaxWidth().padding(start = Margin, end = Margin, top = 8.dp, bottom = 8.dp)) {
    if (empty.title.isNotEmpty()) Text(empty.title, Vita.type.title, Modifier.padding(top = 8.dp, bottom = 6.dp))
    Text(empty.message, Vita.type.body, color = Vita.colors.muted)
    if (empty.action != null) Button(stringResource(empty.action.words), Modifier.fillMaxWidth().padding(top = 24.dp)) { onAction() }
}

/** When no thread is open: the one to go on with, and the projects to start in. */
@Composable
internal fun NextCard(state: HomeState, parts: HomeParts, modifier: Modifier = Modifier) {
    val offers = buildList<Offer> {
        state.next?.let { card -> add(Offer(card.row.title, stringResource(R.string.home_board_continue), card.row.mark) { parts.actions.open(card.row, null, 0f) }) }
        state.places.forEach { place -> add(Offer(place.title, stringResource(R.string.home_board_start), place.mark) { parts.navigator.open(Route.NewThread(place.environmentId, place.projectId)) }) }
    }
    Column(modifier.fillMaxWidth()) {
        offers.forEachIndexed { index, offer ->
            val at = place(index, offers.size)
            Beat(
                Modifier.onCard(at).inCard(at).touchRow { offer.run() }.cardEnds(at), tile = { ProjectIcon(offer.mark) },
                line = { Text(offer.detail, Vita.type.small, color = Vita.colors.muted) },
            ) { Text(offer.title, Vita.type.row, it, maxLines = 2) }
        }
    }
}

private class Offer(val title: String, val detail: String, val mark: ProjectMark, val run: () -> Unit)

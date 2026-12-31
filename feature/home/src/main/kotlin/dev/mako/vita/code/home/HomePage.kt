package dev.mako.vita.code.home

import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.mako.vita.protocol.BoardRow
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.SectionCount
import dev.mako.vita.protocol.sectionCount
import dev.mako.vita.protocol.HomePacer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

/**
 * Home as it stands on the screen. What it says is true at once. Where things stand follows at a pace a person can
 * follow, and never near a hand, so [rows] and [items] can still be those of a moment ago.
 */
@Immutable
internal data class HomePage(val state: HomeState, val rows: List<BoardRow>, val cards: Map<String, HomeCard>, val items: List<HomeItem>) {
    /** One order for the lazy list, keyboard, selection and destinations. The pacer keeps even the closed cards. */
    val entries: List<HomeItem> by lazy(LazyThreadSafetyMode.NONE) {
        buildList {
            val pins = items.indexOfFirst { !it.isPinned }.let { if (it < 0) items.size else it }
            // With nothing else to show, the computer that is out of reach comes before what waits on this phone.
            if (state.empty?.leads == true) add(HomeItem.Empty)
            addAll(items.subList(0, pins))
            for (section in BoardSection.entries) {
                val own = rows.filter { it.section == section }
                if (own.isEmpty()) continue
                val key = "board:$section"
                val open = key !in state.sections.closed
                val title = sectionName(section, own)
                // A section immediately under its own filter shares that row and keeps its key for folding.
                add(HomeItem.Label(key, say(title), sectionCount(own) { it.entry.status }, open, sharesFilter = isEmpty() && title == state.status?.words))
                for (row in own) if (open || row.key == state.openThread) add(HomeItem.Board(row))
            }
            if (isNotEmpty()) add(HomeItem.Room)
            if (rows.isNotEmpty() || items.isNotEmpty() || state.filtered || state.places.isNotEmpty() || state.next != null || state.empty?.action == EmptyHome.Action.Thread) add(HomeItem.Search)
            if (items.getOrNull(pins)?.inCard == true) add(HomeItem.Gap)
            val shelves = items.indexOfFirst { it is HomeItem.Shelf }.let { if (it < 0) items.size else it }
            addAll(items.subList(pins, shelves))
            if (state.empty != null && !state.empty.leads) add(HomeItem.Empty)
            val offers = state.places.size + if (state.next == null) 0 else 1
            if (offers > 0) {
                val open = "next" !in state.sections.closed
                add(HomeItem.Label("next", say(R.string.home_board_next), SectionCount(offers), open))
                if (open) add(HomeItem.Next)
            }
            addAll(items.subList(shelves, items.size))
        }
    }

    val shown: List<BoardRow> by lazy(LazyThreadSafetyMode.NONE) { entries.mapNotNull { (it as? HomeItem.Board)?.row } }
    val threads: List<ThreadRow> by lazy(LazyThreadSafetyMode.NONE) {
        entries.mapNotNull { item ->
            when (item) {
                is HomeItem.Row -> item.row
                is HomeItem.Board -> cards[item.key]?.row
                else -> null
            }?.takeUnless { it.launching }
        }
    }
    val keys: List<String> by lazy(LazyThreadSafetyMode.NONE) { threads.map { it.key } }
    /** Board membership follows the cards actually on screen while the pacer holds a move. */
    val members: Map<String, List<String>> by lazy(LazyThreadSafetyMode.NONE) {
        state.members + rows.filter { cards[it.key]?.row?.launching == false }.groupBy({ "board:${it.section}" }, { it.key })
    }
    val selectable by lazy(LazyThreadSafetyMode.NONE) { buildSet { addAll(keys); members.values.forEach { addAll(it) } } }
    val order: List<String> by lazy(LazyThreadSafetyMode.NONE) { entries.map { it.key } }
    val separateFilter: Boolean get() = state.filtered && (entries.firstOrNull() as? HomeItem.Label)?.sharesFilter != true
    val begins: Int get() = if (separateFilter) 4 else 3
    fun placeOf(key: String) = order.indexOf(key).takeIf { it >= 0 }?.plus(begins)

    companion object {
        fun of(state: HomeState) = HomePage(state, state.live.map { BoardRow(it, it.section) }, state.cards, state.items)
    }
}

/** While nobody looks the page stays as it was, and nothing on it is composed. The first look then finds all in its place. */
@Composable
internal fun pacedPage(states: State<HomeState>, list: LazyListState, flights: Flights, awake: Boolean, held: () -> Boolean): HomePage {
    val pacer = remember { HomePacer<HomeItem> { it.key } }
    var page by remember { mutableStateOf(HomePage.of(states.value)) }
    val busy by rememberUpdatedState(held)
    LaunchedEffect(awake) {
        if (!awake) return@LaunchedEffect
        pacer.forget()
        combine(snapshotFlow { states.value }, snapshotFlow { busy() }, ::Pair).collectLatest { (state, held) ->
            while (true) {
                // Match the main looper's delay clock. Clock adjustments must not move a card early or freeze it in place.
                val now = SystemClock.uptimeMillis()
                val step = pacer.step(state.live, state.items, state.turn, now, held, state.placed)
                val before = page
                // A card can stay for a hand that is near after its thread has left the board. It then says what it last said.
                val cards = if (step.cards.all { it.key in state.cards }) state.cards else step.cards.mapNotNull { row -> (state.cards[row.key] ?: before.cards[row.key])?.let { row.key to it } }.toMap()
                // The other way round, a row whose thread has begun to work says so where it stands.
                val items = if (step.items === state.items) step.items else step.items.map { item -> if (item is HomeItem.Row && !item.isPinned) state.cards[item.key]?.let { HomeItem.Row(it.row) } ?: item else item }
                // Another sentence can take another line and would push the list, so it waits until no hand is there.
                val next = HomePage(if (held) state.under(before.state) else state, step.cards, cards, items)
                stayInView(list, before, next)
                // In the same frame, so that a card is on its way before it stands anywhere else.
                if (next.rows != before.rows) flights.start(before.shown, next.shown)
                page = next
                delay(((step.nextAt ?: break) - now).coerceAtLeast(8))
            }
        }
    }
    return page
}

/** This state below the headline and the notice that [told] had. */
private fun HomeState.under(told: HomeState) = copy(loaded = told.loaded, needsYou = told.needsYou, waiting = told.waiting, working = told.working, notice = told.notice, trouble = told.trouble, pressure = told.pressure)

/**
 * A list keeps its first visible item in place, which would drag the view along with a row that goes somewhere else.
 * Another filter makes another page, which begins at its top.
 */
private fun stayInView(list: LazyListState, before: HomePage, after: HomePage) {
    if (before.state.machine != after.state.machine || before.state.project != after.state.project || before.state.status != after.state.status) return list.requestScrollToItem(0)
    if (list.firstVisibleItemIndex == 0 || before.rows == after.rows && before.items === after.items) return
    val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.key
    val was = before.order
    val at = was.indexOf(first)
    if (at < 0) return
    val places = HashMap<String, Int>()
    after.order.forEachIndexed { index, key -> places[key] = index }
    val here = places[first] ?: return
    val above = was.subList(0, at).asReversed().firstNotNullOfOrNull { places[it] }
    val below = was.subList(at + 1, was.size).firstNotNullOfOrNull { places[it] }
    if (above != null && above > here || below != null && below < here) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
}

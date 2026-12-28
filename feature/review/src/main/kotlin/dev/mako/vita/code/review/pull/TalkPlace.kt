package dev.mako.vita.code.review.pull

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import dev.mako.vita.code.review.ThingHead
import dev.mako.vita.protocol.review.ActivityEntry
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.Timeline
import kotlin.math.abs

internal const val TalkFiltersKey = "talk-filters"

/** What stands before the first entry: the title of the page, the name of the pull request and the filters. */
internal const val TalkHead = ThingHead + 2

/** Discussions nobody has settled, also those a filter hides, in the order of the list. */
internal fun unresolved(activity: PullActivity?, newestFirst: Boolean): List<ActivityEntry.Thread> =
    activity?.discussions.orEmpty().filter { !it.isResolved }.map { ActivityEntry.Thread(it) }.let { all -> if (newestFirst) all.sortedByDescending { it.at } else all.sortedBy { it.at } }

/** The one to go to: after the [last] that was gone to, or else the first below what is read, which is from [readAt]. After the end it begins anew. */
internal fun nextUnresolved(open: List<ActivityEntry.Thread>, last: String?, readAt: Long?, newestFirst: Boolean): ActivityEntry.Thread? {
    val at = open.indexOfFirst { it.key == last }
    if (at >= 0) return open[(at + 1) % open.size]
    return open.firstOrNull { readAt == null || if (newestFirst) it.at < readAt else it.at > readAt } ?: open.firstOrNull()
}

/** Where the entry [key] from the time [at] is now, or whatever was said closest to it when a filter took it away. */
internal fun placeIn(entries: List<ActivityEntry>, key: String, at: Long): Int? =
    entries.indexOfFirst { it.key == key }.takeIf { it >= 0 } ?: entries.indices.minByOrNull { abs(entries[it].at - at) }

/** Where somebody reads in the activity. It stays theirs when a filter changes, and also when it changes back. */
@Stable
internal class TalkPlace(private val list: LazyListState) {
    private class Held(val key: String, val at: Long, val offset: Int)
    private class Landed(val key: String, val offset: Int, val from: Held)

    private var held: Held? = null
    private var landed: Landed? = null

    /** The discussion on its way into view, and the last one that got there. */
    internal var goal by mutableStateOf<String?>(null)
    internal var last by mutableStateOf<String?>(null)
        private set

    /** The filters stay on top of the entries, which begin below them. */
    internal val under: Int get() = list.layoutInfo.visibleItemsInfo.find { it.key == TalkFiltersKey }?.size ?: 0

    private fun top(): LazyListItemInfo? {
        val filters = list.layoutInfo.visibleItemsInfo.find { it.key == TalkFiltersKey }
        val edge = filters?.let { it.offset + it.size } ?: 0
        return list.layoutInfo.visibleItemsInfo.filter { it.index >= TalkHead && it.offset + it.size > edge }.minByOrNull { it.index }
    }

    /** Remembers what is read, before the filter changes. Whoever is still at the head of the page stays there. */
    fun hold(timeline: Timeline?) {
        held = null
        if (list.firstVisibleItemIndex <= ThingHead) return
        val top = top() ?: return
        val entry = timeline?.entries?.getOrNull(top.index - TalkHead) ?: return
        // Nobody has moved since the last change, so the place from before it is still the one that counts.
        held = landed?.takeIf { it.key == entry.key && it.offset == top.offset }?.from ?: Held(entry.key, entry.at, top.offset)
    }

    internal suspend fun restore(timeline: Timeline?) {
        val from = held ?: return
        val entries = timeline?.entries ?: return
        // We need the measured offset just after the jump. Let Compose apply the
        // replacement rows before asking the list to measure synchronously.
        withFrameNanos { }
        if (held !== from) return
        held = null
        val at = placeIn(entries, from.key, from.at) ?: return
        list.scrollToItem(TalkHead + at, -(if (entries[at].key == from.key) from.offset else under))
        landed = top()?.let { top -> entries.getOrNull(top.index - TalkHead)?.let { Landed(it.key, top.offset, from) } }
    }

    fun next(talk: Talk) {
        val seen = list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
        val readAt = if (list.firstVisibleItemIndex <= ThingHead) null else top()?.let { talk.timeline?.entries?.getOrNull(it.index - TalkHead)?.at }
        val next = nextUnresolved(talk.open, last?.takeIf { it in seen }, readAt, talk.filter.newestFirst) ?: return
        goal = next.key
        if (talk.timeline?.entries?.none { it.key == next.key } == true) talk.reveal()
    }

    internal suspend fun arrive(timeline: Timeline?) {
        val key = goal ?: return
        val at = timeline?.entries?.indexOfFirst { it.key == key } ?: -1
        if (at < 0) return
        list.requestScrollToItem(TalkHead + at, -under)
        last = key
        goal = null
    }
}

@Composable
internal fun KeepTalkPlace(place: TalkPlace, talk: Talk) {
    LaunchedEffect(place, talk.timeline) { place.restore(talk.timeline) }
    LaunchedEffect(place, talk.timeline, place.goal) { place.arrive(talk.timeline) }
}

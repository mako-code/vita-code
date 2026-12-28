package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import dev.mako.vita.code.ui.motion.LocalCovered
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LiveActivityRowId
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop

/** Far past the end of any item. The list stops at its real end. */
private const val PastTheEnd = 10_000_000

/** How fast the page catches up with what came at its end. Higher is stiffer, in 1/s. */
private const val Pull = 17f

/** So few pixels above the end count as the end, and no button leads there. */
private const val Near = 24

/** More than this part of the page is not left empty below an answer whose question is out of sight. A line above the message box is less, a keyboard is more. */
private const val Empty = 0.25f

/** A way longer than so many screens is not gone all through. Only its last stretch is seen. */
private const val Far = 2

/** So far down a line comes that somebody jumps to, as a part of the page. */
private const val ShowAt = 0.2f

/** So far a list finds its first line again by itself when others come before it. It looks for a key among a hundred lines on either side. */
private const val Finds = 90

/** Lines whose place is before, after or beside whatever is there now: under the first message, at the running step or at the end. */
private val Movable = setOf("earlier", "setup", "merged", "handover", "again", LiveActivityRowId)

/** What the page goes to and stays at. A line is known by its key, because its number changes with everything that comes above it. */
private sealed interface Goal {
    /** The end of the conversation, whatever comes there. */
    data object End : Goal

    /** A line, [down] pixels below the top. One that does not [stay] is let go of as soon as it is there. */
    data class At(val line: String, val down: Int, val stays: Boolean, /** The part of the line above what is wanted of it. */ val share: Float = 0f) : Goal
}

/** What decides how high the same words are. */
internal data class PageShape(val width: Int, val density: Float, val font: Float)

/** A line on screen, [at] pixels below the top. With more than nothing of it above the top, [share] is that part of its height, which holds in another [shape] too. */
internal data class Spot(val line: String, val at: Int, val share: Float, val shape: PageShape?)

/** A turn fits only if its end is known and leaves space above the measured composer. */
internal fun turnFits(used: Int, space: Int, complete: Boolean, correction: Int?): Boolean? = when {
    correction == null -> null
    used >= space - correction -> false
    complete -> true
    else -> null
}

/**
 * Where the reader is. At the end new text is followed. After sending, the sent message rests at
 * the top and the answer grows into the empty space below it. Anywhere else nothing moves.
 */
@Stable
internal class FeedScroll(val list: LazyListState, /** The message on its way out of the message box. */ private val flying: () -> String? = { null }) {
    /** Null where somebody reads. */
    private var goal by mutableStateOf<Goal?>(Goal.End)
    val following: Boolean get() = goal == Goal.End

    /** The sent message that rests at the top. Once the answer fills the space below it, the end is followed from there. */
    var anchor by mutableStateOf<String?>(null)
        private set

    /** Whether [anchor] is kept at the top. Not once the reader has moved away from it. */
    val resting: Boolean get() = (goal as? Goal.At)?.stays == true

    /**
     * Empty space after the last line, in pixels, which lets [anchor] reach the top. It is more than
     * is needed, so that nothing moves when the keyboard closes or a line below goes away.
     */
    var room by mutableIntStateOf(0)
        private set

    /**
     * Whether the answer has filled the space below [anchor]. The end is followed then, but the room stays for as long as a
     * page that gets taller could bring the message down again. Without it the list would hang on its end and pull all down.
     */
    private var full = false

    /** Where [anchor] was at the last layout, also when it is out of sight, and how tall it is. Null when that can't be told. */
    private var above: Int? = null
    private var tall = 0

    /** What a lower page has pushed up, in pixels. It comes down again with a taller one. What the answer has pushed up stays. */
    private var lent = 0f

    /** Whether the page comes down as far as it can, because much of it would stay empty with the message out of sight. */
    private var returns = false

    /** The tallest the list has been. */
    private var tallest = 0

    /** Lines without the empty space, and where each of them is, both as the list has them now. */
    private var count = 0
    private var endGap = 0
    private var find: (String) -> Int? = { null }
    private var height = 0

    /** Measured with [height]. The estimate can be confirmed without changing the list's height. */
    var dockCorrection by mutableStateOf<Int?>(0)
        private set

    /** Whether the end is followed once the answer fills the screen. Not when it already did as the thread was opened. */
    private var fills = false

    /** The previous prompt was still at the top when this send began. */
    private var replacedPrompt = false

    /** The last message that flew here. */
    private var caught: String? = null

    /** Whether this class is scrolling, and whether the reader was. */
    private var own = false
    private var moved = false

    /** Says where the page opens, and is asked with every new state of the lines until it knows or somebody goes elsewhere. */
    private var opening by mutableStateOf<(() -> OpensAt)?>(null)

    /** Whether it is not known yet where the page opens. */
    val opens: Boolean get() = opening != null

    /** The page has opened somewhere and nobody has moved it since. */
    private var landed = false

    /** Whether the page moves to its goal in sight of the reader. One that just opened is there at once. */
    private var glides = false

    /** Whether the line that is the goal has been there. */
    private var shown = false

    /** A sent message that went into the queue of the computer. It comes to the top once its turn begins, if the end is still followed then. */
    private var waits: String? = null

    /** How fast the page moves, in pixels a second, and when that was. What interrupts a movement does not stop it. */
    private var speed = 0f
    private var spedAt = 0L
    private val late = Channel<Unit>(Channel.CONFLATED)

    // LazyListItemInfo can change underneath us. Keep the offsets from the last two layouts
    // without rebuilding pairs and lookup tables on every frame of a fling.
    private inner class Positions {
        val keys = ArrayList<String>(16)
        private var offsets = IntArray(16)

        fun read(info: LazyListLayoutInfo) {
            keys.clear()
            val items = info.visibleItemsInfo
            if (offsets.size < items.size) offsets = IntArray(items.size * 2)
            for (i in items.indices) {
                val item = items[i]
                if (item.index >= info.totalItemsCount - 1 || comesAndGoes(item.key)) continue
                offsets[keys.size] = item.offset
                keys.add(item.key.toString())
            }
        }

        operator fun get(i: Int): Int = offsets[i]

        /** The first line in this layout that is also visible in [other]. */
        fun movementTo(other: Positions): Int? {
            for (i in keys.indices) {
                val there = other.keys.indexOf(keys[i])
                if (there >= 0) return other[there] - offsets[i]
            }
            return null
        }
    }

    private var held = Positions()
    private var spare = Positions()

    /** Where the list ended then, and whether other lines have come since. */
    private var heldEnd = 0
    private var changed = false

    /** The messages on screen that the next one joins, and how much lower one that has just become such a one gets: by its last line, which is less than half of it. */
    private var joinedBefore = emptySet<String>()
    private var lowers = 0

    /** Where a line goes in the same picture in which a turn folds or unfolds. What it was held by can be gone then. */
    private class Landing(val line: String, val offset: Int, val turn: String, val open: Boolean)

    private var landing: Landing? = null

    private var shape: PageShape? = null

    /** The line at the top, and how much of it is to be above that once it is laid out in the new shape. */
    private class Reflow(val line: String, val share: Float) { var asked = 0 }

    private var reflow: Reflow? = null

    /** Called before the page is measured. In another width or text size a line has another height, so pixels no longer tell what was read in it. */
    fun onShape(next: PageShape) {
        val before = shape
        if (next == before) return
        shape = next
        if (before == null) return
        Snapshot.withoutReadObservation {
            // A second change can come before the first is laid out. The part is still the one that was read.
            if (goal != null || reflow != null) return
            val info = list.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull { it.index < info.totalItemsCount - 1 && it.offset + it.size > 0 } ?: return
            if (first.offset < 0) reflow = Reflow(first.key.toString(), -first.offset.toFloat() / first.size)
        }
    }

    /** Whether the line that was read is still on its way to where it was. Its new height is only known once it is laid out. */
    private fun reflows(): Boolean {
        val to = reflow ?: return false
        val index = find(to.line)
        if (goal != null || led || index == null) {
            reflow = null
            return false
        }
        val item = seen(to.line)
        if (item == null && to.asked++ < 3) {
            list.requestScrollToItem(index)
            return true
        }
        reflow = null
        if (item == null) return false
        val above = (item.size * to.share).toInt()
        if (above == -item.offset) return false
        list.requestScrollToItem(index, above)
        return true
    }

    /** Puts [line] at [offset] from the top as soon as the row [turn] is [open], or folded. */
    fun land(line: String, offset: Int, turn: String, open: Boolean) {
        landing = Landing(line, offset, turn, open)
    }

    /** How many pixels of the conversation lie below what is in sight. All of it that is not laid out counts as very much. */
    val beyond: Int by derivedStateOf {
        val last = list.layoutInfo.visibleItemsInfo.lastOrNull { it.index < list.layoutInfo.totalItemsCount - 1 }
        val end = list.layoutInfo.viewportEndOffset - list.layoutInfo.afterContentPadding
        if (last == null) 0 else if (last.index < list.layoutInfo.totalItemsCount - 2) Int.MAX_VALUE else last.offset + last.size - end
    }

    /** Whether there is something below to jump to. */
    val offersEnd: Boolean by derivedStateOf { !following && !resting && beyond > Near }

    /**
     * Whether somebody reads further up, given whether they [did]. The message box is low then, which leaves the
     * conversation more room and brings its end nearer. So that this never turns the answer around again, it takes
     * [much] more to begin than to end.
     */
    fun readsAbove(did: Boolean, much: Int): Boolean = offersEnd && (did || beyond > much)

    val input = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput && available.y > 0.5f) letGo()
            // A box in a row that scrolls is asked for here too, before it moves.
            return if (led) beyondRest(available) else Offset.Zero
        }
    }

    /** For the rows. What a box in one leaves over at its end would move the page. */
    val within = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = beyondRest(available)
    }

    /** What of a way down would lead into the empty space. */
    private fun beyondRest(available: Offset): Offset {
        val left = if (available.y < 0) untilRest() else null
        return if (left == null) Offset.Zero else Offset(0f, (available.y + left).coerceAtMost(0f))
    }

    fun letGo() {
        opening = null
        landed = false
        goal = null
    }

    /** From now on [where] says where the page opens. */
    fun opensAt(where: () -> OpensAt) { opening = where }

    /** Whether the message that rests here is still on its way. */
    val flies: Boolean get() = anchor != null && flying() == anchor

    /** Whether somebody scrolls, and not the page by itself. */
    val led: Boolean get() = list.isScrollInProgress && !own

    private fun aim(next: Goal, glide: Boolean) {
        opening = null
        landed = false
        goal = next
        glides = glide
        shown = false
        if (glide) late.trySend(Unit) else put(next)
    }

    private fun seen(line: String?): LazyListItemInfo? = if (line == null) null else list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == line }

    /** Ignore the parts of the list behind the header and the composer. */
    fun fullyVisible(line: String): Boolean {
        val item = seen(line) ?: return false
        val info = list.layoutInfo
        return item.size > 0 && item.offset >= 0 && item.offset + item.size <= info.viewportEndOffset - info.afterContentPadding
    }

    /** The empty space is an item too, after all lines. */
    private fun LazyListLayoutInfo.lastLine(): LazyListItemInfo? = visibleItemsInfo.lastOrNull { it.index < totalItemsCount - 1 }

    /** The box can cover the gap after a sent message. Moving the message twice just to show that gap looks like a jump. */
    private val LazyListLayoutInfo.space: Int get() {
        val end = viewportEndOffset - afterContentPadding
        val sent = anchor?.takeIf { resting } ?: return end
        val last = lastLine() ?: return end
        if (last.index != totalItemsCount - 2 || last.key != sent) return end
        return end + minOf(endGap, afterContentPadding)
    }

    /** How far the list can move up before [anchor] is at the top. Null when the answer reaches the end, or the anchor is far. */
    private fun untilRest(): Int? {
        if (full) return left(Goal.End)?.toInt()?.coerceAtLeast(0)
        val from = seen(anchor) ?: return null
        return from.offset.coerceAtLeast(0).takeIf { fits(from.offset) == true }
    }

    /** Whether everything from the anchor on fits on screen. Null when that can't be seen from here. */
    private fun fits(anchorOffset: Int, correction: Int? = 0): Boolean? {
        val info = list.layoutInfo
        val last = info.lastLine() ?: return null
        return turnFits(last.offset + last.size - anchorOffset, info.space, last.index == info.totalItemsCount - 2, correction)
    }

    /** Called with every new state of the lines, before they are measured. */
    fun onLines(lines: Int, index: (String) -> Int?, opens: (String) -> Boolean? = { null }, joined: (String) -> Boolean = { false }, gap: Int = 0, /** How high the last line of a message is, with the space around it. */ lastLine: Int = Int.MAX_VALUE) {
        count = lines
        endGap = gap
        find = index
        lowers = 0
        var joins: MutableSet<String>? = null
        for (item in list.layoutInfo.visibleItemsInfo) {
            val key = item.key.toString()
            if (!joined(key)) continue
            if (joins == null) joins = HashSet()
            joins.add(key)
            if (key !in joinedBefore) lowers = maxOf(lowers, minOf(item.size / 2, lastLine))
        }
        joinedBefore = joins.orEmpty()
        changed = true
        landing?.let { goal ->
            if (opens(goal.turn) != goal.open) return@let
            landing = null
            index(goal.line)?.let { return list.requestScrollToItem(it, -goal.offset) }
        }
        // Before it is measured for the first time. A page that opens low would else show its end first, with the message already out above it.
        flying()?.takeIf { it != caught && index(it) != null }?.let { line ->
            caught = line
            if (anchor != line) rest(line, animate = true)
        }
        when (val at = opening?.invoke()) {
            is OpensAt.Place -> {
                back(at.line, at.down)
                landed = true
                return
            }
            OpensAt.End -> opening = null
            OpensAt.Later, null -> Unit
        }
        // With the message, or with all that was in sight, goes what the page was held by.
        if (full && (index(anchor!!) == null || held.keys.none { index(it) != null })) {
            if (following) return lost()
            release()
        }
        val goal = goal
        // A finger keeps its hold on the page when the page is put somewhere. One that never left the end takes it along.
        val touched = led
        if (goal != null && (!glides || touched && following && !full)) return put(goal)
        if (resting && shown && index(anchor!!) == null) return lost()
        waits?.takeIf { index(it) != null }?.let { line ->
            waits = null
            if (following) rest(line, animate = true)
        }
        hold()
    }

    /**
     * Keeps what is in sight where it is while lines come and go above it. The list does that by the key of its first line.
     * That is not enough where this line goes, or stays first whatever comes after it, or where so much comes before it that
     * the list looks for it in vain and shows what has its number now. On the way to a line it is that one that counts.
     */
    private fun hold(/** So much further down than it was. */ by: Int = 0) {
        val seen = list.layoutInfo.run { visibleItemsInfo.filter { it.index < totalItemsCount - 1 } }
        // While the sent message is gone the empty space can be the first.
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex } ?: return
        val stay = seen.filter { !comesAndGoes(it.key) && find(it.key.toString()) != null }
        val aim = (goal as? Goal.At)?.let { to -> stay.find { it.key == to.line } }
        // Being put where it is already would end what the rows do by themselves, as when a turn folds.
        if (by == 0 && aim != null && aim.index == first.index && abs(find(aim.key.toString())!! - first.index) <= Finds) return
        // Work at the top can become part of an older group, so a line further down is held.
        var held = aim ?: stay.minByOrNull { abs(it.offset - height / 3) } ?: return
        var offset = held.offset + by
        // On its last stretch it is held by itself: what stands above it can get lower, and would pull it past its place. What is known to go
        // above it brings it nearer there too, or all above it would come down by as much.
        val close = aim != null && aim.offset < height / 8
        // The same lines as before can have become taller, as when the agent goes on writing above it. Only the line itself tells how far it is then.
        // Not when a message among them has just been joined by the next one: that gets lower, and all above it would come down.
        var same = false
        if (aim != null) {
            // Nothing comes down on the way: where more stands above the line than before, that moves up, and where there is less the line itself comes nearer.
            val above = stay.first()
            val span = find(above.key.toString())!!..find(aim.key.toString())!!
            val (left, gone) = seen.filter { it.index in above.index + 1 until aim.index }.partition { (find(it.key.toString()) ?: -1) in span }
            val came = span.last - span.first - 1 - left.size
            // It can be the first that stays itself. Then nothing came in between, not even less than nothing.
            same = !close && came <= 0 && gone.isEmpty() && lowers == 0
            if (close) {
                if (came <= 0) offset = (offset - gone.sumOf { it.size } - lowers).coerceAtLeast(minOf(offset, 0))
            } else if (!same && (came <= 0 || came < gone.size)) {
                // As if all of them were of one height. Some join and take the room of one.
                val less = if (gone.isEmpty()) 0 else gone.sumOf { it.size } * (gone.size - came) / gone.size
                val left = aim.offset - less
                // Joining consecutive messages also removes the first message's footer.
                // If both changes would take the target past the top, pin it there.
                // Keeping even part of the footer would bring the first message back down.
                if (left < lowers) offset = 0 else { held = above; offset = above.offset }
            }
        }
        val at = find(held.key.toString()) ?: return
        val now = find(first.key.toString())
        // Work that folds at the end brings the end nearer. The rows glide there by themselves, unless the page is put somewhere.
        if (following && !full && now == null && by == 0 && count < list.layoutInfo.totalItemsCount - 1) return
        // What has to be the same distance after the first line as before, or the list would keep the wrong place.
        val next = if (aim != null) held else seen.firstOrNull { it.index >= first.index && !comesAndGoes(it.key) } ?: return
        if (!close && !same && offset == held.offset && now != null && abs(now - first.index) <= Finds && (next == first || find(next.key.toString()) == now + next.index - first.index)) return
        list.requestScrollToItem(at, -offset)
    }

    /** Whether a line can go or change its place without what stands beside it, so that nothing can be held by it. */
    private fun comesAndGoes(key: Any) = key.toString().let { it in Movable || it.startsWith("gap:") || it.startsWith("beside:") }

    /** Called when the space for the list changes, so that the end stays in view while the keyboard rises. */
    fun onHeight(next: Int, correction: Int? = 0) {
        dockCorrection = correction
        if (next == height) return
        val more = next - height
        height = next
        tallest = maxOf(tallest, next)
        if (anchor != null) room = maxOf(room, height * 2)
        if (anchor != null && (full || resting && fills && shown) && !flies && !led) return onHeightBelow(more)
        if (!following || count == 0 || room > 0 || led) return
        // What was at the end stays there, and what came after it glides in.
        if (glides) hold(by = more) else list.requestScrollToItem(count, PastTheEnd)
    }

    /**
     * The page got [more] taller below a message that has landed, or lower. A lower one takes the end along as far as it would
     * be covered, in the same picture, and a taller one gives back just that. What the answer itself has pushed up stays up.
     */
    private fun onHeightBelow(more: Int) {
        val covered = untilLast()?.toInt() ?: return
        val from = seen(anchor)?.offset
        if (from != null && from > 0) return
        val up = if (more < 0) minOf(-more, covered - more).coerceAtLeast(0) else -(more - covered).coerceIn(0, minOf(more, comesDown().toInt()))
        if (up == 0) return
        lent = (lent + up).coerceAtLeast(0f)
        if (up > 0) fill()
        hold(by = -up)
    }

    /** So far the page may come down: never so far that the message is below its place. */
    private fun comesDown(): Float {
        val at = seen(anchor)?.offset ?: held.keys.indices.firstNotNullOfOrNull { i ->
            seen(held.keys[i])?.let { above?.plus(it.offset - held[i]) }
        }
        val far = if (at == null) PastTheEnd.toFloat() else -at.toFloat()
        return (if (returns) far else minOf(lent, far)).coerceAtLeast(0f)
    }

    /** From here on the end is followed, from exactly where it is. */
    private fun fill() {
        full = true
        goal = Goal.End
        glides = true
    }

    /** Whether the reader moved the page away from its end since the last layout. That lines came in or the page got lower is not their doing. */
    private fun strayed(now: Positions, end: Int): Boolean {
        if (changed || held.keys.isEmpty()) return false
        val down = held.movementTo(now) ?: return true
        return down > 1 && down > end - heldEnd + 1
    }

    /** Called after every layout, and when scrolling starts or ends. */
    fun onLaidOut() {
        if (reflows()) {
            changed = true
            return
        }
        val info = list.layoutInfo
        // What is left from there on can be less than a page. Then this is the end, and is followed.
        if (landed && goal == null && info.totalItemsCount > 0 && !list.canScrollForward) {
            landed = false
            goal = Goal.End
        }
        val now = spare
        now.read(info)
        // A finger says so by itself. A screen reader scrolls without one.
        if (following && !own && list.isScrollInProgress && strayed(now, info.viewportEndOffset)) goal = null
        track(now, info)
        spare = held
        held = now
        heldEnd = info.viewportEndOffset
        changed = false
        (goal as? Goal.At)?.let { if (seen(it.line) != null) shown = true }
        if (list.isScrollInProgress) {
            if (!own) moved = true
            return
        }
        val from = seen(anchor)
        if (moved) {
            // The reader stopped here. Who only touched the page, or pushed on toward its end, still follows it.
            moved = false
            val sent = anchor
            val below = if (from != null) from.offset <= 0 else sent != null && (info.visibleItemsInfo.firstOrNull()?.index ?: 0) > (find(sent) ?: Int.MAX_VALUE)
            goal = if (sent == null || full) Goal.End.takeIf { following || beyond <= Near } else if (below) Goal.At(sent, 0, stays = true) else null
        }
        if (full) {
            // Somebody who reads elsewhere needs no room at the end.
            if (goal == null && (untilLast() ?: 0f) >= 0f) release()
        } else if (anchor != null && info.viewportSize.height >= height) {
            val fit = from?.let { fits(it.offset) }
            // A reply that only fits while a tall draft is opening was already long on entry.
            if (!fills && fit == true) fills = fits(from.offset, dockCorrection) == true
            // One on its way to the top gets there first, however long it is. The keyboard still closes meanwhile, so what is too much now can have room then.
            if (fit == false && !(resting && (from.offset > 0 || flies))) {
                if (resting && fills) fill() else { release(); glides = false }
            }
        }
        val goal = goal ?: return
        if (awaits(goal)) {
            if (glides) late.trySend(Unit) else put(goal)
        } else if (goal is Goal.At) {
            if (seen(goal.line) != null) arrived(goal)
        } else if (info.totalItemsCount > 0) arrived(goal)
    }

    /** Keeps [above] up to date. Out of sight the message is as far from the lines that stay as it was. */
    private fun track(now: Positions, info: LazyListLayoutInfo) {
        val sent = seen(anchor)
        above = sent?.offset ?: above?.let { last -> now.movementTo(held)?.let { last - it } }
        if (sent != null) tall = sent.size
        if (full && !hasIn(sight = info.viewportStartOffset) && (untilLast() ?: 0f) < -height * Empty) returns = true
    }

    /** Whether some of the message is below the line [sight]. */
    private fun hasIn(sight: Int): Boolean = above?.let { it + tall > sight } == true

    /** Whether the page has a way to go, and can go it. */
    private fun awaits(goal: Goal): Boolean {
        if (goal == Goal.End && room == 0) return list.canScrollForward
        val left = left(goal) ?: return goal == Goal.End || find((goal as Goal.At).line) != null
        return left >= 1f && list.canScrollForward || left <= -1f && list.canScrollBackward
    }

    private fun arrived(at: Goal) {
        glides = true
        if (at == Goal.End) {
            returns = false
            // Once even a page somewhat taller than the tallest so far would not bring the message back into sight the list can hang on its end again.
            if (!full || (untilLast() ?: 0f) > -1f && !hasIn(sight = height - (tallest * (1 + Empty)).toInt())) release()
        } else if (!(at as Goal.At).stays && goal == at) goal = null
    }

    fun release() {
        anchor = null
        if (resting) goal = null
        full = false
        room = 0
    }

    /** A sent message has gone back into the composer or into the queue. If the answer
     * is still visible, let it settle instead of dropping the whole page in one frame.
     * With only the send spacer left, show the end immediately. */
    fun lost() {
        if (!resting && !(full && following)) return release()
        val canGlide = replacedPrompt && !full && list.layoutInfo.visibleItemsInfo.any { item ->
            item.offset < height && item.offset + item.size > 0 && find(item.key.toString()) != null
        }
        full = false
        waits = anchor.takeIf { find(it!!) == null }
        anchor = null
        aim(Goal.End, glide = canGlide)
    }

    /** How far the page still has to go, down when it is more than nothing. Null when that can't be told, or is too far to glide. */
    private fun left(goal: Goal): Float? = when (goal) {
        Goal.End -> if (full) untilFull() else untilEnd()
        is Goal.At -> seen(goal.line)?.let { (it.offset - goal.down + within(goal)).toFloat() } ?: find(goal.line)?.let { untilUnseen(it, goal.down) }
    }?.takeIf { abs(it) < height * Far }

    /** How much of a line taller than the page has to go above its place, so that what is wanted of it is in sight. */
    private fun within(goal: Goal.At): Int = ((seen(goal.line)?.size ?: 0) * goal.share - height * 0.5f).coerceAtLeast(0f).toInt()

    private fun untilEnd(): Float? = untilLast()?.let { if (room == 0) it.coerceAtLeast(0f) else it }

    /** How far the last line is from the lower edge, less than nothing when there is space below it. */
    private fun untilLast(): Float? {
        val info = list.layoutInfo
        val last = info.lastLine() ?: return null
        return last.offset + last.size - info.space + ahead(count - 1 - last.index, last)
    }

    /** To the end, but with the message never below its place, and back only as far as the page may come down again. */
    private fun untilFull(): Float? {
        val left = maxOf(untilLast() ?: return null, seen(anchor)?.offset?.toFloat() ?: Float.NEGATIVE_INFINITY)
        return if (left >= 0f) left else maxOf(left, -comesDown())
    }

    private fun untilUnseen(index: Int, down: Int): Float? {
        val info = list.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull() ?: return null
        val last = info.lastLine() ?: return null
        return if (index > last.index) last.offset + last.size - down + ahead(index - last.index - 1, last) else first.offset - down - ahead(first.index - index, first)
    }

    /** Lines that are not built yet count as tall as those on screen. */
    private fun ahead(lines: Int, like: LazyListItemInfo): Float = (lines.coerceAtLeast(0) * minOf(like.size, height / 8)).toFloat()

    /** Goes to [goal] at once. */
    private fun put(goal: Goal) {
        when (goal) {
            // The end is where the empty space begins. That goes once it is out of sight. How far it is, is only known once the last line is laid out.
            Goal.End -> if (full && list.layoutInfo.lastLine()?.index == count - 1 && left(goal) != null) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset + left(goal)!!.toInt()) else if (room > 0) list.requestScrollToItem(count, -list.layoutInfo.space) else list.requestScrollToItem(count, PastTheEnd)
            is Goal.At -> {
                list.requestScrollToItem(find(goal.line) ?: return, within(goal) - goal.down)
                // How far down in it to go can be told only once it is laid out, open and as tall as it is.
                if (!goal.stays && goal.share == 0f) arrived(goal)
            }
        }
    }

    /** Goes at once to where only the last stretch to [goal] is left. */
    private fun near(goal: Goal) {
        val info = list.layoutInfo
        val at = (if (goal is Goal.At) find(goal.line) else count - 1) ?: return
        // A restored list can show only the space reserved below a sent message.
        // Adding a third of a screen to a short exchange would land in that same space again.
        val last = info.lastLine() ?: return put(goal)
        if (at < 0 || goal == Goal.End && last.index >= at) return put(goal)
        // Far down in a line that is in sight already.
        if (goal is Goal.At && goal.share > 0f) seen(goal.line)?.let {
            val to = within(goal) - goal.down
            return list.requestScrollToItem(at, if (it.offset + to > 0) to - height / 3 else to + height / 3)
        }
        val above = at < (info.visibleItemsInfo.firstOrNull()?.index ?: 0)
        list.requestScrollToItem(at, if (above) height / 3 else -info.space)
    }

    /** Goes to where the page wants to be, for as long as it runs. A finger on the page takes over at any time. */
    suspend fun glide() {
        val still = (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        for (signal in late) {
            val goal = goal ?: continue
            if (!awaits(goal)) continue
            if (still) put(goal) else if (left(goal) == null) near(goal) else try {
                list.glideTo(goal)
            } catch (_: CancellationException) {
                // Something else scrolled. If it was not the reader, the next layout asks again.
                currentCoroutineContext().ensureActive()
            }
        }
    }

    /** One movement on a spring, however often its goal moves on meanwhile. */
    private suspend fun LazyListState.glideTo(to: Goal) = scroll {
        // Only one at a time is in here, so none can tell of another one that it is over.
        own = true
        try {
            var now = withFrameNanos { it }
            // One that was interrupted goes on in the next picture as if nothing had been. Else a page whose height changes would stand still.
            val goesOn = now - spedAt < 100_000_000L
            if (!goesOn) speed = 0f
            var before = if (goesOn) spedAt else now
            while (goal == to) {
                val left = left(to) ?: break
                // A row that goes above it can bring it to its goal at once. What speed is left then would only carry it past.
                if (left * speed >= 0f) speed = 0f
                if (abs(left) < 1f && abs(speed) < 30f) {
                    scrollBy(if (to == Goal.End && room == 0) left + 1f else left)
                    speed = 0f
                    break
                }
                if (now == before) {
                    now = withFrameNanos { it }
                    continue
                }
                val time = ((now - before) / 1e9f).coerceIn(0f, 0.034f)
                before = now
                val push = speed + Pull * left
                val fade = exp(-Pull * time)
                var way = left - (left + push * time) * fade
                // A burst of steps may fold again immediately. Ease into following while the prompt is visible.
                if (full && to == Goal.End && hasIn(0)) way = minOf(way, 2f * height * time)
                speed = (speed - Pull * push * time) * fade
                // Its goal can come nearer than its speed was meant for. It ends there and does not turn back.
                if (left > 0f && way > left || left < 0f && way < left) { way = left; speed = 0f }
                spedAt = now
                if (way < 0f) lent = (lent + way).coerceAtLeast(0f)
                // It ends here.
                if (scrollBy(way) == 0f && way != 0f) break
            }
        } finally {
            own = false
        }
    }

    /** Lets the message [key] rest at the top, as soon as there is a line of it. */
    fun rest(key: String, animate: Boolean) {
        if (anchor != key) replacedPrompt = resting
        room = height * 2
        anchor = key
        full = false
        above = null
        lent = 0f
        returns = false
        waits = null
        fills = animate
        aim(Goal.At(key, 0, stays = true), animate)
    }

    fun toEnd() {
        val sent = anchor?.takeIf { find(it) != null && !full }
        if (sent == null && !full) release()
        aim(if (sent != null) Goal.At(sent, 0, stays = true) else Goal.End, glide = true)
    }

    /** A line on screen and where it is, or null at the end. */
    fun place(): Pair<String, Int>? = if (following) null else held.keys.firstOrNull()?.let { it to held[0] }

    /** The lines on screen and where they are, for somebody who comes back. None at the end, which a message that was just sent is as well. */
    fun places(): List<Pair<String, Int>> = if (following || resting) emptyList() else
        held.keys.mapIndexed { i, key -> key to held[i] }

    /** The same with what is needed to find them again in another width or text size. */
    fun spots(): List<Spot> {
        if (following || resting) return emptyList()
        val info = list.layoutInfo
        return info.visibleItemsInfo.filter { it.index < info.totalItemsCount - 1 && !comesAndGoes(it.key) }
            .map { Spot(it.key.toString(), it.offset, if (it.offset < 0 && it.size > 0) -it.offset.toFloat() / it.size else 0f, shape) }
    }

    fun back(spot: Spot) {
        val same = spot.at >= 0 || spot.shape == shape
        back(spot.line, if (same) spot.at else 0)
        reflow = if (same) null else Reflow(spot.line, spot.share)
    }

    /** The line somebody reads: the last one that begins where a jump would bring it, or above. [known] tells the place of a line that counts. */
    fun readingAt(known: (String) -> Int?): Int? {
        val edge = (height * ShowAt).toInt() + Near
        var reads: Int? = null
        for (item in list.layoutInfo.visibleItemsInfo) {
            val at = known(item.key.toString()) ?: continue
            if (reads == null || item.offset <= edge) reads = at
        }
        return reads
    }

    /** Goes back to where the reader was before the screen was made anew. */
    fun back(line: String, offset: Int) = aim(Goal.At(line, offset, stays = false), glide = false)

    /** Brings a line to a fifth of the way down. Of one that is taller than the page, what comes after a [share] of it. */
    fun show(line: String, share: Float = 0f) {
        release()
        aim(Goal.At(line, (height * ShowAt).toInt(), stays = false, share), glide = true)
    }

    /** Where a line is in the list. Not every line of the conversation is in it. */
    fun indexOf(line: String): Int? = find(line)

    /** The page is seen again. What came meanwhile is there at once, as it is in one that just opened. */
    fun seenAgain() { glides = false }
}

private data class FeedLayout(val info: LazyListLayoutInfo, val moving: Boolean, val resting: Boolean, val flying: Boolean, val correction: Int?)

/** Keeps [scroll] informed about the lines of the list and what became of them. */
@Composable
internal fun KeepPlace(scroll: FeedScroll, lines: Int, opens: (String) -> Boolean? = { null }, /** Whether a line is a message that the next one joins, and so without its last line. */ joined: (String) -> Boolean = { false }, indexOf: (String) -> Int?) {
    val gap = with(LocalDensity.current) { FeedEnd.roundToPx() }
    val lastLine = with(LocalDensity.current) { (SentEnd + SentGap).roundToPx() + Vita.type.small.lineHeight.roundToPx() }
    SideEffect { scroll.onLines(lines, indexOf, opens, joined, gap, lastLine) }
    LaunchedEffect(scroll) {
        snapshotFlow { FeedLayout(scroll.list.layoutInfo, scroll.list.isScrollInProgress, scroll.resting, scroll.flies, scroll.dockCorrection) }
            .collect { scroll.onLaidOut() }
    }
    LaunchedEffect(scroll) { scroll.glide() }
    val covered = LocalCovered.current
    LaunchedEffect(scroll, covered) { snapshotFlow(covered).drop(1).collect { if (!it) scroll.seenAgain() } }
    // One that never got a line, because it went into the queue at once.
    val lost = scroll.anchor?.let { indexOf(it) == null } == true
    LaunchedEffect(scroll, scroll.anchor, lost) {
        if (!lost) return@LaunchedEffect
        delay(1_000)
        scroll.lost()
    }
}

/** Tells [scroll] before the list is measured in another width or text size. */
internal fun Modifier.reflows(scroll: FeedScroll): Modifier = layout { measurable, constraints ->
    scroll.onShape(PageShape(constraints.maxWidth, density, fontScale))
    val placed = measurable.measure(constraints)
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** The empty space after the last line. */
internal fun LazyListScope.room(scroll: FeedScroll) = item(key = "room", contentType = "room") {
    Spacer(Modifier.height(with(LocalDensity.current) { scroll.room.toDp() }))
}

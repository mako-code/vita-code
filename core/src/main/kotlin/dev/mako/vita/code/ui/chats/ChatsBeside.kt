package dev.mako.vita.code.ui.chats

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.motion.Beside
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.protocol.threadKey
import kotlin.math.abs

/** Where somebody read in a chat they went on from. [line] is null at its end. */
class ReadUpTo(val line: Pair<String, Int>?)

/**
 * The chats that stand beside the one that is open, for a finger that pushes its header aside. Nobody changes place while somebody goes from one to the next, also not one that has finished meanwhile.
 */
@Stable
class ChatsBeside(private val pages: Beside<Route>) {
    var row by mutableStateOf<List<Route.Thread>>(emptyList())
        private set
    private var here by mutableStateOf<String?>(null)
    private var pushed: String? = null

    /** The one wave behind the clock, which stays where it is while the pages go. */
    val wave by lazy { WaveBody() }

    /** Where each of them was left, for when somebody comes back to it. */
    private val left = HashMap<String, ReadUpTo>()

    /** Keeps the [place] in a chat that somebody goes on from. What stays when all of them are closed is in [dev.mako.vita.code.data.ReadPlaces]. */
    fun keep(chat: String, place: Pair<String, Int>?) { if (row.any { it.key == chat }) left[chat] = ReadUpTo(place) }
    fun take(chat: String): ReadUpTo? = left.remove(chat)

    /** Told by the chat in front whenever something about it or the others changes. */
    fun learn(open: Route.Thread, live: List<LiveChat>) {
        val key = open.key
        if (key != here) {
            if (key != pushed) row = emptyList()
            here = key
            pushed = null
        }
        val known = (live.map { it.route } + row + open).associateBy { it.key }
        val next = chatRow(row.map { it.key }, key, live.map { it.key }).map { one -> if (one == key) row.find { it.key == key } ?: open else row.find { it.key == one }?.takeIf { it.title == known.getValue(one).title } ?: known.getValue(one) }
        if (next != row) row = next
    }

    /** No chat is open any more. The next one begins a row of its own. */
    fun leave() {
        row = emptyList()
        here = null
        pushed = null
        left.clear()
    }

    fun beside(side: Int): Route.Thread? = row.getOrNull((row.indexOfFirst { it.key == here }.takeIf { it >= 0 } ?: return null) + side)

    internal fun hold() = pages.hold()
    internal fun pull(share: Float, ahead: @Composable (Route.Thread) -> Unit): Boolean = pages.pull(share, ::beside) { ahead(it as Route.Thread) }
    /** Answers the chat this leads to, if it leads to another. */
    internal fun letGo(speed: Float, side: Int): Route.Thread? {
        val next = beside(side)
        return if (pages.letGo(speed)) next?.also { pushed = it.key } else null
    }

    /** Goes to the one on that side without a finger. */
    fun go(side: Int, ahead: @Composable (Route.Thread) -> Unit) {
        val next = beside(side) ?: return
        pushed = next.key
        pages.go(side, ::beside) { ahead(it as Route.Thread) }
    }
}

val Route.Thread.key: String get() = threadKey(environmentId, threadId)

/**
 * The order of the chats beside each other. It begins with the one that was opened, so that the next one is whoever has
 * waited longest for the user, and all of them lie on that side. From then on new ones only join at the end.
 */
internal fun chatRow(before: List<String>, here: String, live: List<String>): List<String> = (if (here in before) before else listOf(here)).let { row -> row + live.filter { it !in row } }

/** Null where a chat has its list beside it, and where nobody has chats beside each other. */
val LocalChatsBeside = staticCompositionLocalOf<ChatsBeside?> { null }

/** Milliseconds without a movement after which letting go is no throw any more. */
private const val Rested = 60L

/**
 * Pushed sideways, this takes the whole page along, and only this does. [ahead] is what of the next chat is there from the
 * first pixel. A finger that goes up or down first is not meant. Whoever was writing goes on writing in the next one.
 */
@Composable
fun Modifier.pushesChat(chats: ChatsBeside?, ahead: @Composable (Route.Thread) -> Unit): Modifier {
    if (chats == null) return this
    val view = LocalView.current
    val drafts = LocalGraph.current.drafts
    val keyboard = WindowInsets.ime
    val way = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    val shown by rememberUpdatedState(ahead)
    return pointerInput(chats, way) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val start = sideways(down) ?: return@awaitEachGesture
            // The page goes along with the finger, so its own places say nothing about how far that has gone.
            val speed = VelocityTracker()
            var gone = 0f
            var moved = start.uptimeMillis
            var turned = false
            fun pull(by: Float, at: Long) {
                gone += by
                moved = at
                speed.addPosition(at, Offset(gone, 0f))
                val would = chats.pull(gone * way / size.width) { shown(it) }
                if (would != turned) Haptics.tick(view)
                turned = would
            }
            val writes = keyboard.getBottom(this) > 0
            chats.hold()
            speed.addPosition(start.uptimeMillis, Offset.Zero)
            val whole = horizontalDrag(start.id) { change ->
                pull(change.positionChange().x, change.uptimeMillis)
                change.consume()
            }
            // A finger that stands still says nothing more, so only the time tells that it was no throw.
            val rested = (currentEvent.changes.firstOrNull { it.id == start.id }?.uptimeMillis ?: moved) - moved > Rested
            val thrown = if (whole && !rested) speed.calculateVelocity().x * way / size.width else 0f
            val next = chats.letGo(thrown, if (gone * way >= 0f) 1 else -1)
            if (next != null && writes) drafts.open(Drafts.thread(next.environmentId, next.threadId)).focusAsked++
        }
    }
}

/** The moment a finger has gone further sideways than it trembles, or null when it goes up or down, or is somebody else's. */
private suspend fun AwaitPointerEventScope.sideways(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val change = awaitPointerEvent().changes.find { it.id == down.id } ?: return null
        if (change.isConsumed || !change.pressed) return null
        val way = change.position - down.position
        if (abs(way.y) > viewConfiguration.touchSlop && abs(way.y) >= abs(way.x)) return null
        if (abs(way.x) > viewConfiguration.touchSlop) return change.also { it.consume() }
    }
}

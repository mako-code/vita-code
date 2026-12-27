package dev.mako.vita.code.thread

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.ReadLine
import dev.mako.vita.code.data.ReadPlace
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.answeredSince
import dev.mako.vita.protocol.play.unreadTurn

/** What the page is told each time it asks where it opens. */
internal sealed interface OpensAt {
    /** At this line, [down] pixels below the upper edge. */
    data class Place(val line: String, val down: Int) : OpensAt

    /** That can't be told yet. Until then the page is at its end. */
    data object Later : OpensAt
    data object End : OpensAt
}

/**
 * Where a chat opens: at an answer that came since somebody was here, else where they had read, else at its end. What they
 * had read of the turn that goes on, or of an older one, counts more than the rest of that same turn.
 */
internal class ReturnPlace(private val host: ThreadHost, private val kept: ReadPlace?, /** Whether a new answer is looked for. */ private val answers: Boolean = true, /** Whether chats open at the last message of the user, and not at an answer to it. */ private val atAsked: Boolean = false) {
    private val visited = host.shell?.let { it.lastVisitedAt ?: 0 }
    private var gone by mutableStateOf(false)

    /** Nobody asks any more. The turns that were opened for it stay as they are. */
    @Volatile private var settled: Set<String>? = null

    /** The turns that are open again, and whether each had been a row before. */
    val open: Map<String, Boolean> = kept?.takeIf { it.lines.isNotEmpty() }?.open.orEmpty()

    val reads: ReadPlace? get() = kept?.takeIf { it.lines.isNotEmpty() && !gone }

    private fun answered(turns: List<FeedTurn>): List<FeedTurn> {
        if (!answers || visited == null) return emptyList()
        val list = host.connection.shell.value
        // The saved list can be older than the conversation. The computer's own knows best what counts as unread.
        if (list.live && list.threads[host.threadId]?.copy(lastVisitedAt = visited)?.unreadTurn() == null) return emptyList()
        return turns.answeredSince(visited, kept?.run { turn.takeIf { over || lines.isNotEmpty() } })
    }

    /** The turns with an answer that nobody has seen. They never open folded. */
    fun unread(turns: List<FeedTurn>): Set<String> = settled ?: answered(turns).mapTo(HashSet()) { it.id }

    fun at(view: FeedView): OpensAt {
        val news = answered(view.turns)
        (if (news.isEmpty()) null else if (atAsked) view.lastSentKey else news.firstNotNullOfOrNull { view.beginningOf(it.answer!!) })?.let { return OpensAt.Place(it, 0) }
        reads?.let { place -> return place.lines.firstOrNull { view.indexOf(it.key) != null }?.let { OpensAt.Place(it.key, it.at) } ?: OpensAt.Later }
        return if (view.live) OpensAt.End else OpensAt.Later
    }

    /** Whether the place somebody had read to is still on its way, and nothing else is worth showing before it. */
    fun awaits(view: FeedView): Boolean = reads != null && at(view) == OpensAt.Later

    /** The page has opened. What is answered from now on is not new to whoever reads here. */
    fun settle(view: FeedView) {
        if (settled == null) settled = unread(view.turns)
    }

    /** What was read is nowhere to be found. */
    fun giveUp() { gone = true }
}

/** So many lines are kept of a place. The first ones can belong to steps that lie folded the next time. */
private const val KeptLines = 6

/** Where somebody is now, for the next time the chat opens. */
internal fun placeOf(view: FeedView, scroll: FeedScroll, open: Map<String, Boolean>): ReadPlace {
    val last = view.turns.lastOrNull()
    val end = ReadPlace(turn = last?.id, over = last?.over == true)
    val seen = scroll.places()
    val top = seen.firstNotNullOfOrNull { view.indexOf(it.first) } ?: return end
    // Words stay when the steps after them fold.
    val words = (top downTo 0).firstOrNull { view.lines[it].let { line -> line is Line.Block || line is Line.Sent || line is Line.Turn } }?.let { ReadLine(view.lines[it].key, 0) }
    val lines = seen.take(KeptLines).map { (key, at) -> ReadLine(key, at) }
    val line = view.lines[top]
    val entry = if (line is Line.Turn) line.turn.prompt?.id ?: line.turn.answer else keyOwner(line)
    return end.copy(lines = lines + listOfNotNull(words?.takeIf { one -> lines.none { it.key == one.key } }), entry = entry, run = view.turnOf(line)?.id, open = open)
}

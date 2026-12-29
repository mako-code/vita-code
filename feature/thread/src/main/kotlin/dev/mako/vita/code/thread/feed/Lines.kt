package dev.mako.vita.code.thread

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.MarkdownFolds
import dev.mako.vita.protocol.ArtifactTemplate
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.ExecutionNode
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedRun
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.FileQuote
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.MessageAttribution
import dev.mako.vita.protocol.ModelSwitch
import dev.mako.vita.protocol.TaskList
import dev.mako.vita.protocol.ThreadPlans
import dev.mako.vita.protocol.ToolCallVisibility
import kotlinx.serialization.json.JsonObject

/**
 * One lazily drawn piece of the conversation. Answers and opened work are cut into many lines, so
 * that nothing on screen is ever large and a growing answer only touches its last line.
 */
@Immutable
internal sealed interface Line {
    val key: String

    /** A block of an answer. [last] is the end of its text. */
    data class Block(
        override val key: String,
        val messageId: String,
        val block: MdBlock,
        val first: Boolean,
        val last: Boolean,
        /** The end of a text that is still arriving. */
        val live: Boolean,
        val sizes: Map<String, MediaSize>? = null,
        /** The opening words of a long answer, a little larger than the rest. */
        val lead: Boolean = false,
        /** An older answer, which shows what can be done with it once it is touched. */
        val offers: Boolean = false,
    ) : Line

    /** Pictures of an answer that follow each other without a word between them. */
    data class Pictures(override val key: String, val messageId: String, val blocks: List<MdBlock.Media>, val sizes: Map<String, MediaSize>? = null) : Line

    /** Files that came with an answer. */
    data class Files(override val key: String, val attachments: List<Attachment>) : Line

    /** One timestamp per message, after its last block or attachment. Buttons can appear in the same row. */
    data class ReplyFooter(
        override val key: String,
        val messageId: String,
        val itemId: String,
        val runId: String?,
        val at: Long,
        val buttons: Buttons = Buttons.None,
        val canFork: Boolean = false,
        val failed: Boolean = false,
        val results: TurnResults? = null,
    ) : Line {
        enum class Buttons { None, Copy, All }
    }

    /** A template the agent made, ready to be used. */
    data class Template(override val key: String, val messageId: String, val template: ArtifactTemplate) : Line

    /** The next message goes to another agent, named [to], which gets this conversation handed over. */
    data class Handover(override val key: String, val change: ModelSwitch) : Line

    /** A fork gave back what it knows, and the next message takes it along. */
    data class Merged(override val key: String) : Line

    data class PlanActions(override val key: String, val itemId: String, val at: Long, val streaming: Boolean) : Line
    data class Steps(override val key: String, val plan: TaskList, val live: Boolean) : Line

    /** Something the user, or something in the user's place, sent. */
    data class Sent(
        override val key: String,
        val message: FeedEntry.Message,
        val words: List<MdBlock>,
        val quotes: List<FileQuote>,
        val comments: List<JsonObject>,
        val attribution: MessageAttribution?,
        val taskId: String?,
        val guest: String?,
        val joinsPrevious: Boolean,
        val joinsNext: Boolean,
        val continuesSteer: Boolean,
        val pending: Pending? = null,
        /** This is the script of a workflow, shown as what it is about to do. */
        val opening: Boolean = false,
        /** The newest of the user's own, which shows that there is more to do with it. */
        val newest: Boolean = false,
    ) : Line

    /** One step of opened work. */
    data class Step(override val key: String, val activity: FeedActivity, val rail: StepRail = StepRail(), /** The newest step, which shows a little of what it does. */ val peeks: Boolean = false) : Line

    /** Consecutive successful inspections, or one check that passed several times. The original rows are kept when these are open. */
    data class Inspections(override val key: String, val label: String, val open: Boolean, val members: List<FeedActivity>, val rail: StepRail = StepRail(), /** How often the same check ran, or null for a look around. */ val times: Int? = null) : Line

    /** [count] agents that came back one after the other. While [open] a row for each follows. */
    data class Woken(override val key: String, val count: Int, val open: Boolean, val rail: StepRail = StepRail()) : Line

    /** Anything else, one row each. */
    data class Entry(override val key: String, val entry: FeedEntry, val reason: Pair<String, String>? = null, val rail: StepRail = StepRail(), val tally: WorkTally? = null, /** What woke the agent for this turn. */ val cause: String? = null, /** Whether the summary of its turn stands here, for there is no other place. */ val recap: Boolean = false) : Line

    /**
     * A finished turn: one row in a card with its neighbours, or once it was unfolded the quiet line before all of it.
     * Both have the same key, so what was touched stays where it is. [title] is there where the message is no words.
     */
    data class Turn(override val key: String, val turn: FeedTurn, val open: Boolean = false, val place: CardPlace = CardPlace(first = true, last = true), val title: String? = null, /** What it changed. */ val tally: WorkTally? = null) : Line

    /** The room before and after a card of folded turns. It is no part of a row, so none changes its height when its neighbours do. */
    data class Room(override val key: String) : Line

    /** The way to older rows, at the top or where some are missing. [seam] is null at the top. */
    data class Earlier(override val key: String, val seam: String?) : Line

    /** Stands in while a fold's work is on its way. */
    data class Waiting(override val key: String, val anchorId: String, val failed: Boolean) : Line

    /** The way to try again what went wrong in [run], which ended last. */
    data class Again(override val key: String, val run: String) : Line

    data class Setup(override val key: String) : Line
    data class Guest(override val key: String, val message: JsonObject) : Line
}

/** Where a message is that the thread does not know yet. */
@Immutable
internal data class Pending(val entryId: String, val createdAt: Long, val sending: Boolean, val waiting: Boolean) {
    companion object {
        fun of(entry: Outgoing, sending: Boolean, offline: Boolean) = Pending(entry.id, entry.createdAt, sending, offline)
    }
}

/** One immutable key index serves the next update and every scroll lookup for this snapshot. */
internal class IndexedLines(
    private val rows: List<Line> = emptyList(),
    val positions: Map<String, Int> = emptyMap(),
) : AbstractList<Line>(), RandomAccess {
    override val size: Int get() = rows.size
    override fun get(index: Int): Line = rows[index]
    operator fun get(key: String): Line? = positions[key]?.let(rows::get)

    fun sameOrder(lines: List<Line>): Boolean =
        size == lines.size && lines.indices.all { rows[it].key == lines[it].key }
}

@Immutable
internal data class FeedView(
    val lines: List<Line> = emptyList(),
    val loaded: Boolean = false,
    val live: Boolean = false,
    val working: Boolean = false,
    val latest: FeedRun? = null,
    val providerRoot: ExecutionNode? = null,
    val plans: ThreadPlans? = null,
    val earlierSteps: Boolean = false,
    val visibility: ToolCallVisibility = ToolCallVisibility.showAll,
    val hasFolds: Boolean = false,
    /** The newest message of the user, for opening there and for following a sent one. */
    val lastSentKey: String? = null,
    val streamingId: String? = null,
    val reply: IncomingReply? = null,
    /** What the agent does right now, in the words of its newest step. */
    val doing: String? = null,
    /** When the work that goes on now began, by the machine's clock. */
    val since: Long? = null,
    val waitsForUser: Boolean = false,
    /** The messages and finished answers by their ids, for saying how many came while the reader was elsewhere. */
    val arrived: List<String> = emptyList(),
    /** All turns there are, folded or not. */
    val turns: List<FeedTurn> = emptyList(),
    /** From when the page is seen again until the computer has told what was missed. What is new in it came while nobody saw it. */
    val late: Boolean = false,
    val messageChars: Long = 0,
) {
    // A code dump can have very few rows, and tool-heavy chats can have little text.
    // Charge for the larger signal, leaving space to jump back and forth even between two huge chats.
    val cacheSlots: Int get() = when {
        messageChars >= 512_000 || lines.size >= 2_000 -> 3
        messageChars >= 128_000 || lines.size >= 500 -> 2
        else -> 1
    }

    /** The searchable model keeps every slice. Only visible rows belong in the lazy list. */
    fun listed(): List<Line> {
        if (!hasFolds) return lines
        // An expanded answer still has folds. Keep the existing key index until a row actually disappears.
        var visible: ArrayList<Line>? = null
        lines.forEachIndexed { index, line ->
            if (line is Line.Block && !MarkdownFolds.listed(line.block)) {
                if (visible == null) visible = ArrayList<Line>(lines.size).apply {
                    for (i in 0 until index) add(lines[i])
                }
            } else visible?.add(line)
        }
        return visible ?: lines
    }

    val tasks: TaskList? get() = plans?.latest
    /** What belongs in Now. A previous plan stays accessible from its message and the title menu. */
    val currentSteps: TaskList? get() = when {
        working -> plans?.active
        earlierSteps -> null
        else -> tasks
    }
    val activeSteps: TaskList? get() = if (live && working) plans?.active else null

    private val places by lazy(LazyThreadSafetyMode.PUBLICATION) {
        (lines as? IndexedLines)?.positions ?: HashMap<String, Int>(lines.size * 2).also { map ->
            lines.forEachIndexed { index, line -> map[line.key] = index }
        }
    }

    fun indexOf(key: String): Int? = places[key]

    /** Null for an ordinary turn without a disclosure row. */
    fun turnRow(id: String): Line.Turn? = indexOf("turn:$id")?.let { lines[it] as? Line.Turn }

    fun ownerOf(key: String): String? = indexOf(key)?.let { keyOwner(lines[it]) }

    /** The first line of what the agent said in the message, or the plan, [id]. */
    fun beginningOf(id: String): String? = lines.firstOrNull { it is Line.Block && it.messageId == id || it is Line.Pictures && it.messageId == id || it is Line.Template && it.messageId == id }?.key

    /** Where the user's own words are, looked for once somebody reads further up. */
    val requests by lazy(LazyThreadSafetyMode.PUBLICATION) { lines.indices.filter { at -> lines[at].isAsked }.toIntArray() }

    /** What the user had asked that the line at [index] answers. Null for their own words, for a folded turn and for the beginning of an open one, which say it themselves. */
    fun askedBefore(index: Int): Line? = if (lines.getOrNull(index) is Line.Turn) null else requests.binarySearch(index).takeIf { it < 0 }?.let { requests.getOrNull(-it - 2) }?.let(lines::get)

    /** The turn that [line] belongs to. */
    fun turnOf(line: Line): FeedTurn? = when (line) {
        is Line.Turn -> line.turn
        is Line.Sent -> of(line.message.runId)
        is Line.Block -> with(line.messageId)
        is Line.Pictures -> with(line.messageId)
        is Line.Template -> with(line.messageId)
        is Line.Files -> with(line.key.removeSuffix(":files"))
        is Line.PlanActions -> with(line.itemId)
        is Line.Steps -> of(line.plan.runId)
        is Line.ReplyFooter -> of(line.runId)
        is Line.Step -> of(line.activity.runId)
        is Line.Inspections -> of(line.members.first().runId)
        // What followed a message into the running turn folds its work apart from the rest.
        is Line.Entry -> of(line.entry.runId?.substringBefore(":steer:"))
        else -> null
    }

    // Folding visits every row. Index only on demand and preserve the first match
    // when an overlapping history page includes a run twice.
    private val byRun by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildMap { for (turn in turns) for (run in turn.runs) putIfAbsent(run, turn) }
    }
    private val byMessage by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildMap { for (turn in turns) for (id in turn.messages) putIfAbsent(id, turn) }
    }

    private fun of(run: String?): FeedTurn? = if (run == null) null else byRun[run]
    private fun with(message: String): FeedTurn? = byMessage[message]

    /** The same with one row in place of each turn that [folds]. */
    fun folding(folds: Set<String>): FeedView {
        // The last visit normally has exactly these folded rows already. Look them
        // up in the saved index instead of walking and rebuilding every message.
        if (folds.all { id -> turnRow(id)?.open == false }) return this
        val done = HashSet<String>()
        val left = lines.mapNotNull { line ->
            val turn = turnOf(line)?.takeIf { it.id in folds } ?: return@mapNotNull line
            when {
                !done.add(turn.id) -> null
                line is Line.Turn && !line.open -> line // Keep the summary and change counts.
                else -> Line.Turn("turn:${turn.id}", turn)
            }
        }
        return copy(lines = placed(left.filter { it !is Line.Room }))
    }
}

/** Whether the user's own words stand here, whole or as the row of their turn. */
internal val Line.isAsked: Boolean get() = this is Line.Sent && attribution == null && guest == null || this is Line.Turn && !open && turn.byUser

/** Tells folded turns next to each other that they lie in one card, and gives each card its room. */
internal fun placed(lines: List<Line>): List<Line> {
    fun inCard(at: Int) = (lines.getOrNull(at) as? Line.Turn)?.open == false
    if (lines.indices.none(::inCard)) return lines
    val out = ArrayList<Line>(lines.size + 8)
    lines.forEachIndexed { at, line ->
        if (!inCard(at)) {
            out += line
            return@forEachIndexed
        }
        val place = CardPlace(first = !inCard(at - 1), last = !inCard(at + 1))
        if (place.first) out += Line.Room("beside:before:${line.key}")
        out += (line as Line.Turn).copy(place = place)
        if (place.last) out += Line.Room("beside:after:${line.key}")
    }
    return out
}

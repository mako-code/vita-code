package dev.mako.vita.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How long after its end a turn folds into one row. */
@Serializable
enum class FoldTurns(internal val after: Long?) {
    @SerialName("never") Never(null),

    /** As soon as another one follows it. */
    @SerialName("next") Next(0),
    @SerialName("hour") Hour(3_600_000),
    @SerialName("day") Day(24 * 3_600_000),
    @SerialName("week") Week(7 * 24 * 3_600_000),
}

/** An answer up to this length says it all by itself, so nobody has to sum it up. */
const val ShortReply = 280

/**
 * One turn of a conversation, from what began it to the last thing that came of it. Folded it is one row, which says
 * what was asked and what came of it. Its words are worked out when somebody sees them.
 */
class FeedTurn(
    /** Its own run, and with it those right after it that nobody asked for and that said nothing. */
    val runs: List<String>,
    /** The message that began it, whoever sent it. */
    val prompt: FeedEntry.Message?,
    /** What woke the agent where there is no message. */
    val woke: String?,
    /** The last thing that was said in it, as it was written. */
    val reply: String?,
    val outcome: Outcome,
    val endedAt: Long,
    val endOrdinal: Long?,
    /** All that was written in it, by its id. */
    val messages: Set<String>,
    /** Those of them that count as something new for somebody who was elsewhere: what was sent, and the last answer. */
    val arrived: List<String>,
    /** Nothing of it goes on, it waits for nobody, and what it is about is known. */
    val over: Boolean,
    /** Whether it can fold: it is [over], not the latest one, and has something to hide. */
    val folds: Boolean,
    /** The message, or the plan, that [reply] is. */
    val answer: String? = null,
) {
    enum class Outcome { Done, Stopped, Failed }

    val id: String get() = runs[0]

    /** What was asked, in plain words. Null for a message without any, and where nobody asked. */
    val asked: String? by lazy(LazyThreadSafetyMode.PUBLICATION) { prompt?.let(::askedIn) }

    /** What came of it, until there is a summary: a short answer whole, of a long one the beginning. */
    val said: String? by lazy(LazyThreadSafetyMode.PUBLICATION) { reply?.let { if (it.length <= ShortReply) plainWords(it) else replyStart(it) } }

    /** Whether the answer is long enough for a summary of it. */
    val wantsRecap: Boolean get() = (reply?.length ?: 0) > ShortReply

    /** The user asked for it, and no other agent, schedule or guest did. */
    val byUser: Boolean get() = prompt != null && resolveUserMessagePresentation(prompt).attribution == null

    /** Whether it only made room in the context, as the message said that began it. */
    val compacts: Boolean get() = prompt?.asksToCompact == true && reply == null

    fun isDue(after: FoldTurns, now: Long): Boolean = folds && after.after != null && now - endedAt >= after.after

    internal val silent: Boolean get() = reply == null && outcome == Outcome.Done && (prompt == null || prompt.asksToCompact)

    internal fun with(next: FeedTurn) = FeedTurn(runs + next.runs, prompt, woke, reply, outcome, endedAt, next.endOrdinal ?: endOrdinal, messages + next.messages, arrived + next.arrived, over, folds, answer)
    internal fun open() = if (!folds) this else FeedTurn(runs, prompt, woke, reply, outcome, endedAt, endOrdinal, messages, arrived, over, false, answer)

    override fun equals(other: Any?) = this === other || other is FeedTurn && other.runs == runs && other.prompt == prompt && other.woke == woke && other.reply == reply &&
        other.outcome == outcome && other.endedAt == endedAt && other.endOrdinal == endOrdinal && other.folds == folds && other.messages == messages

    override fun hashCode() = id.hashCode()
}

private class FeedReply(val id: String, val text: String)

/** What is known of a turn while its entries go by. */
private class TurnParts(val run: String) {
    val messages = LinkedHashSet<String>()
    val sent = ArrayList<String>()
    var last: String? = null
    var entries = 0
    var prompt: FeedEntry.Message? = null
    var woke: String? = null
    var beginsAwake = false
    var answer: FeedEntry.Message? = null
    var note: FeedEntry.Message? = null
    var other: FeedReply? = null
    var end = 0L
    var ordinal: Long? = null
    var goesOn = false
    var leftOut = false
    var stopped = false
    var failed = false

    fun add(entry: FeedEntry) {
        entries++
        entry.endOrdinal?.let { ordinal = maxOf(ordinal ?: it, it) }
        when (entry) {
            is FeedEntry.Message -> {
                messages += entry.id
                end = maxOf(end, entry.updatedAt)
                if (entry.fromUser) {
                    sent += entry.id
                    // A follow-up still counts as a message, but it never replaces the event that woke this turn.
                    if (prompt == null && entry.startsTurn) prompt = entry
                    if (entry.waitsToSteer) goesOn = true
                } else {
                    if (entry.streaming) goesOn = true
                    if (entry.item?.delivery != "async") last = entry.id
                    if (entry.text.isNotBlank() && entry.item?.delivery != "async") if (entry.item?.phase == "commentary") note = entry else answer = entry
                }
            }
            is FeedEntry.Sent -> {
                messages += entry.id
                sent += entry.id
                end = maxOf(end, entry.createdAt)
                other = FeedReply(entry.id, entry.text)
            }
            is FeedEntry.Group -> entry.activities.forEach(::add)
            else -> end = maxOf(end, entry.createdAt)
        }
    }

    private fun add(step: FeedActivity) {
        val item = step.item
        end = maxOf(end, item.completedAt ?: step.createdAt)
        // An agent outlives the turn that started it.
        if (isLiveSubagentTurnItem(item) || item.waitsForAnswer) goesOn = true
        if (item.deferredWork != null) leftOut = true
        when (item.type) {
            "notification" -> if (woke == null) {
                woke = step.summary
                beginsAwake = entries == 1
            }
            "run_interrupt_result" -> stopped = true
            "error" -> if (item.status == "failed" && item.parentItemId == null) failed = true
            "proposed_plan" -> {
                messages += item.id
                item.markdown?.takeIf { it.isNotBlank() }?.let { other = FeedReply(item.id, it) }
                if (item.streaming) goesOn = true
            }
        }
    }

    fun turn(run: Run?, asked: FeedEntry.Message?, startMissing: Boolean, waits: Boolean): FeedTurn {
        // What was sent into it says nothing about a beginning that is not here yet.
        val began = asked ?: prompt
        val reply = (answer ?: note)?.let { FeedReply(it.id, it.text) } ?: other
        val outcome = when (run?.status) {
            "failed" -> FeedTurn.Outcome.Failed
            "interrupted", "cancelled" -> FeedTurn.Outcome.Stopped
            null -> if (failed) FeedTurn.Outcome.Failed else if (stopped) FeedTurn.Outcome.Stopped else FeedTurn.Outcome.Done
            else -> FeedTurn.Outcome.Done
        }
        // Where the beginning or the answer is still on the computer, nobody could tell what the row stands for.
        val known = (began != null || beginsAwake || !startMissing) && (reply != null || !leftOut)
        val over = known && !goesOn && !waits && run?.unfinished != true
        return FeedTurn(listOf(this.run), began, woke, reply?.text?.trim(), outcome, run?.completedAt ?: end, ordinal, messages, sent + listOfNotNull(last), over, folds = over && (entries > 1 || reply != null), answer = reply?.id)
    }
}

/**
 * Every turn of the conversation, in order. A turn folds once it is over, however it ended and whoever began it, but
 * the latest one that said something never does, nor what follows it. Entries without a run belong to none.
 */
fun turnsOf(feed: List<FeedEntry>, state: ThreadState, latest: FeedRun?): List<FeedTurn> {
    val parts = LinkedHashMap<String, TurnParts>()
    for (entry in feed) entry.runId?.let { run -> parts.getOrPut(run) { TurnParts(run) }.add(entry) }
    if (parts.isEmpty()) return emptyList()
    val runs = state.runs.associateBy { it.id }
    val waiting = if (state.requests.any { it.status == "pending" }) TurnRecaps.waiting(state) else emptySet()
    val partial = state.historyCursor != null || state.partial
    val turns = parts.values.mapIndexed { index, one ->
        val startMissing = one.prompt == null && (index == 0 && partial || state.gaps.any { it.runId == one.run })
        // Others of its messages were sent into it, or answered a question.
        val began = if (startMissing) runs[one.run]?.userMessageId else null
        val asked = if (began == null) null else state.messages.find { it.id == began && it.role == "user" && it.createdBy != "agent" && it.scheduledTaskId == null }
            ?.let { FeedEntry.Message(it.id, it.createdAt, it.runId, "user", it.text, it.attachments, false, it.updatedAt, null) }
        one.turn(runs[one.run], asked, startMissing, one.run in waiting)
    }
    // Rows for turns that nobody asked for and that said nothing would only be in the way of the others.
    val last = turns.indexOfLast { !it.silent }.let { if (it < 0) 0 else it }
    val out = ArrayList<FeedTurn>(turns.size)
    turns.forEachIndexed { index, turn ->
        val before = out.lastOrNull()
        when {
            index >= last || turn.id == latest?.runId -> out += turn.open()
            turn.silent && turn.over && before?.folds == true -> out[out.lastIndex] = before.with(turn)
            else -> out += turn
        }
    }
    return out
}

/**
 * The turns whose answers came since the computer's time [visited], from the last one the user asked for on. What stands before
 * that was read by whoever asked for it. Of the turns up to the one with the run [known] nothing is new.
 */
fun List<FeedTurn>.answeredSince(visited: Long, known: String?): List<FeedTurn> {
    val from = maxOf(indexOfLast { it.byUser }, indexOfLast { known != null && known in it.runs } + 1, 0)
    return drop(from).filter { it.over && it.outcome == FeedTurn.Outcome.Done && it.answer != null && it.endedAt > visited }
}

/** The conversation with one entry in place of each of the [folded] turns, named by their ids. */
fun foldTurns(feed: List<FeedEntry>, turns: List<FeedTurn>, folded: Set<String>): List<FeedEntry> {
    if (folded.isEmpty()) return feed
    val rows = HashMap<String, FeedTurn>()
    for (turn in turns) if (turn.id in folded) turn.runs.forEach { rows[it] = turn }
    if (rows.isEmpty()) return feed
    // An agent that was resumed keeps its first place, which can be in the middle of an earlier turn.
    val begins = HashSet<String>()
    for (entry in feed) if (entry is FeedEntry.Message && entry.fromUser) rows[entry.runId]?.let { if (it.prompt?.id == entry.id) begins += it.id }
    val done = HashSet<String>()
    val out = ArrayList<FeedEntry>()
    for (entry in feed) {
        val turn = rows[entry.runId]
        if (turn == null) out += entry
        else if ((turn.id !in begins || entry is FeedEntry.Message && entry.id == turn.prompt?.id) && done.add(turn.id)) out += FeedEntry.Turn("turn:${turn.id}", turn.prompt?.createdAt ?: entry.createdAt, turn)
    }
    return out
}

/**
 * Decides which turns lie folded. That happens when a conversation opens and when a turn begins in it, never in between
 * and never to a turn that somebody has in sight, so nothing folds under their eyes. One for each visit.
 */
class TurnFolder {
    private var shut = emptySet<String>()
    private var known = emptySet<String>()
    private var latest: String? = null
    private var after: FoldTurns? = null

    /** The ids of the turns that are folded now. [inSight] tells the runs that are on the screen. */
    fun decide(turns: List<FeedTurn>, after: FoldTurns, now: Long, inSight: () -> Set<String>): Set<String> {
        val chosen = after != this.after
        val begun = turns.lastOrNull()?.id
        val all = chosen || begun != latest
        if (chosen) shut = shut.filterTo(HashSet()) { id -> turns.any { it.id == id && it.isDue(after, now) } }
        // Older ones that were loaded meanwhile have never been seen open.
        val due = turns.filter { it.id !in shut && (all || it.id !in known) && it.isDue(after, now) }
        if (due.isNotEmpty()) {
            val seen = inSight()
            shut = shut + due.filter { turn -> turn.runs.none { it in seen } }.map { it.id }
        }
        if (all || turns.any { it.id !in known }) known = turns.mapTo(HashSet()) { it.id }
        latest = begun
        this.after = after
        return if (shut.isEmpty()) shut else turns.mapNotNullTo(LinkedHashSet()) { turn -> turn.id.takeIf { turn.folds && it in shut } }
    }
}

/** So much of a message is read for its row, which has no room for more. */
private const val Glance = 600

private fun askedIn(message: FeedEntry.Message): String? {
    val quoted = splitUserMessageFileQuotes(resolveUserMessagePresentation(message).text, message.context)
    val reviewed = splitReviewComments(quoted.text, message.context)
    val own = withoutVoiceReferences(reviewed.text, message.context, message.attachments).trim()
    val words = own.ifEmpty { reviewed.comments.firstNotNullOfOrNull { it["text"].str() ?: it["comment"].str() }.orEmpty() }
    // What a chip is made of can be long, and half of one is no chip.
    return plainWords(replaceReferences(words) { it.label }.take(Glance))
}

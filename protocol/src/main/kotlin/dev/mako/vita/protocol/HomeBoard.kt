package dev.mako.vita.protocol

/** What goes on now, in the order of the screen. Every other thread stands in the list below. */
enum class BoardSection {
    /** Whoever works or waits for the user. Both stand together, so an agent that asks something stays where it is. */
    Now,
    Finished,
}

data class BoardEntry(val thread: HomeThread, val section: BoardSection, val status: ThreadStatus) {
    val key: String get() = thread.key

    /** It waits for the user. */
    val asks: Boolean get() = status in asking

    /** It is at work. A computer that is about to answer again has most likely gone on meanwhile. */
    val works: Boolean get() = status in underWay && status != ThreadStatus.Offline
}

/** What Home shows: what the agents need, what they do, and what they finished. */
data class Board(
    /** Section by section, in the order of the screen. */
    val entries: List<BoardEntry> = emptyList(),
    /** Those who would stand there if they were not pinned. A pinned thread keeps its place at the top of the page, whatever it does. */
    val pinned: List<BoardEntry> = emptyList(),
    /** The thread the user would most likely go on with, when none of [entries] is it. */
    val next: HomeThread? = null,
) {
    fun of(section: BoardSection): List<BoardEntry> = entries.filter { it.section == section }

    /** Everybody who waits, works or has finished, pinned or not. Whoever waits comes first. */
    val everyone: List<BoardEntry> get() = (pinned + entries).sortedBy { if (it.asks) 0 else 1 }
}

const val BoardFinishedCount = 8
private const val Lately = 24 * 3_600_000L

private val asking = setOf(ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request)

/** A computer that does not answer says nothing about its agents, so those stay where they were. */
private val underWay = setOf(ThreadStatus.Working, ThreadStatus.Preparing, ThreadStatus.Waiting, ThreadStatus.Connecting, ThreadStatus.Offline)

/** When the last turn ended, or null while one runs and for a thread that never ran. */
val ThreadShell.endedAt: Long? get() = latestRunCompletedAt ?: updatedAt.takeIf { status == "failed" }

/** Since when the user is asked. A subagent's request has no time of its own, so the turn's start stands in. */
val HomeThread.askedAt: Long get() = shell.pendingRuntimeRequest?.createdAt ?: shell.workingSince ?: shell.latestRunStartedAt ?: shell.createdAt

fun boardSection(thread: HomeThread, status: ThreadStatus, now: Long, queued: Boolean = false): BoardSection? {
    val shell = thread.shell
    if (shell.isSnoozed(now, thread.child) || shell.settledOverride == "settled" && !queued) return null
    if (status in asking || status in underWay) return BoardSection.Now
    val ended = shell.endedAt ?: return null
    return BoardSection.Finished.takeIf { !shell.latestRunQuiet && now - ended < Lately }
}

/**
 * What finished before the last few stands in the list, under its day. With an [order] the finished ones stand as the
 * list below has them: a place the user gave holds until the thread has worked again.
 */
fun homeBoard(threads: List<HomeThread>, now: Long, queued: Set<String>, order: ActiveOrder? = null, statusOf: (HomeThread) -> ThreadStatus): Board {
    val isPinned = pinnedOf(threads, now, queued)
    val (pinned, loose) = threads.mapNotNull { thread ->
        val status = statusOf(thread)
        boardSection(thread, status, now, thread.key in queued)?.let { BoardEntry(thread, it, status) }
    }.partition { isPinned(it.thread) }
    val all = loose.groupBy { it.section }
    // An agent stands still the longest where it asked first. New ones join at the end, away from the finger.
    val (asks, works) = all[BoardSection.Now].orEmpty().partition { it.asks }
    val waiting = asks.sortedWith(compareBy<BoardEntry> { it.thread.askedAt }.thenBy { it.key })
    val working = works.sortedWith(compareBy<BoardEntry> { it.thread.shell.workingSince ?: it.thread.shell.createdAt }.thenBy { it.key })
    // Finished cards have no group controls. Taking the last members out of their group also
    // removes its heading, leaving no way to rename or ungroup it until the cards age out.
    val ended = all[BoardSection.Finished].orEmpty().filter { it.thread.shell.group == null }.sortedWith(compareByDescending<BoardEntry> { it.thread.shell.endedAt }.thenBy { it.key })
    val keys = order?.let { activeSortKeys(ended.map { one -> one.thread }, it, threads) }
    val finished = if (keys == null) ended else ended.sortedBy { keys.getValue(it.key) }
    val entries = waiting + working + finished.take(BoardFinishedCount)
    val shown = (entries + pinned).mapTo(HashSet()) { it.key }
    val next = threads.filter { it.key !in shown && !it.shell.isSnoozed(now, it.child) }.maxByOrNull { it.shell.latestUserAuthoredMessageAt ?: it.shell.latestUserMessageAt ?: 0 }
    return Board(entries, pinned, next)
}

/** One pinned thread keeps its whole group at the top. */
private fun pinnedOf(threads: List<HomeThread>, now: Long, queued: Set<String>): (HomeThread) -> Boolean {
    fun sectionOf(thread: HomeThread) = thread.shell.section(now, thread.child, thread.key in queued)
    val groups = threads.mapNotNullTo(HashSet()) { thread -> thread.shell.group?.id?.takeIf { sectionOf(thread) == ThreadSection.Pinned } }
    return { thread -> sectionOf(thread).let { it == ThreadSection.Pinned || it == ThreadSection.Active && thread.shell.group?.id in groups } }
}

/** The parts of Home from top to bottom, as somebody sees them who puts threads in order. */
enum class HomePart(val section: ThreadSection) {
    Pinned(ThreadSection.Pinned),
    Now(ThreadSection.Active),
    Finished(ThreadSection.Active),
    Recent(ThreadSection.Active),
    Snoozed(ThreadSection.Snoozed),
    Settled(ThreadSection.Settled);

    /** What a thread does puts it there, and nobody can drop one of the others in. */
    val byItself: Boolean get() = section == ThreadSection.Active
}

fun homeParts(board: Board, sections: Map<ThreadSection, List<HomeThread>>): Map<HomePart, List<HomeThread>> {
    val live = board.entries.mapTo(HashSet()) { it.key }
    return HomePart.entries.associateWith { part ->
        when (part) {
            HomePart.Now -> board.of(BoardSection.Now).map { it.thread }
            HomePart.Finished -> board.of(BoardSection.Finished).map { it.thread }
            HomePart.Recent -> sections[ThreadSection.Active].orEmpty().filter { it.key !in live }
            else -> sections[part.section].orEmpty()
        }
    }
}

/** An entry where it stands on screen. It [leaves] when it already belongs elsewhere, and is open for an answer while it [asks]. */
data class BoardRow(val entry: BoardEntry, val section: BoardSection, val asks: Boolean = entry.asks) {
    val key: String get() = entry.key
    val leaves: Boolean get() = entry.section != section
}

/**
 * Decides when cards change their place, so that a person can follow it. What is true shows in the
 * card at once. The card itself stays a moment, then goes, one after another, and never while a
 * finger is on the list.
 */
class BoardPacer {
    /** [nextAt] is when to look again without any news. */
    class Step(val rows: List<BoardRow>, val nextAt: Long?)

    private var shown: List<BoardRow>? = null
        set(rows) {
            field = rows
            if (rows != null) order = rows.filter { it.section == BoardSection.Now }.withIndex().associate { (place, row) -> row.key to place }
        }
    private val since = HashMap<String, Long>()
    private var movedAt = 0L

    /** The place of everybody who works or waits, as somebody has last seen it here. */
    private var order = emptyMap<String, Int>()

    /** The same places as the user has given them by hand, the last time they did. */
    private var placed = emptyList<String>()

    /**
     * Whoever works or waits keeps the place they were seen in, for as long as they do. What their computer says about
     * since when changes with every step they take, and a list that sorts itself anew moves under the finger. Whoever
     * comes in waiting joins those who wait at the top, and for a new look at the page all who wait are there.
     */
    private fun steady(entries: List<BoardEntry>): List<BoardEntry> {
        val (now, others) = entries.partition { it.section == BoardSection.Now }
        val top = shown.orEmpty().takeWhile { it.section == BoardSection.Now && it.entry.asks }.size
        fun place(entry: BoardEntry) = order[entry.key]?.toFloat() ?: if (entry.asks) top - 0.5f else Float.MAX_VALUE
        return now.sortedWith(compareBy({ shown == null && !it.asks }, ::place)) + others
    }

    fun step(given: List<BoardEntry>, now: Long, held: Boolean, placed: List<String> = emptyList()): Step {
        if (placed != this.placed) {
            this.placed = placed
            order = placed.withIndex().associate { (place, key) -> key to place }
        }
        val entries = steady(given)
        val before = shown ?: return Step(entries.map { BoardRow(it, it.section) }.also { shown = it }, null)
        val fresh = entries.associateBy { it.key }
        if (held) return Step(before.map { row -> fresh[row.key]?.let { row.copy(entry = it) } ?: row }.also { shown = it }, null)

        val at = before.associate { it.key to it.section }
        val late = entries.filter { it.key in at && at[it.key] != it.section }
        since.keys.retainAll(late.mapTo(HashSet()) { it.key })
        late.forEach { since.putIfAbsent(it.key, now) }
        fun due(entry: BoardEntry) = maxOf(since.getValue(entry.key) + stay(entry.section), movedAt + Between)

        // After a reconnect everything changes at once. Nobody follows that card by card.
        val going = if (late.size > Many) late else listOfNotNull(late.minByOrNull(::due)?.takeIf { due(it) <= now })
        if (going.isNotEmpty()) movedAt = now
        val goes = going.mapTo(HashSet()) { it.key }
        since -= goes
        val rows = BoardSection.entries.flatMap { section ->
            val stay = entries.filter { it.section == section && (it.key !in at || at[it.key] == section || it.key in goes) }.mapTo(ArrayList()) { BoardRow(it, section) }
            // Those that wait to go keep their place behind the one they stood behind.
            val old = before.filter { it.section == section }
            old.forEachIndexed { index, row ->
                val entry = fresh[row.key] ?: return@forEachIndexed
                if (entry.section == section || row.key in goes) return@forEachIndexed
                val behind = old.take(index).asReversed().firstNotNullOfOrNull { one -> stay.indexOfFirst { it.key == one.key }.takeIf { it >= 0 } }
                stay.add((behind ?: -1) + 1, BoardRow(entry, section))
            }
            stay
        }
        shown = rows
        val waiting = late.filter { it.key !in goes }
        return Step(rows, waiting.minOfOrNull(::due)?.coerceAtLeast(now + 1))
    }

    /** Starts over, for a list that was out of sight. */
    fun forget() {
        shown = null
        since.clear()
    }

    private companion object {
        const val Between = 480L
        const val Many = 3

        /** How long the card shows its news before it goes. */
        fun stay(to: BoardSection): Long = when (to) {
            BoardSection.Finished -> 950L
            // What it had to say folds away first.
            BoardSection.Now -> 340L
        }
    }
}

/**
 * What stands on Home at a moment: the cards of what goes on now, and the [T]s of the list below them. A thread that
 * goes from one to the other does so in one step, so none is ever there twice, or nowhere.
 */
class HomePacer<T>(keyOf: (T) -> String) {
    /** [nextAt] is when to look again without any news. */
    class Step<T>(val cards: List<BoardRow>, val items: List<T>, val nextAt: Long?)

    private val board = BoardPacer()
    private val list = ListPacer(keyOf)
    private var turn: Int? = null
    private var above = emptySet<String>()

    /**
     * [turn] changes with everything the user does here, which shows at once although their hand is still near.
     * [placed] are those who work, in the order the user has last put them in.
     */
    fun step(entries: List<BoardEntry>, items: List<T>, turn: Int, now: Long, held: Boolean, placed: List<String> = emptyList()): Step<T> {
        val hand = held && turn == this.turn
        this.turn = turn
        val cards = board.step(entries, now, hand, placed)
        val keys = cards.rows.mapTo(HashSet()) { it.key }
        val rows = list.step(items, turn, now, hand, crosses = !hand && keys != above)
        above = keys
        return Step(cards.rows, rows.items, listOfNotNull(cards.nextAt, rows.nextAt).minOrNull())
    }

    /** Starts over, for a page that was out of sight. */
    fun forget() {
        board.forget()
        list.forget()
        turn = null
    }
}

private val fence = Regex("(?ms)^ {0,3}(```|~~~).*?(^ {0,3}\\1\\s*$|\\z)")
private val marks = Regex("^\\s*(#{1,6}\\s+|>\\s?|[-*+]\\s+(\\[[ xX]] )?|\\d+[.)]\\s+)+")
private val link = Regex("!?\\[([^\\]]*)]\\([^)]*\\)")
private val codeSpan = Regex("(?<!`)(`+)(?!`)(.+?)(?<!`)\\1(?!`)")
private val heldCode = Regex("\\x00(\\d{1,6})\\x00")

// Marks around words. In a file pattern, a name or a sum, such as MY__NAME__X and 2*3*4, they stand inside a word or between
// a slash and what is no word, and are part of it. A bold word may have an ending, as in **PR**s.
private val emphasis = Regex(
    "(?:(?=~)|(?<![0-9A-Za-z/])|(?<=/)(?=[*_]+[\\p{L}\\p{N}\\x00]))(\\*\\*|__|(?<!\\*)\\*(?!\\*)|~~)(?=\\S)(.+?)(?=\\1)" +
        "(?<!\\s|[\\s/]\\*)(?:(?<!/)\\1|\\1(?!/))(?:(?<=\\*\\*|~~)|(?!\\.?[0-9A-Za-z]))",
)

/** A line of its own in bold, which agents use as a heading. */
private val boldLine = Regex("(\\*\\*|__)[^*_]+\\1:?")
private val gaps = Regex("\\s+")
private const val Endings = ".!?…:;,。！？：；、，"

private val blankLines = Regex("\\n\\s*\\n")

/** What an agent wrote, in the pieces that blank lines part. Code and tables say nothing in a small space. */
private fun blocksOf(markdown: String): List<String> =
    fence.replace(markdown, "\n\n").split(blankLines).map { it.trim() }.filter { block -> block.isNotEmpty() && !block.startsWith("|") && block.any(Char::isLetterOrDigit) }

/** The plain words of [lines]. A heading, a list item and what follows them stand apart by their lines, which are gone here. */
private fun wordsOf(lines: List<String>): String {
    val parts = ArrayList<String>()
    var headed = false
    for (line in lines) {
        val mark = marks.find(line)?.value?.trim().orEmpty()
        val words = marks.replace(line, "").trim()
        if (line.isBlank()) headed = true
        if (words.isEmpty()) continue
        if (parts.isEmpty() || headed || mark.isNotEmpty() && mark != ">") parts += words else parts[parts.lastIndex] += " $words"
        headed = mark.startsWith("#") || boldLine.matches(line.trim())
    }
    val plain = parts.map { part ->
        val code = ArrayList<String>()
        var text = codeSpan.replace(part) { span -> "\u0000${code.size}\u0000".also { code += span.groupValues[2].trim() } }
        text = link.replace(text, "$1")
        repeat(2) { text = emphasis.replace(text, "$2") }
        text = heldCode.replace(text) { held -> code.getOrNull(held.groupValues[1].toInt()).orEmpty() }
        gaps.replace(text, " ").trim()
    }.filter { it.isNotEmpty() }
    return plain.mapIndexed { index, part -> if (index == plain.lastIndex || part.last() in Endings) part else "$part." }.joinToString(" ")
}

/** The last thing an agent said, as plain words for a small space. */
fun replyEnd(markdown: String): String = wordsOf(blocksOf(markdown).lastOrNull()?.lines() ?: return "")

/** All of a short text as plain words. Null when there are none. */
fun plainWords(markdown: String): String? = wordsOf(blocksOf(markdown).flatMap { it.lines() + "" }).ifEmpty { gaps.replace(markdown.replace("`", ""), " ").trim() }.ifEmpty { null }

/** Where a sentence tells nothing by itself, the next one belongs to it. */
private const val TellsNothing = 24
private const val LongSentence = 320

/** So much of an answer is looked at for its beginning. */
private const val Beginning = 4_000

/** How an answer begins, as plain words: its first sentence, with the next one after a mere "Done." and what a colon leads to. Headings are no sentences. */
fun replyStart(markdown: String): String? {
    val lines = blocksOf(markdown.take(Beginning)).flatMap { it.lines() + "" }
    val told = lines.filter { line -> !line.trimStart().startsWith("#") && !boldLine.matches(line.trim()) }
    val text = wordsOf(told).ifEmpty { wordsOf(lines) }.ifEmpty { return plainWords(markdown.take(LongSentence)) }
    val breaks = java.text.BreakIterator.getSentenceInstance(java.util.Locale.ROOT).apply { setText(text) }
    var end = breaks.next()
    while (end != java.text.BreakIterator.DONE && end < text.length && text.substring(0, end).trim().let { it.length < TellsNothing || it.last() == ':' || it.last() == '：' }) end = breaks.next()
    val first = text.substring(0, if (end == java.text.BreakIterator.DONE) text.length else end).trim()
    return if (first.length <= LongSentence) first else first.take(LongSentence).substringBeforeLast(' ').trimEnd(',', ';', ':') + "…"
}

/** A command that has run for less than this is over before anybody has read of it. */
private const val LongCommandMs = 15_000L

/**
 * What the agent of the running turn is at, in its own words: the command it has been waiting for, or else the end of
 * what it said last. Whoever shows this looks only now and then, so a step of a few seconds would be over by then.
 */
fun ThreadState.ownWords(now: Long): String? {
    val run = activeRun ?: return null
    val mine = items.filter { it.runId == run.id }
    val said = mine.lastOrNull { it.type == "assistant_message" && !it.streaming && !it.text.isNullOrBlank() }
    val waits = mine.lastOrNull { it.type == "command_execution" && (it.status == "running" || it.status == "in_progress") && !it.description.isNullOrBlank() && now - (it.startedAt ?: it.updatedAt) >= LongCommandMs }
    val words = if (waits != null && waits.ordinal > (said?.ordinal ?: -1)) waits.description else said?.text?.let(::replyEnd)?.let(::lastSentence)
    return words?.let(::withoutFolders)?.trim()?.trimEnd('.', ':', '。', '：')?.takeIf { it.any(Char::isLetterOrDigit) }
}

private fun lastSentence(text: String): String {
    val breaks = java.text.BreakIterator.getSentenceInstance(java.util.Locale.ROOT).apply { setText(text) }
    var end = breaks.last()
    while (end != java.text.BreakIterator.DONE && end > 0) {
        val start = breaks.previous().coerceAtLeast(0)
        text.substring(start, end).trim().takeIf { part -> part.any(Char::isLetterOrDigit) }?.let { return it }
        end = start
    }
    return text
}

/** What the thread's last turn changed: files, lines added and lines removed. Null when nothing was saved or changed. */
fun ThreadState.lastChanges(): FileTotals? {
    val run = runs.lastOrNull { it.status != "rolled_back" && !it.active } ?: return null
    val repositories = checkpointScopes.filter { !it["repositoryPath"].str().isNullOrEmpty() }.mapNotNullTo(HashSet()) { it["id"].str() }
    val point = checkpoints.lastOrNull { it.runId == run.id && it.status == "ready" && it.scopeId !in repositories } ?: return null
    return (point.filesTotal ?: FileTotals(point.files.size, point.files.sumOf { it.additions }, point.files.sumOf { it.deletions })).takeIf { it.count > 0 }
}

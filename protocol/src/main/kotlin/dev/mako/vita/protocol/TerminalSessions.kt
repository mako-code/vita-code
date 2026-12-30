package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val DefaultTerminalId = "term-1"

/** The most history a terminal asks for when it opens. */
const val TerminalHistoryBytes = 512 * 1024

/** One terminal of an environment, as the list of terminals describes it. */
@Serializable
data class TerminalSummary(
    val threadId: String,
    val terminalId: String,
    val cwd: String = "",
    val worktreePath: String? = null,
    val status: String = "exited",
    val hasRunningSubprocess: Boolean = false,
    val label: String = "",
    val updatedAt: String = "",
) {
    val live: Boolean get() = status == "running" || status == "starting"

    val title: String get() = title(LiveWords.current)

    /** What runs in it, or its number while nothing does. */
    fun title(words: LiveWords): String {
        val name = label.trim()
        // The server's name for an idle terminal is always English.
        val idle = !hasRunningSubprocess && name == terminalTitle(terminalId, LiveWords.English)
        return if (name.isNotEmpty() && !idle) name else terminalTitle(terminalId, words)
    }
}

private val numbered = Regex("term(?:inal)?-(\\d+)(?:-[\\da-f]{8}(?:-[\\da-f]{4}){3}-[\\da-f]{12})?", RegexOption.IGNORE_CASE)

fun terminalNumber(terminalId: String): String? = numbered.matchEntire(terminalId)?.groupValues?.get(1)

fun terminalTitle(terminalId: String, words: LiveWords = LiveWords.current): String = terminalNumber(terminalId)?.let(words::terminal) ?: terminalId

fun terminalStatusLabel(status: String?, busy: Boolean): String = when (status) {
    "running" -> if (busy) LiveWords.current.taskRunning() else LiveWords.current.ready()
    "starting" -> LiveWords.current.starting()
    "exited" -> LiveWords.current.exited()
    "error" -> LiveWords.current.failed()
    else -> LiveWords.current.notStarted()
}

/**
 * The lowest number no terminal uses. Clients choose the ids, so when the list of terminals is not
 * known [suffix] keeps the new one from landing on a terminal nobody told us about.
 */
fun nextTerminalId(used: Collection<String>, suffix: String? = null): String {
    val numbers = used.mapTo(HashSet()) { terminalNumber(it) }
    var next = 1
    while (next.toString() in numbers) next++
    return "term-$next" + if (suffix == null) "" else "-$suffix"
}

/** Orders `term-2` before `term-10`. */
val terminalOrder: Comparator<String> = Comparator { a, b ->
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            val from = i
            val other = j
            while (i < a.length && a[i].isDigit()) i++
            while (j < b.length && b[j].isDigit()) j++
            val left = a.substring(from, i).trimStart('0')
            val right = b.substring(other, j).trimStart('0')
            val order = if (left.length != right.length) left.length - right.length else left.compareTo(right)
            if (order != 0) return@Comparator order
        } else {
            val order = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (order != 0) return@Comparator order
            i++
            j++
        }
    }
    (a.length - i) - (b.length - j)
}

/** Where to go when [exited] ends: the live terminal just below it, else any other. */
fun fallbackTerminal(sessions: List<TerminalSummary>, exited: String): String? {
    val live = sessions.filter { it.terminalId != exited && it.live }.map { it.terminalId }.sortedWith(terminalOrder)
    return live.lastOrNull { terminalOrder.compare(it, exited) < 0 } ?: live.firstOrNull()
}

/** The terminal a thread opens on when none was asked for. */
fun firstTerminal(sessions: List<TerminalSummary>, canOperate: Boolean): String? {
    val live = sessions.filter { it.live }
    return (live.find { it.terminalId == DefaultTerminalId } ?: live.firstOrNull() ?: sessions.firstOrNull().takeIf { !canOperate })?.terminalId
}

/** The terminal a saved script runs in: the first one while nothing runs, else a new one. */
fun scriptTerminal(sessions: List<TerminalSummary>?, suffix: String): String = when {
    sessions == null -> nextTerminalId(emptyList(), suffix)
    sessions.none { it.live } -> DefaultTerminalId
    else -> nextTerminalId(sessions.map { it.terminalId })
}

/** Applies one event of the terminal list stream. */
fun List<TerminalSummary>?.reduceTerminals(event: JsonObject): List<TerminalSummary>? {
    fun decode(json: JsonObject?) = json?.let { runCatching { WireJson.decodeFromJsonElement(TerminalSummary.serializer(), it) }.getOrNull() }
    return when (event["type"].str()) {
        "snapshot" -> event["terminals"].arr().orEmpty().mapNotNull { decode(it.obj()) }
        "upsert" -> {
            val next = decode(event["terminal"].obj()) ?: return this
            orEmpty().filter { it.threadId != next.threadId || it.terminalId != next.terminalId } + next
        }
        "remove" -> {
            val thread = event["threadId"].str()
            val terminal = event["terminalId"].str()
            orEmpty().filter { it.threadId != thread || it.terminalId != terminal }
        }
        else -> this
    }
}

data class TerminalGrid(val cols: Int, val rows: Int)

/** How a terminal is started, resolved once and then kept for as long as it is shown. */
data class TerminalLaunch(
    val cwd: String,
    val worktreePath: String?,
    val env: Map<String, String> = emptyMap(),
    /** Typed once the shell has the size of this screen. */
    val input: String? = null,
    val stopOnSettle: Boolean? = null,
    /** The page of the computer's own localhost that the script brings up. */
    val preview: String? = null,
    /** Whether that page comes up by itself once it answers. */
    val opensPreview: Boolean = false,
)

/** What to do with an output event, in the order given. */
sealed interface TerminalFeed {
    /** Forget everything drawn so far. */
    data object Reset : TerminalFeed
    data class Text(val data: String) : TerminalFeed
}

/** Everything about an attached terminal except its text, which goes straight to the emulator. */
data class TerminalState(
    val status: String = "closed",
    val error: String? = null,
    val grid: TerminalGrid? = null,
    val cwd: String? = null,
    /** Goes up with every event that says something about the shell. Zero before the first. */
    val version: Int = 0,
    /** Goes up when the server attaches this screen anew, so the size has to be sent again. */
    val attachment: Int = 0,
    /** Goes up when a different shell takes over. */
    val shell: Int = 0,
    val generation: String? = null,
    val sequence: Long? = null,
    /** Set while the rest of a trimmed control sequence is still to come. */
    val pending: Int = TerminalSequence.Ground,
) {
    val running: Boolean get() = status == "running" || status == "starting"
}

data class TerminalStep(val state: TerminalState, val feed: List<TerminalFeed> = emptyList())

private const val ClearScreen = "\u001b[H\u001b[2J\u001b[3J"

/** Applies one event of `terminal.attach` or `terminal.observe`. */
fun TerminalState.reduce(event: JsonObject): TerminalStep = when (event["type"].str()) {
    "snapshot" -> snapshot(event["snapshot"].obj() ?: JsonObject(emptyMap()), restarted = false)
    "restarted" -> snapshot(event["snapshot"].obj() ?: JsonObject(emptyMap()), restarted = true)
    "output" -> {
        val at = event["sequence"].long()
        if (at != null && sequence != null && at <= sequence) TerminalStep(this)
        else append(
            copy(status = if (status == "closed") "running" else status, error = null, version = version + 1, sequence = at ?: sequence),
            event["data"].str().orEmpty(),
        )
    }
    // Erases the text only. A full reset would drop modes the running program still relies on.
    "cleared" -> TerminalStep(
        copy(error = null, version = version + 1, generation = null, sequence = null, pending = TerminalSequence.Ground),
        listOf(TerminalFeed.Text(ClearScreen + event["pendingControlSequence"].str().orEmpty())),
    )
    "exited" -> TerminalStep(copy(status = "exited", error = null, version = version + 1))
    "closed" -> TerminalStep(copy(status = "closed", error = null, version = version + 1, generation = null, sequence = null))
    "error" -> TerminalStep(copy(status = "error", error = event["message"].str(), version = version + 1))
    "activity" -> TerminalStep(copy(grid = grid.orNext(event)))
    else -> TerminalStep(this)
}

private fun TerminalGrid?.orNext(source: JsonObject): TerminalGrid? {
    val cols = source["cols"].long()?.toInt() ?: return this
    val rows = source["rows"].long()?.toInt() ?: return this
    return TerminalGrid(cols, rows)
}

private fun append(state: TerminalState, data: String): TerminalStep {
    if (data.isEmpty()) return TerminalStep(state)
    if (state.pending == TerminalSequence.Ground) return TerminalStep(state, listOf(TerminalFeed.Text(data)))
    val rest = TerminalSequence.skipContinuation(state.pending, data)
    return TerminalStep(state.copy(pending = rest.state), if (rest.data.isEmpty()) emptyList() else listOf(TerminalFeed.Text(rest.data)))
}

private fun TerminalState.snapshot(snapshot: JsonObject, restarted: Boolean): TerminalStep {
    val at = snapshot["sequence"].long()
    val from = snapshot["sessionGeneration"].str()
    val history = snapshot["history"].str().orEmpty()
    val next = copy(
        status = snapshot["status"].str() ?: "running",
        error = snapshot["error"].str(),
        grid = grid.orNext(snapshot),
        cwd = snapshot["cwd"].str() ?: cwd,
        version = version + 1,
        attachment = attachment + 1,
        generation = from,
    )
    val continues = !restarted && version > 0 && snapshot["incremental"].bool() == true && from != null && from == generation
    if (continues) {
        val known = at != null && sequence != null && at <= sequence
        val state = next.copy(sequence = if (at != null && (sequence == null || at > sequence)) at else sequence)
        return if (known) TerminalStep(state) else append(state, history)
    }
    val kept = TerminalSequence.retain(history, TerminalHistoryBytes)
    return TerminalStep(
        next.copy(
            sequence = at,
            shell = if (version == 0) shell else shell + 1,
            pending = snapshot["historySequenceState"].long()?.toInt() ?: kept.state,
        ),
        listOf(TerminalFeed.Reset, TerminalFeed.Text(kept.data)),
    )
}

/** The fields that let the server send only what this screen has not seen. */
fun JsonObjectBuilder.putTerminalCursor(state: TerminalState) {
    put("maxHistoryBytes", TerminalHistoryBytes)
    put("supportsSnapshotSequenceState", true)
    val generation = state.generation
    val sequence = state.sequence
    if (generation != null && sequence != null) {
        put("sessionGeneration", generation)
        put("afterSequence", sequence)
    }
}

/** Decides what a shell that is not running means: it just ended, or an ended one is being visited. */
data class TerminalLifecycle(
    private val wasRunning: Boolean = false,
    /** Seen without permission to operate it, so what it shows is being read. */
    private val observed: Boolean = false,
    private val reopened: Boolean = false,
) {
    enum class Command { Exit, Reopen }

    fun observed() = copy(observed = true)

    fun detached(canOperate: Boolean) = copy(observed = observed || (!canOperate && wasRunning), wasRunning = false)

    fun reopenFailed() = copy(reopened = false)

    fun follow(state: TerminalState): Pair<TerminalLifecycle, Command?> = when {
        state.version == 0 -> this to null
        state.running -> copy(wasRunning = true, reopened = false) to null
        state.status != "closed" && state.status != "exited" -> this to null
        wasRunning -> copy(wasRunning = false, reopened = true) to Command.Exit
        observed || reopened -> this to null
        else -> copy(reopened = true) to Command.Reopen
    }
}

/** The most terminal text one message may carry along. */
const val TerminalContextMax = 64_000

/** Lines of a terminal as a message carries them, with an English [title] for the agent. [from] and [to] count from 1. */
fun terminalRecord(contextId: String, terminalId: String, title: String, from: Int, to: Int, text: String): JsonObject = buildJsonObject {
    put("version", 1)
    put("kind", "terminal")
    put("contextId", contextId)
    put("label", contextLabel("$title · visible lines $from–$to", "terminal"))
    put("terminalId", terminalId)
    put("terminalLabel", "$title (visible output)")
    put("lineStart", from)
    put("lineEnd", to)
    put("text", text)
}

private val windowsPath = Regex("^(?:[A-Za-z]:[\\\\/]|\\\\\\\\)")

/** The last part of a path, for either kind of path a machine may use. */
fun folderName(path: String): String {
    val windows = windowsPath.containsMatchIn(path)
    val clean = path.trimEnd('/', if (windows) '\\' else '/')
    return if (clean.isEmpty()) path.take(1) else clean.substring(maxOf(clean.lastIndexOf('/'), if (windows) clean.lastIndexOf('\\') else -1) + 1)
}

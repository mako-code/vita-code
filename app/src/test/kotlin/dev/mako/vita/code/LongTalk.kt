package dev.mako.vita.code

import android.view.Choreographer
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import java.time.Instant
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse

/**
 * A conversation with much older history, told as the real computer tells it: a phone first gets the latest [window] turns, then
 * single changes, and asks for older turns by [page]. Every text begins with a mark of its own, so that it can be found on the screen.
 */
internal class LongTalk(private val mac: StandInMac, turns: Int, private val window: Int, private val page: Int, ago: Long = 1_800_000, val id: String = "t", /** What else the agent did in one of the first turns. */ private val also: LongTalk.(Int) -> Unit = { }, /** How many paragraphs the answer to a turn has. */ private val long: (Int) -> Int = { 2 }) {
    private class Turn(var run: JsonObject, val items: ArrayList<JsonObject> = ArrayList())

    private val turns = ArrayList<Turn>()
    private val messages = ArrayList<JsonObject>()
    private val queue = ArrayList<Turn>()

    /** Whether a message that comes while a turn runs waits for its end. */
    @Volatile var queues = false

    /** Whether nobody is told where a message stands while it waits. */
    @Volatile var placeless = false
    private val began = System.currentTimeMillis() - ago
    var ordinal = 0
        private set

    /** What the lists know of it beside its turns, with a comma before it. */
    @Volatile var beside = ""
    fun time() = JsonPrimitive(Instant.ofEpochMilli(began + ordinal * 1_000L).toString())
    private val last get() = turns.last()
    val works get() = synchronized(this) { turns.lastOrNull()?.run?.get("status").str() == "running" }

    /** How long a message and a page of history take. */
    @Volatile var slow = 60L
    @Volatile var slowHistory = 60L

    /** How long after a message its place in the conversation is told. The real one tells of both one after the other. */
    @Volatile var placed = 0L

    /** When it is told, instead of after a time. */
    @Volatile var places: (() -> Boolean)? = null

    /** The messages that came in, and the cursors that older turns were asked for with. */
    val taken = java.util.concurrent.CopyOnWriteArrayList<String>()
    val asked = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** The first word of every message that came in. */
    val texts = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** In which picture of a test older turns were on their way to the phone. */
    @Volatile var picture: () -> Int = { 0 }
    val came = java.util.concurrent.CopyOnWriteArrayList<Int>()

    /** From now on the messages that are sent go to this one. */
    fun listens() {
        mac.answers["message.dispatch"] = { sent ->
            Thread.sleep(slow)
            synchronized(this) {
                val text = sent["text"].str().orEmpty()
                // A message that is sent once more after the connection broke is the same one.
                if (sent["messageId"].str()!! !in taken) {
                    taken += sent["messageId"].str()!!
                    texts += text.substringBefore(' ')
                    val events = if (works && queues) waits(text, sent["messageId"].str()!!) else if (works) stops() + asks(text, sent["messageId"].str()!!, "steer") else begin(text, sent["messageId"].str()!!)
                    val apart = placed > 0 || places != null
                    if (apart) { tell(events.dropLast(1)); Thread.sleep(placed); while (places?.invoke() == false) Thread.sleep(5) }
                    tell(if (apart) events.takeLast(1) else events)
                }
            }
            // An old sequence would let a partial history retire the draft before its event arrives.
            mac.receipt()
        }
    }

    init {
        repeat(turns) { begin("q$it What does the list do with row number $it?", "u$it"); also(it); say(answer(it, long(it))); end() }
        tell(null)
        listens()
        mac.pages["/api/orchestration/threads/$id/history"] = { request ->
            val cursor = request.url.queryParameter("cursor")!!
            asked += cursor
            Thread.sleep(slowHistory)
            came += picture()
            val to = cursor.drop(1).toInt()
            val from = (to - page).coerceAtLeast(0)
            val body = synchronized(this) {
                JsonObject(mapOf("items" to rows(this.turns.subList(from, to)), "messages" to JsonArray(emptyList()), "nextCursor" to if (from > 0) JsonPrimitive("c$from") else kotlinx.serialization.json.JsonNull, "hasMoreHistory" to JsonPrimitive(from > 0)))
            }
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(body.toString()).build()
        }
    }

    private fun answer(turn: Int, long: Int) = (0 until long).joinToString("\n\n") { "a${turn}x$it " + "The list keeps its place while rows above it change their height. ".repeat(1 + (turn * 7 + it * 3) % 4) }

    fun begin(question: String, message: String, intent: String = "turn_start"): List<Pair<String, JsonElement>> {
        val n = turns.size + queue.size + 1
        turns += Turn(buildJsonObject { put("id", "r$n"); put("ordinal", n); put("status", "running"); put("requestedAt", time()); put("startedAt", time()); put("providerInstanceId", "codex"); put("activeAttemptId", "a$n") })
        return listOf("run.created" to last.run, "provider-turn.updated" to providerTurn("running")) + asks(question, message, intent)
    }

    /** The message itself and its place in the conversation. */
    private fun asks(text: String, message: String, intent: String): List<Pair<String, JsonElement>> {
        messages += buildJsonObject { put("id", message); put("role", "user"); put("text", text); put("runId", last.run["id"]!!); put("createdBy", "user"); put("createdAt", time()); put("updatedAt", time()) }
        return listOf("message.updated" to messages.last(), item("user_message", more = mapOf("messageId" to JsonPrimitive(message), "text" to JsonPrimitive(text), "createdBy" to JsonPrimitive("user"), "inputIntent" to JsonPrimitive(intent))))
    }

    private fun waits(text: String, message: String): List<Pair<String, JsonElement>> {
        val running = turns.size
        val events = begin(text, message, "queued_turn")
        val turn = turns.removeAt(running)
        turn.run = JsonObject(turn.run + mapOf("status" to JsonPrimitive("queued"), "userMessageId" to JsonPrimitive(message)))
        queue += turn
        return listOf("run.created" to turn.run) + events.filter { it.first == "message.updated" || it.first == "turn-item.updated" && !placeless }
    }

    /** How many wait. */
    val waits get() = synchronized(this) { queue.size }

    /** The first of those that wait begins. The real computer tells of the turn first, and of the place of its message a moment later: here that comes with [stands] when it is told [alone]. */
    fun begins(alone: Boolean = false) = synchronized(this) {
        turns += queue.removeAt(0)
        last.run = JsonObject(last.run + mapOf("status" to JsonPrimitive("running"), "requestedAt" to time(), "startedAt" to time()))
        tell(listOf("run.updated" to last.run, "provider-turn.updated" to providerTurn("running")) + if (alone) emptyList() else listOf("turn-item.updated" to last.items.first()))
    }

    /** Where the message stands with which the last turn began. */
    fun stands() = synchronized(this) { tell(listOf("turn-item.updated" to last.items.first())) }

    fun providerTurn(status: String) = buildJsonObject { put("id", "p${turns.size}"); put("runAttemptId", "a${turns.size}"); put("status", status); put("ordinal", 1) }

    fun item(type: String, status: String = "completed", more: Map<String, JsonElement>, key: String = "i${ordinal + 1}"): Pair<String, JsonElement> {
        // What an agent began in an earlier turn stays there, however late it is over.
        turns.dropLast(1).takeLast(6).firstOrNull { turn -> turn.items.any { it["id"].str() == key } }?.let { turn ->
            val at = turn.items.indexOfFirst { it["id"].str() == key }
            turn.items[at] = JsonObject(turn.items[at] + mapOf("status" to JsonPrimitive(status), "updatedAt" to time(), "completedAt" to time()) + more)
            return "turn-item.updated" to turn.items[at]
        }
        val at = last.items.indexOfFirst { it["id"].str() == key }
        if (at < 0) ordinal++
        // Each turn has a range of places of its own, so what waited stands after all that was said meanwhile.
        val place = if (at >= 0) last.items[at]["ordinal"]!! else JsonPrimitive(last.run["ordinal"].toString().toInt() * 1_000 + last.items.size)
        val item = JsonObject(mapOf("id" to JsonPrimitive(key), "type" to JsonPrimitive(type), "threadId" to JsonPrimitive(id), "runId" to last.run["id"]!!, "ordinal" to place, "status" to JsonPrimitive(status), "startedAt" to time(), "updatedAt" to time()) + (if (status == "completed") mapOf("completedAt" to time()) else emptyMap()) + more)
        if (at >= 0) last.items[at] = item else last.items += item
        return "turn-item.updated" to item
    }

    fun say(text: String, streaming: Boolean = false, key: String = "i${ordinal + 1}") = item("assistant_message", if (streaming) "running" else "completed", mapOf("messageId" to JsonPrimitive("m$key"), "text" to JsonPrimitive(text), "streaming" to JsonPrimitive(streaming)), key)

    fun end(): List<Pair<String, JsonElement>> {
        last.run = JsonObject(last.run + mapOf("status" to JsonPrimitive("completed"), "completedAt" to time()))
        return listOf("run.updated" to last.run, "provider-turn.updated" to providerTurn("completed"))
    }

    private var speaks: Pair<String, StringBuilder>? = null

    /** The agent writes [words] more, in the text it is at or in a new one. */
    fun writes(words: String) = synchronized(this) {
        val (key, text) = speaks ?: ("i${ordinal + 1}" to StringBuilder()).also { speaks = it }
        text.append(words)
        tell(listOf(say(text.toString(), true, key)))
    }

    fun stops(): List<Pair<String, JsonElement>> = speaks?.let { (key, text) -> speaks = null; listOf(say(text.toString(), false, key)) }.orEmpty()

    fun runs(command: String) = synchronized(this) { tell(stops() + item("command_execution", "completed", mapOf("input" to JsonPrimitive(command)))) }
    fun ends() = synchronized(this) { if (works) tell(stops() + end()) }

    /** A turn that somebody began elsewhere. */
    fun turn(question: String, answer: String) = synchronized(this) { tell(begin(question, "u$ordinal") + say(answer) + end()) }

    private fun rows(of: List<Turn>) = JsonArray(of.flatMap { it.items }.map { JsonObject(mapOf("visibility" to JsonPrimitive("local"), "sourceThreadId" to JsonPrimitive(id), "sourceItemId" to it["id"]!!, "item" to it)) })

    /** The agent starts a turn that nobody asked for. */
    fun wakes(): List<Pair<String, JsonElement>> { val n = turns.size + queue.size + 1; begin("", "none$n"); messages.removeAt(messages.lastIndex); last.items.clear(); return listOf("run.created" to last.run, "provider-turn.updated" to providerTurn("running")) }

    /** Everything anew when there are no [events]. */
    fun tell(events: List<Pair<String, JsonElement>>?) = synchronized(this) {
        val from = (turns.size - window).coerceAtLeast(0)
        val run = last.run["id"].str()
        mac.thread(
            id, """{"title":"Smooth chats list","status":"${if (works) "running" else "completed"}"${if (works) ""","activeRunId":"$run","activityRunStatus":"running"""" else ""},"latestRunId":"$run"$beside}""",
            JsonObject(mapOf("providerSessions" to JsonArray(listOf(Session)), "providerTurns" to JsonArray(if (works) listOf(providerTurn("running")) else emptyList()), "runs" to JsonArray((turns + queue).map { it.run }), "messages" to JsonArray(messages.filter { it["runId"] in (turns.drop(from) + queue).map { turn -> turn.run["id"] } }), "visibleTurnItems" to rows(turns.drop(from)))).toString(),
            """{"historyCursor":${if (from > 0) "\"c$from\"" else "null"},"hasMoreHistory":${from > 0}}""", events,
        )
    }

    private companion object {
        val Session = json("""{"id":"s","providerInstanceId":"codex","driver":"codex","status":"running","capabilities":{"turns":{"supportsActiveSteering":true}}}""")
    }
}

/** The bottom of the list extends this far behind the composer (OverDock in ThreadScreen). */
internal const val DockOverlapDp = 44

/** What a reader would call a jump, found by looking at every picture: where each marked text is, and where it was in the one before. */
internal class Still(private val phone: Phone) {
    class Look(
        val top: Float,
        val height: Float,
        val marks: Map<String, Float>,
        val lower: Map<String, Float>,
        /** Nothing more is below, not even empty space. */ val ends: Boolean,
        /** The prompt may still be laid out just behind the header. Keep its actual bottom edge. */
        val clippedPrompt: Pair<String, Float>? = null,
    ) {
        fun replacesWork(before: Look, goes: (String) -> Boolean): Boolean {
            if (marks.isEmpty() || before.marks.keys.none(goes)) return false
            return before.marks.all { (key, start) ->
                // The last sliver of the prompt can leave the viewport in the frame that
                // folds the work. Require a measured, continuous exit, not a missing row.
                goes(key) || (clippedPrompt != null && key == clippedPrompt.first && start < before.top &&
                    before.lower.getValue(key) - clippedPrompt.second in 0f..height / 3)
            }
        }
    }

    /** The message on its way out of the box moves by itself. */
    var flying: String? = null
        set(value) {
            field = value
            if (value != null) { landed = null; sent = value }
            painted?.wrong()?.let { wrong -> if (wrong.isNotEmpty()) jumps += "picture $pictures, $doing: ${wrong.size} drawn wrong. ${wrong.take(4).joinToString("; ")}" }
            painted = value?.let { Drawn(phone, it) }
        }

    /** What is drawn of it, and not only where it stands. */
    private var painted: Drawn? = null
    private var looks = 0
    val looked get() = painted?.seen ?: 0

    /** The message that was sent last, and how near to the top it has come. From there it never comes down again. */
    private var sent: String? = null
    private var landed: Float? = null

    /** A finger is on the page or it still runs on from one. Or something was touched that leads elsewhere. */
    var led = false

    /** Between Send and the end of the turn nothing may come down. */
    var climbs = false

    /** Somebody who sent from far up is taken to the message at once, but only once, and only onwards. */
    var hop = false

    /** What may go out of sight at once: the work of a turn that ends, with all that was said during it, or a message that went into the queue. */
    var goes: (String) -> Boolean = { false }
    val jumps = ArrayList<String>()
    var pictures = 0
        private set
    var now: Look? = null
        private set
    var doing = ""

    private val covered = DockOverlapDp * phone.activity.resources.displayMetrics.density

    private fun list(): SemanticsNode? = phone.views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        .lastOrNull { it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.size.height > 500 }

    private fun look(): Look? {
        val list = list() ?: return null
        val root = list.layoutInfo.coordinates.findRootCoordinates()
        val top = root.localBoundingBoxOf(list.layoutInfo.coordinates, clipBounds = false).top
        // A reply laid out behind the composer has not been seen yet. Start tracking it when it comes into view.
        val height = (list.size.height - covered).coerceAtLeast(0f)
        val marks = HashMap<String, Float>()
        val lower = HashMap<String, Float>()
        var clippedPrompt: Pair<String, Float>? = null
        fun into(node: SemanticsNode) {
            for (text in node.config.getOrNull(SemanticsProperties.Text).orEmpty()) Mark.find(text.text)?.let { mark ->
                // A just-placed paragraph can still report the slot's old origin. Measure the actual
                // transformed box, including the part past the clip, to compare the same edges.
                if (node.layoutInfo.isPlaced) {
                    val bounds = root.localBoundingBoxOf(node.layoutInfo.coordinates, clipBounds = false)
                    if (mark.value == sent && bounds.height > 0f && bounds.bottom <= top) clippedPrompt = mark.value to bounds.bottom
                    if (bounds.top < top + height && bounds.bottom > top && marks.putIfAbsent(mark.value, bounds.top) == null) {
                        lower[mark.value] = bounds.bottom
                    }
                }
            }
            node.children.forEach(::into)
        }
        into(list)
        return Look(top, height, marks, lower, list.config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() >= it.maxValue() }, clippedPrompt)
    }

    /**
     * Android draws right after what moves has moved, and before anything that was put in line meanwhile. What is wrong only
     * until then is seen all the same, so this looks at that moment.
     */
    private val drawn = ArrayList<Look?>()
    private val eye = object : Runnable {
        private val post = Choreographer::class.java.getMethod("postCallback", Int::class.java, Runnable::class.java, Any::class.java)

        override fun run() {
            phone.views().forEach { it.measureAndLayoutForTest() }
            drawn += look()
            painted?.look(looks++)
            again()
        }

        // The stage of a picture in which Android measures and draws, which apps can't ask for.
        fun again() { post.invoke(Choreographer.getInstance(), 3, this, null) }
    }

    init { eye.again() }

    /** Before the screen goes. */
    fun close() { Choreographer::class.java.getMethod("removeCallbacks", Int::class.java, Runnable::class.java, Any::class.java).invoke(Choreographer.getInstance(), 3, eye, null) }

    fun frame(ms: Long = 8) {
        phone.frame(ms)
        // With those that passed while something else was waited for.
        drawn.forEach { it?.let(::compare) }
        drawn.clear()
    }

    private fun compare(next: Look) {
        val before = now
        now = next
        pictures++
        if (before == null || led || before.marks.isEmpty()) return
        val both = next.marks.keys.filter { it in before.marks && it != flying }
        val grown = (next.height - before.height).coerceAtLeast(0f)
        fun tell(what: String) { jumps += "picture $pictures, $doing: $what. Before ${before.marks.toList().sortedBy { it.second }.map { "${it.first}@${it.second.toInt()}" }}, then ${next.marks.toList().sortedBy { it.second }.map { "${it.first}@${it.second.toInt()}" }}" }
        // One that went into the queue sets out once more when its turn begins.
        if (sent.let { it != null && it !in next.marks && goes(it) }) landed = null
        sent?.let { next.marks[it] }?.let { at ->
            val down = at - next.top
            val least = landed
            if (climbs && least != null && down > least + 3f) { tell("$sent had landed and slid down by ${(down - least).toInt()}"); landed = down } else if (least != null || down <= Lands) landed = minOf(least ?: down, down)
        }
        fun newest(marks: Map<String, Float>) = marks.keys.filter { it != flying }.maxOfOrNull { mark -> mark.drop(1).split('x').let { it[0].toInt() * 1_000 + (it.getOrNull(1)?.toInt()?.plus(1) ?: 0) } } ?: Int.MAX_VALUE
        if (hop && newest(next.marks) > newest(before.marks) && (both.isEmpty() || both.all { next.marks.getValue(it) < before.marks.getValue(it) - next.height / 3 })) { hop = false; return }
        if (both.isEmpty()) {
            if (next.replacesWork(before, goes)) return
            // The message can be all there is while it flies.
            if (flying.let { it in before.marks && it in next.marks }) return
            if (before.marks.keys.any { it != flying } && next.marks.keys.any { it != flying }) tell("nothing stayed")
            else if (next.marks.isEmpty()) tell("all is gone")
            return
        }
        // Of a text that begins above the window only its end is seen. When the computer is back and has more of an answer than before, the
        // text grows upwards out of the window: its beginning goes far, and nothing that anybody sees moves.
        val moves = both.associateWith { mark ->
            val began = next.marks.getValue(mark) - before.marks.getValue(mark)
            if (before.marks.getValue(mark) < before.top && next.marks.getValue(mark) < next.top) (next.lower.getValue(mark) - before.lower.getValue(mark)).let { if (abs(it) < abs(began)) it else began } else began
        }
        val most = moves.maxBy { abs(it.value) }
        // What the agent said before the message can come in after it. The message stays then, and what stands above it makes room.
        val sent = next.marks[flying]
        val madeRoom = sent != null && most.value < 0 && next.marks.getValue(most.key) < sent && sent - (before.marks[flying] ?: sent) in -next.height / 3..0f
        if (abs(most.value) > next.height / 3 && !madeRoom) tell("${most.key} moved by ${most.value.toInt()} of ${next.height.toInt()}")
        // Steps that join into one row above the message may give away their room, as long as the message itself goes on.
        else if (climbs && moves.values.max() > grown + (if (flying in next.marks && next.marks.getValue(flying!!) <= (before.marks[flying] ?: 0f)) Row else 3f)) moves.maxBy { it.value }.let { tell("${it.key} came down by ${it.value.toInt()}") }
    }

    fun frames(count: Int, each: (Int) -> Unit = {}) = repeat(count) { each(it); frame() }

    /** Lets pictures pass until [ready]. */
    fun until(what: String, ms: Long = 25_000, ready: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ready()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Never happened: $what\nOn screen: ${phone.words()}\nJumps: ${jumps.take(4)}")
            frame()
        }
    }

    private companion object { const val Row = 126f; /** So far below the header at most is where a sent message rests. */ const val Lands = 150f; val Mark = Regex("\\b(?:q\\d+|a\\d+x\\d+|s\\d+)\\b") }
}

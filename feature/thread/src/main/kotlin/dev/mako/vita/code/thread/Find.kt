package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.mako.vita.code.ui.MarkdownFolds
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.MdMarkKind
import dev.mako.vita.code.ui.kit.FindBar
import dev.mako.vita.code.ui.kit.FindWords
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.findOccurrences
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Looking for words in the whole conversation, also in the parts this phone has not loaded. */
@Stable
internal class FindState(private val host: ThreadHost, private val model: FeedModel) {
    var open by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var total by mutableStateOf<Int?>(null)
        private set
    var index by mutableStateOf(0)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** What to mark, by line. In a message of several blocks it counts through all of them, see [inBlock]. */
    var marks by mutableStateOf<Map<String, List<MdMark>>>(emptyMap())
        private set

    /** Position of the active match inside a list item that can be taller than the viewport. */
    var share = 0f
        private set
    private var entry: String? = null
    private var occurrence = 0

    /** How often somebody wanted to look for something. Each time the cursor goes into the field. */
    var asked by mutableStateOf(0)
        private set

    fun start() {
        open = true
        asked++
    }

    fun stop() {
        open = false
        query = ""
        clear()
    }

    fun clear() {
        total = null
        index = 0
        entry = null
        marks = emptyMap()
        problem = null
    }

    /** Goes to the hit at [at], counted over the whole conversation. Returns the line to show. */
    suspend fun go(at: Int): String? {
        val words = query.trim()
        if (words.isEmpty()) {
            clear()
            return null
        }
        problem = null
        val answer = try {
            host.connection.call("orchestration.searchThread", buildJsonObject {
                put("threadId", host.threadId)
                put("query", words.take(200))
                put("index", at.coerceAtLeast(0))
            }).obj()
        } catch (_: IOException) {
            return here(words, at)
        } catch (error: RpcException) {
            problem = error.message
            return null
        }
        total = answer?.get("totalMatches").long()?.toInt() ?: 0
        index = answer?.get("activeIndex").long()?.toInt() ?: 0
        val match = answer?.get("match").obj()
        entry = match?.get("entryId").str()
        occurrence = match?.get("occurrence").long()?.toInt() ?: 0
        val target = entry ?: return null.also { mark() }
        val line = model.reveal(target, match?.get("runId").str())
        if (line != null) entry = model.view.value.ownerOf(line) ?: target
        mark()
        return active() ?: line
    }

    /** Without the machine only what is on the phone can be searched. Folded turns are opened for what is in them. */
    private suspend fun here(words: String, at: Int): String? {
        val hits = model.view.value.lines.flatMap { line ->
            val texts = if (line is Line.Turn && !line.open) model.textsOf(line.turn) else textsOf(line).map { keyOwner(line) to it }
            texts.flatMap { (owner, text) -> findOccurrences(text, words).map { owner to line } }
        }
        total = hits.size
        problem = say(R.string.thread_only_the_part_on_this_phone)
        if (hits.isEmpty()) return null
        index = at.mod(hits.size)
        val (owner, line) = hits[index]
        entry = owner
        occurrence = hits.take(index).count { it.first == owner }
        val key = if (line is Line.Turn) model.opens(owner) else line.key
        mark()
        return active() ?: key
    }

    /** The line with the hit that is shown now. A message that hides it is opened. */
    private fun active(): String? {
        share = 0f
        val (key, all) = marks.entries.firstOrNull { (_, all) -> all.any { it.kind == MdMarkKind.FoundActive } } ?: return null
        val line = model.view.value.run { indexOf(key)?.let(lines::get) }
        val at = all.first { it.kind == MdMarkKind.FoundActive }.start
        when (line) {
            is Line.Block -> {
                MarkdownFolds.reveal(line.block)
                val block = line.block
                // Each code slice has up to 40 lines of very different lengths.
                // Aim at the matching line, not the top of the slice.
                share = if (block is MdBlock.Code) {
                    var before = 0
                    var lines = 1
                    block.code.forEachIndexed { index, char ->
                        if (char == '\n') {
                            lines++
                            if (index < at) before++
                        }
                    }
                    (before + 0.5f) / lines
                } else at.toFloat() / (block.plainText.length + 1)
            }
            is Line.Sent -> {
                share = at.toFloat() / textsOf(line).sumOf { it.length + 1 }
                if (line.hides(at)) model.opened.update { it.copy(steps = it.steps + key) }
            }
            else -> Unit
        }
        return key
    }

    private fun textsOf(line: Line): List<String> = when (line) {
        is Line.Block -> listOf(line.block.plainText)
        is Line.Pictures -> listOf(line.words)
        is Line.Sent -> line.words.map { it.plainText }
        else -> emptyList()
    }

    fun mark() {
        val words = query.trim()
        if (!open || words.isEmpty()) {
            marks = emptyMap()
            return
        }
        var seen = 0
        val found = LinkedHashMap<String, List<MdMark>>()
        for (line in model.view.value.lines) {
            val own = keyOwner(line) == entry
            var from = 0
            val all = textsOf(line).flatMap { text ->
                findOccurrences(text, words).map { hit ->
                    val active = own && seen++ == occurrence
                    MdMark(from + hit.first, from + hit.last + 1, if (active) MdMarkKind.FoundActive else MdMarkKind.Found)
                }.also { from += text.length + 1 }
            }
            if (all.isNotEmpty()) found[line.key] = all
        }
        marks = found
    }
}

/** Of the marks of all [words] those in the block [at], as that block counts. */
internal fun List<MdMark>.inBlock(words: List<MdBlock>, at: Int): List<MdMark> {
    if (isEmpty()) return this
    val from = words.take(at).sumOf { it.plainText.length + 1 }
    return filter { it.start >= from && it.end <= from + words[at].plainText.length }.map { MdMark(it.start - from, it.end - from, it.kind) }
}

/** Takes the header's place while something is looked for. */
@Composable
internal fun FindBar(find: FindState, view: FeedView, onShow: suspend (String) -> Unit) {
    var step by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(find.query) {
        delay(220)
        find.clear()
        // The newest hit first, since that is what one usually remembers.
        find.go(0)?.let { onShow(it) }
    }
    LaunchedEffect(step) { step?.let { at -> find.go(at)?.let { onShow(it) }; step = null } }
    // Lines that arrive or open later are marked too.
    LaunchedEffect(view.lines.size) { find.mark() }
    val total = find.total
    FindBar(
        find.query, { find.query = it }, FindWords(say(R.string.thread_find_in_this_thread), say(R.string.thread_stop_searching), say(R.string.thread_previous), say(R.string.thread_next)),
        find.problem ?: if (total == null) "" else if (total == 0) say(R.string.thread_nothing_found) else say(R.string.thread_of, find.index + 1, total), (total ?: 0) > 0,
        { by -> if (total != null && total > 0) step = (find.index + by).mod(total) }, find.asked,
    ) { find.stop() }
}

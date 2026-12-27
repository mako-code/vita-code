package dev.mako.vita.code.thread

import dev.mako.vita.code.composer.quoteInComposer
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.selectedWords
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.copyTextOf
import dev.mako.vita.protocol.isRead
import dev.mako.vita.protocol.quoteOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun FeedModel.toggleLine(key: String) = opened.update { it.copy(steps = if (key in it.steps) it.steps - key else it.steps + key) }

/** The first words of an answer, to know it by. */
internal fun FeedModel.opening(messageId: String): String = view.value.lines.firstOrNull { it is Line.Block && it.messageId == messageId && it.block.plainText.isNotBlank() }?.let { (it as Line.Block).block.plainText.trim().lineSequence().first() }.orEmpty()

private var copying: Job? = null

/** Copies a step with all it returned. What was left out is fetched first, but nobody waits longer than three seconds. */
/** What a step offers when it is held. */
internal fun ThreadHost.stepMenu(step: FeedActivity, title: String, from: Origin) = menus.open(
    Menu(MenuHead(title), groups = listOf(listOf(Act(say(R.string.thread_copy), icon = Icons.Copy, done = say(R.string.thread_copied)) { copyStep(step) }))), from,
)

private fun ThreadHost.copyStep(step: FeedActivity) {
    copying?.cancel()
    copying = scope.launch {
        val full = if (!step.fetchesDetail) null else withTimeoutOrNull(3_000) { runCatching { session.detail(step.row.sourceThreadId, step.item) }.getOrNull() }
        copy(withContext(Dispatchers.Default) { copyTextOf(step.row, full ?: step.item, step.isRead) })
    }
}

private val white = Regex("\\s+")

private class Passage(val messageId: String, val answer: String, val at: Int, /** It is on the screen. */ val seen: Boolean)

/** No more than so many are asked about, unless more are in sight. */
private const val MostPassages = 12

/**
 * Those that were most likely meant, in the order of the chat: the ones in sight, since that is where the words were
 * selected, and then the newest.
 */
private fun <T> List<T>.likely(seen: (T) -> Boolean): List<T> =
    indices.sortedWith(compareByDescending<Int> { seen(this[it]) }.thenByDescending { it }).take(maxOf(MostPassages, count(seen))).sorted().map(::get)

/** The words from [at] on, with what stands around them. */
private fun around(text: String, at: Int, length: Int): String = "…${text.substring((at - 40).coerceAtLeast(0), (at + length + 40).coerceAtMost(text.length))}…"

private fun occurrences(text: String, wanted: String): List<Int> = generateSequence(text.indexOf(wanted)) { text.indexOf(wanted, it + wanted.length) }.takeWhile { it >= 0 }.toList()

/** Where the words stand in the answers. The same words can be there more than once. */
private fun FeedModel.passages(words: String): List<Passage> {
    val wanted = words.replace(white, " ").trim()
    if (wanted.isEmpty()) return emptyList()
    val answers = LinkedHashMap<String, StringBuilder>()
    val shown = inSight().toSet()
    val sights = HashMap<String, IntRange>()
    for (line in view.value.lines) if (line is Line.Block) {
        val text = answers.getOrPut(line.messageId) { StringBuilder() }
        val from = text.length
        text.append(line.block.plainText).append('\n')
        if (line.key in shown) sights[line.messageId] = (sights[line.messageId]?.first ?: from)..text.length
    }
    return answers.flatMap { (id, text) ->
        val answer = text.toString().trimEnd().replace(white, " ")
        val sight = sights[id]?.let { text.substring(0, it.first).replace(white, " ").length until text.substring(0, it.last).replace(white, " ").length }
        occurrences(answer, wanted).map { Passage(id, answer, it, sight != null && it in sight) }
    }
}

/** Puts a passage of an answer into the message being written. */
internal fun ThreadHost.quote(model: FeedModel, selected: String) {
    val words = selectedWords(selected)
    val wanted = words.replace(white, " ").trim()
    fun add(passage: Passage) {
        val quote = quoteOf(environmentId, threadId, passage.messageId, passage.answer, passage.at, passage.at + wanted.length)
        if (quote == null) navigator.toast(say(R.string.thread_that_passage_is_too_long_to))
        else if (!quoteInComposer(graph, quote)) navigator.toast(say(R.string.thread_the_message_has_no_room_for))
    }
    val found = model.passages(words)
    when (found.size) {
        0 -> navigator.toast(say(R.string.thread_select_words_of_one_answer_to))
        1 -> add(found.single())
        else -> choose(say(R.string.thread_which_one), found.likely { it.seen }.map { passage -> Action(around(passage.answer, passage.at, wanted.length)) { add(passage) } })
    }
}

/** Starts reading aloud at the selected words. They were selected on the screen, so what stands there comes first. */
internal fun ThreadHost.readFrom(model: FeedModel, view: FeedView, selected: String) {
    val wanted = selectedWords(selected).trim().take(200)
    val shown = model.inSight().toSet()
    val all = if (wanted.isEmpty()) emptyList() else view.lines.filterIsInstance<Line.Block>().flatMap { line -> occurrences(line.block.plainText, wanted).map { line to it } }
    val found = all.filter { (line) -> line.key in shown }.ifEmpty { all.takeLast(1) }
    if (found.isEmpty()) return navigator.toast(say(R.string.thread_select_words_of_an_answer_first))
    if (graph.prefs[dev.mako.vita.code.data.DevicePrefs.readAloud].provider == "off") return navigator.toast(say(R.string.thread_choose_a_voice_for_reading_aloud))
    fun read(line: Line.Block, at: Int) {
        val text = model.markdownOf(line.messageId) ?: return
        graph.aloud.attach(this)
        graph.aloud.startAt(line.messageId, text, line.block, at)
    }
    found.singleOrNull()?.let { (line, at) -> return read(line, at) }
    choose(say(R.string.thread_which_one), found.map { (line, at) -> Action(around(line.block.plainText, at, wanted.length).replace(white, " ")) { read(line, at) } })
}

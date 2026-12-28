package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.replaceReferences

/** Words that are left alone, and the ones between them. Where no spaces are written each letter counts as a word. */
private val word = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]|[^\\s\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]+")

/** Two long texts with nothing in common are not compared word by word. */
private const val MostPairs = 1_000_000

/** Which words of [from] went and which of [to] came, as places in the two. Words beside each other are one place. */
internal fun changedWords(from: String, to: String): Pair<List<IntRange>, List<IntRange>> {
    val old = word.findAll(from).toList()
    val new = word.findAll(to).toList()
    var head = 0
    while (head < old.size && head < new.size && old[head].value == new[head].value) head++
    var tail = 0
    while (tail < old.size - head && tail < new.size - head && old[old.size - 1 - tail].value == new[new.size - 1 - tail].value) tail++
    val a = old.subList(head, old.size - tail)
    val b = new.subList(head, new.size - tail)
    val stays = BooleanArray(a.size)
    val stood = BooleanArray(b.size)
    if (a.size.toLong() * b.size in 1..MostPairs) {
        // How many words the rest of both have in common, from each place on.
        val common = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) common[i][j] = if (a[i].value == b[j].value) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) when {
            a[i].value == b[j].value -> { stays[i++] = true; stood[j++] = true }
            common[i + 1][j] >= common[i][j + 1] -> i++
            else -> j++
        }
    }
    fun places(words: List<MatchResult>, kept: BooleanArray): List<IntRange> {
        val out = ArrayList<IntRange>()
        words.forEachIndexed { index, one ->
            if (kept[index]) return@forEachIndexed
            if (index > 0 && !kept[index - 1]) out[out.lastIndex] = out.last().first..one.range.last else out += one.range
        }
        return out
    }
    return places(a, stays) to places(b, stood)
}

/**
 * What the help with writing made of a message, beside what stood there. The message itself is not touched while this is
 * open: its files, its cursor and both ways to go on are as they were when it is closed.
 */
@Composable
internal fun ChangesSheet(original: String, suggested: String, onOriginal: () -> Unit, onApply: () -> Unit, close: () -> Unit, onGone: () -> Unit) {
    val colors = Vita.colors
    val gone by rememberUpdatedState(onGone)
    DisposableEffect(Unit) { onDispose { gone() } }
    var shown by rememberSaveable { mutableIntStateOf(1) }
    // A file is known by its name here, as it is in the message.
    val texts = remember(original, suggested) { listOf(original, suggested).map { text -> replaceReferences(text) { it.label } } }
    val changes = remember(texts) { changedWords(texts[0], texts[1]) }
    // Told apart without the color, too.
    val mark = if (shown == 0) SpanStyle(color = colors.rose, textDecoration = TextDecoration.LineThrough) else SpanStyle(color = colors.mint, textDecoration = TextDecoration.Underline)
    val words = remember(texts, changes, shown, colors) {
        buildAnnotatedString {
            append(texts[shown])
            (if (shown == 0) changes.first else changes.second).forEach { addStyle(mark, it.first, it.last + 1) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.composer_what_changed), Vita.type.title, Modifier.padding(horizontal = 24.dp).semantics { heading() })
        Segments(listOf(stringResource(R.string.composer_original), stringResource(R.string.composer_suggested)), shown, Modifier.padding(horizontal = 12.dp)) { shown = it }
        val scroll = rememberScrollState()
        SelectionContainer(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 420.dp).softEnds(colors.sheet, scroll).verticalScroll(scroll)) {
            BasicText(words, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Vita.type.body.copy(color = colors.ink))
        }
        ButtonPair(
            back = { place -> Button(stringResource(R.string.composer_use_original), place, Tone.Quiet) { close(); onOriginal() } },
            ahead = { place -> Button(stringResource(R.string.composer_use_suggestion), place) { close(); onApply() } },
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

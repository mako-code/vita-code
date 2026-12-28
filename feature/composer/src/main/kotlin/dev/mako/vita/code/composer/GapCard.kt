package dev.mako.vita.code.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.FieldWords
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.onItsOwn
import dev.mako.vita.protocol.plainComposerText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How long an answer is seen before the card goes on. The bar has arrived by then. */
private const val SeenMs = 260L
private const val RightMs = 110L

/** Lets [ms] pass by the clock of the screen, so that what is seen is what counts. */
private suspend fun seen(ms: Long) {
    val start = withFrameNanos { it }
    while (withFrameNanos { it } - start < ms * 1_000_000) Unit
}

/** What the card shows of one gap. It is the same for as long as somebody only types. */
private data class Asking(val question: String?, val answers: List<String>, val chosen: String?, val number: Int, val count: Int) {
    /** In the message it stands in the middle of a sentence, and here it is one. */
    val title: String? get() = question?.let(::onItsOwn)
}

/**
 * The gaps of one message on the card above it, one after the other. What is chosen or typed there changes the words
 * in the message at once, so there is nothing to confirm and nothing to lose.
 */
@Stable
internal class Filling(private val draft: Draft, private val graph: Graph, private val help: Help, val marks: Marks, private val words: FieldWords, /** Whether a keyboard is there or on its way. */ private val keyboard: () -> Boolean, private val scope: CoroutineScope) {
    val card = OverCard()
    var at by mutableIntStateOf(0)
        private set

    init { marks.front = { if (card.shown) at else -1 } }

    /** Room for an answer of one's own, for each gap. */
    private val own = HashMap<Int, Draft>()

    /** What the message said when the card last wrote in it. Anything else was written by the user, who then has the word. */
    private var wrote: String? = null

    /** The questions that Send has led to already. It leads to each only once. */
    private var led: Set<String?> = emptySet()
    private var next: Job? = null

    /** Whether the keyboard was open before the card was, and the gap whose own answer has the cursor, or -1. */
    private var before = false
    private var writes = -1

    fun open(index: Int) {
        if (index !in draft.gaps.indices) return
        next?.cancel()
        if (!card.shown) before = keyboard()
        if (!card.there) {
            own.clear()
            help.heard?.let { (gap, box) -> own[gap] = box }
        }
        wrote = draft.string
        at = index
        card.open { marks.place(at, words) }
    }

    /** A message has just arrived. The card comes with it, or it waits for a touch. */
    fun arrived(comes: Boolean) {
        led = emptySet()
        if (comes) draft.gaps.indexOfFirst { !it.answered }.let { if (it >= 0) open(it) }
    }

    /** The message goes, and with it all that was asked. */
    fun sent() {
        close()
        led = emptySet()
    }

    fun close() {
        next?.cancel()
        card.close()
    }

    /** Whether a press on Send is better used to ask. It is only once for each question, and nobody is ever held up twice. */
    fun asksFirst(): Boolean {
        val open = draft.gaps.withIndex().filter { it.value.open }
        if (open.all { it.value.question in led }) return false
        led = led + open.map { it.value.question }
        val first = open.first().index
        if (card.shown && at == first) reach?.invoke() else open(first)
        return true
    }

    /** Lets the user type into the card that is there. */
    var reach: (() -> Unit)? = null

    fun own(index: Int): Draft = own.getOrPut(index) {
        val gap = draft.gaps.getOrNull(index)
        val now = gap?.takeIf { it.answered }?.let { draft.string.substring(it.start, it.end) }.orEmpty()
        graph.drafts.scratch(if (now in gap?.answers.orEmpty()) "" else now, draft.key)
    }

    /** The gap whose answer somebody is still at, or -1. Left like that, it can be gone on with. */
    private var begun = -1

    /** Whoever closes the card, writes somewhere else or goes on is done with what they typed. */
    private fun done() {
        val index = begun
        begun = -1
        if (draft.gaps.getOrNull(index)?.taken == true) stands(index)?.let { draft.fill(index, it) }
    }

    private fun put(index: Int, words: String?, on: Boolean = false, half: Boolean = false) {
        val before = help.canUndo
        draft.gaps.getOrNull(index)?.let { help.answered(it, words) }
        if (words != stands(index)) marks.rewording.begin(index, on)
        // watch() can run as soon as the text is published. Record our edit first
        // so choosing an answer keeps the next question open and preserves Undo.
        Snapshot.withMutableSnapshot {
            draft.fill(index, words, taken = half)
            begun = if (half) index else -1
            wrote = draft.string
            if (before) help.wrote()
        }
    }

    fun typed(index: Int) {
        val gap = draft.gaps.getOrNull(index) ?: return
        val now = own(index).string.trim()
        val stands = stands(index).orEmpty()
        // Whoever goes on typing sees each letter at once. The first one takes the place of what stood there.
        if (now.isNotEmpty()) { if (now != stands || !gap.answered) put(index, now, on = gap.answered && (now.startsWith(stands) || stands.startsWith(now)), half = true) }
        else if (gap.answered && stands !in gap.answers) put(index, null)
    }

    /**
     * What is said into the card lands in the message, also when nobody waits for it: the card was closed, or the whole
     * chat was left. A recording that nobody could write down yet stays for another try.
     */
    private fun hearOut(dictation: Dictation, leaves: Boolean) {
        val index = at
        val box = own[index] ?: return
        fun goesOn() = dictation.draft === box && dictation.state != Dictation.State.Idle
        if (!goesOn() || help.heard?.second === box) return
        val asked = draft.gaps.getOrNull(index)?.question
        help.heard = index to box
        if (dictation.busy) dictation.finish()
        graph.scope.launch(Dispatchers.Main.immediate) {
            snapshotFlow { goesOn() }.first { !it }
            help.heard = null
            if (draft.gaps.getOrNull(index)?.question == asked) typed(index)
            if (!leaves && !card.shown) settle()
        }
    }

    /** Nobody goes back to what was answered here, unless some of it is still being written down. */
    private fun settle() {
        if (help.heard != null) return
        done()
        draft.settle()
    }

    private fun stands(index: Int): String? = draft.gaps.getOrNull(index)?.let { draft.string.substring(it.start, it.end) }

    /** Takes [answer]. On the one that stands there already it says that this is right, and there is no way for the bar to go. */
    fun choose(index: Int, answer: String) {
        val right = answer == stands(index)
        put(index, answer)
        own(index).let { if (it.string.isNotEmpty()) it.setText("") }
        next?.cancel()
        next = scope.launch { seen(if (right) RightMs else SeenMs); goOn() }
    }

    /** Whoever typed an answer is still typing, so the keyboard stays for a question that has nothing to choose from. */
    private var types = false

    /** Gives the message the cursor. */
    var write: () -> Unit = {}

    /** To the next gap that waits, in the order of the message and then from its start. After the last one the card goes. */
    fun goOn(typed: Boolean = false) {
        types = typed
        done()
        val gaps = draft.gaps
        val waits = ((at + 1..gaps.lastIndex) + (0 until at)).firstOrNull { !gaps[it].answered }
        if (waits != null) return go(waits)
        close()
        draft.text.edit { selection = TextRange(length) }
    }

    fun go(index: Int) {
        next?.cancel()
        done()
        at = index
    }

    private fun asking(index: Int): Asking? = draft.gaps.let { gaps ->
        val gap = gaps.getOrNull(index) ?: return null
        val stands = draft.string.substring(gap.start, gap.end)
        Asking(gap.question, gap.answers, stands.takeIf { !gap.open && it in gap.answers }, index + 1, gaps.size)
    }

    /** Closes the card as soon as somebody writes in the message itself. */
    suspend fun watch() = snapshotFlow { draft.string }.collect { if (card.shown && it != wrote) close() }

    @Composable
    fun Host() {
        val dictation = Dictation.of(LocalGraph.current)
        LaunchedEffect(this) { watch() }
        LaunchedEffect(this, card.there) { if (!card.there) settle() }
        val keys = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        // However the card closes, the keyboard goes back to how it was: to the message somebody wrote in, or away.
        LaunchedEffect(this, card.shown) {
            if (card.shown || writes < 0) return@LaunchedEffect
            if (before && keyboard()) write() else { focus.clearFocus(); keys?.hide() }
        }
        // Whoever leaves in the middle of an answer finds it as they left it, and can go on.
        DisposableEffect(this) { onDispose { close(); hearOut(dictation, leaves = true); if (help.heard == null) draft.settle() } }
        LaunchedEffect(this) {
            snapshotFlow { help.heard?.takeIf { (_, box) -> dictation.draft === box && (dictation.state as? Dictation.State.Failed)?.quiet == false } }
                .collect { if (it != null && !card.shown) open(it.first) }
        }
        if (!card.there) return
        // What is typed or said lands in the message at once.
        LaunchedEffect(this, at) { val index = at; snapshotFlow { own(index).string }.drop(1).collect { typed(index) } }
        LaunchedEffect(this, card.shown) { if (!card.shown) hearOut(dictation, leaves = false) }
        val now by remember(this) { derivedStateOf { asking(at) } }
        OverCardHost(card, now?.title ?: stringResource(R.string.composer_gap_what), 200.dp) {
            val aside = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
            AnimatedContent(
                at, contentAlignment = Alignment.BottomStart, label = "gap",
                transitionSpec = {
                    val ahead = if (targetState > initialState) aside else -aside
                    (HandedOver.come + slideInHorizontally(Springs.spatial()) { it / 8 * ahead }).togetherWith(HandedOver.leave + slideOutHorizontally(Springs.spatial()) { -it / 8 * ahead }).using(null)
                },
            ) { index ->
                val shown by remember(this@Filling, index) { derivedStateOf { asking(index) } }
                // It closes before it is empty, so what it shows stays until it is gone.
                val last = remember { arrayOf(shown) }
                shown?.let { last[0] = it }
                last[0]?.let { Asks(it, index, dictation) }
            }
        }
    }

    @Composable
    private fun Asks(asking: Asking, index: Int, dictation: Dictation) {
        val box = own(index)
        val place = remember { FocusRequester() }
        if (index == at) DisposableEffect(place) {
            val here = { runCatching { place.requestFocus() }; Unit }
            reach = here
            onDispose { if (reach === here) reach = null }
        }
        val keys = LocalSoftwareKeyboardController.current
        LaunchedEffect(index == at) {
            if (index != at) return@LaunchedEffect
            if (types && asking.answers.isEmpty()) runCatching { place.requestFocus() } else if (types && !before) keys?.hide()
            types = false
        }
        DisposableEffect(Unit) { onDispose { if (writes == index) writes = -1 } }
        val hears = dictation.busy && dictation.draft === box
        fun done() {
            if (hears) return dictation.finish { typed(index); goOn() }
            if (box.string.isBlank()) return
            typed(index)
            goOn(typed = true)
        }
        val scroll = rememberScrollState()
        val view = LocalView.current
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 20.dp, end = if (index > 0) 6.dp else 20.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (asking.count > 1) Text(stringResource(R.string.composer_of_2, asking.number, asking.count), Vita.type.small, color = Vita.colors.muted)
                    Text(asking.title ?: stringResource(R.string.composer_gap_what), Vita.type.title, Modifier.semantics { heading() })
                }
                if (index > 0) IconButton(Icons.Back, stringResource(R.string.composer_back), tint = Vita.colors.muted) { if (hears) dictation.finish { typed(index) }; go(index - 1) }
            }
            if (asking.answers.isNotEmpty()) BarRows(Modifier.weight(1f, fill = false).padding(top = 10.dp)) {
                Column(Modifier.softEnds(Vita.colors.sheet, scroll).verticalScroll(scroll)) {
                    asking.answers.forEach { answer ->
                        ThingRow(remember(answer) { onItsOwn(plainComposerText(answer)) }, modifier = Modifier.semantics { role = Role.RadioButton }, chosen = answer == asking.chosen) { if (hears) dictation.cancel(); Haptics.tick(view); choose(index, answer) }
                    }
                }
            }
            Answer(
                box, asking.title.orEmpty(), place, last = asking.number == asking.count, dictation, Modifier.padding(start = 8.dp, end = 8.dp, top = if (asking.answers.isEmpty()) 14.dp else 6.dp, bottom = 8.dp).heightIn(min = 48.dp).onFocusChanged { if (it.hasFocus) writes = index else if (writes == index) writes = -1 }, inset = 12.dp,
                hint = stringResource(if (asking.answers.isEmpty()) R.string.composer_your_answer else R.string.composer_something_else), onDone = { done() },
            ) { done() }
        }
    }
}

@Composable
internal fun rememberFilling(draft: Draft, help: Help, dock: DockShape): Filling {
    val scope = rememberCoroutineScope()
    val graph = LocalGraph.current
    val marks = rememberMarks(draft)
    return remember(draft, help, dock) { Filling(draft, graph, help, marks, dock.words, { dock.keyboardOpen }, scope) }
}

package dev.mako.vita.code.composer

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.handedOver
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.kit.cardGround
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.AgentQuestion
import dev.mako.vita.protocol.AgentQuestions
import dev.mako.vita.protocol.latelySeen

/** What the agent's last answer asks. [messageId] is that answer. */
@androidx.compose.runtime.Immutable
internal data class Asked(val messageId: String, val questions: List<AgentQuestion>)

/** Answers whose questions the user has put aside. They still stand in the conversation. */
private val putAside = latelySeen<String>(200)

/** The questions of one answer in the message box, and the card in which each is answered by itself. */
@Stable
internal class AnswerEach {
    val card = OverCard()
    var away by mutableStateOf(false)
        private set

    fun enter(messageId: String?) { away = messageId in putAside }

    fun putAside(messageId: String) {
        putAside.add(messageId)
        away = true
        card.close()
    }
}

/** Says that several things are asked. The whole line opens them. */
@Composable
internal fun QuestionsLine(asked: Asked, each: AnswerEach) {
    val origin = rememberOrigin(14.dp, 8.dp)
    val count = asked.questions.size
    Row(Modifier.fillMaxWidth().ruledOff().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            pluralStringResource(R.plurals.composer_questions_to_answer, count, count), Vita.type.label,
            Modifier.weight(1f).menuOrigin(origin).press { each.card.open(origin) }.heightIn(min = 48.dp).padding(start = DockText, end = 8.dp, top = 15.dp, bottom = 15.dp),
        )
        IconButton(Icons.Close, stringResource(R.string.composer_dismiss_3), tint = Vita.colors.faint) { each.putAside(asked.messageId) }
    }
}

/** Every question below the other, each with room for an answer. [onDone] gets them as one message. */
@Composable
internal fun AnswerCardHost(each: AnswerEach, asked: Asked?, thread: ThreadKey, onDone: (String) -> Unit) {
    val graph = LocalGraph.current
    // It closes before it is empty, so what it shows stays until it is gone.
    val last = remember { mutableStateOf(asked) }
    fun answers(of: Asked): List<Draft> = of.questions.indices.map { graph.drafts.open(Drafts.question(thread.environmentId, thread.threadId, of.messageId, "$it")) }
    LaunchedEffect(asked?.messageId) {
        val before = last.value
        if (before != null && before.messageId != asked?.messageId) each.card.close()
        if (asked != null) last.value = asked
        each.enter(asked?.messageId)
    }
    fun words(of: Asked) = AgentQuestions.message(of.questions, answers(of).map { it.string })
    // Whoever put the questions aside does not want what was typed for them back either.
    LaunchedEffect(each.away) { if (each.away && asked != null) graph.drafts.handedOver(thread.environmentId, thread.threadId, asked.messageId, words(asked)) }
    val shown = asked ?: last.value ?: return
    val dictation = remember(graph) { Dictation.of(graph) }
    val all = remember(shown.messageId) { answers(shown) }
    // Whoever closes it in the middle of a sentence keeps the words.
    LaunchedEffect(each.card.shown) { if (!each.card.shown && dictation.busy && all.any { it === dictation.draft }) dictation.finish() }
    val count = shown.questions.size
    // Said to a screen reader only: the line right below it says the same.
    val title = pluralStringResource(R.plurals.composer_questions_to_answer, count, count)
    OverCardHost(each.card, title, 240.dp) {
        Answers(shown.questions, all, dictation) {
            each.card.close()
            val whole = words(shown)
            graph.drafts.handedOver(thread.environmentId, thread.threadId, shown.messageId, whole)
            onDone(whole)
        }
    }
}

@Composable
private fun Answers(questions: List<AgentQuestion>, answers: List<Draft>, dictation: Dictation, onDone: () -> Unit) {
    val colors = Vita.colors
    val keyboard = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    val places = remember(answers) { answers.map { FocusRequester() } }
    val any by remember(answers) { derivedStateOf { answers.any { it.text.text.isNotBlank() } } }
    val hears = dictation.busy && answers.any { it === dictation.draft }
    fun done() {
        keyboard?.hide()
        if (hears) dictation.finish(onDone) else onDone()
    }
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().softEnds(colors.sheet, scroll).verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            questions.forEachIndexed { index, question ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(question.text, Vita.type.body)
                    question.about?.let { Text(it, Vita.type.small, color = colors.muted) }
                    Answer(answers[index], question.text, places[index], last = index == questions.lastIndex, dictation, Modifier.padding(top = 6.dp)) { places.getOrNull(index + 1)?.let { next -> runCatching { next.requestFocus() } } ?: if (any) done() else Unit }
                }
            }
        }
        Button(stringResource(R.string.composer_done_2), Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp), enabled = any || hears) { done() }
    }
}

/** Room for one answer, typed or spoken. The Return key leads on to the next one, and so does a check where it is [onDone] that takes the answer. */
@Composable
internal fun Answer(
    draft: Draft, question: String, place: FocusRequester, last: Boolean, dictation: Dictation, modifier: Modifier,
    hint: String = stringResource(R.string.composer_your_answer), /** How far the words stand from the edge of the box. */ inset: Dp = 14.dp, onDone: (() -> Unit)? = null, onNext: () -> Unit,
) {
    val colors = Vita.colors
    val next by rememberUpdatedState(onNext)
    val focus = LocalFocusManager.current
    val mine = dictation.busy && dictation.draft === draft
    val written by remember(draft) { derivedStateOf { draft.text.text.isNotBlank() } }
    Column(modifier.fillMaxWidth().cardGround(colors.lifted, Shapes.field)) {
        Row(Modifier.padding(start = inset, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                draft.text,
                Modifier.weight(1f).padding(vertical = 13.dp).focusRequester(place).semantics { contentDescription = "$hint. $question" }.onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    // An answer has no use for a Tab, and without it a real keyboard would never get out of here again.
                    if (key.keyCode == KeyEvent.KEYCODE_TAB) {
                        if (key.action == KeyEvent.ACTION_DOWN) focus.moveFocus(if (key.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                        return@onPreviewKeyEvent true
                    }
                    val goes = (key.keyCode == KeyEvent.KEYCODE_ENTER || key.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && !key.isShiftPressed
                    if (goes && key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) next()
                    goes
                },
                textStyle = Vita.type.body.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent), lineLimits = TextFieldLineLimits.MultiLine(1, 5),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true, imeAction = if (last) ImeAction.Done else ImeAction.Next),
                onKeyboardAction = { next() },
                decorator = { field ->
                    Box {
                        if (draft.text.text.isEmpty()) Text(hint, Vita.type.body, Modifier.clearAndSetSemantics { }, color = colors.faint, maxLines = 1)
                        field()
                    }
                },
            )
            // There is one microphone, so only one of them offers it while somebody speaks.
            if (written && !mine && onDone != null) IconButton(Icons.Check, stringResource(R.string.composer_done_2)) { onDone() }
            else if (mine || !dictation.busy) DictationButton(draft)
        }
        DictationStatus(draft)
    }
}

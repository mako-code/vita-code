package dev.mako.vita.code.composer

import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.ScriptedSmart
import dev.mako.vita.code.data.Smart
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.PolishState
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.polishButton
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.SetAside
import dev.mako.vita.protocol.Gap
import dev.mako.vita.protocol.Gapped
import dev.mako.vita.protocol.bracketsIn
import dev.mako.vita.protocol.looksEnglish
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.readGaps
import dev.mako.vita.protocol.setAside

/**
 * Writing help for one draft. It lives as long as the draft does and not as long as a screen, so help
 * that was asked for is there when the user comes back, and so is the way back to their own words.
 */
@Stable
internal class Help private constructor(private val draft: Draft, private val smart: Smart, private val thread: ThreadKey?) {
    /** What it looks like in the field. The user goes on writing whenever they like, and that ends the help. */
    val turn = PolishState { draft.string }.also { it.onInterrupted = { cancel() } }
    private val polishKey = "polish:${draft.key}"
    private val polish = smart.task(polishKey)
    private val reply = thread?.let { smart.task(draft.key) }
    /** Where the thread stands. */
    val catchUp = thread?.let { CatchingUp(smart, it) }
    private var tookPolish = polish.finished
    private var tookReply = 0
    private var aside: SetAside? = null
    private var raw = Gapped.None
    private var english = false

    /** Where the user had the cursor, or what they had selected, when their words went. */
    private var stood: TextRange? = null

    /** What the field held before, for as long as [written] still stands in it as it came. */
    private var before by mutableStateOf<Gapped?>(null)
    private var written by mutableStateOf("")

    /** What the user has answered to each question, for when it is asked again after they went back. */
    private val said = HashMap<String, String>()
    private var back = false

    /** An answer that was still being said when its card went: the number of its gap, and the box the words come into. */
    var heard by mutableStateOf<Pair<Int, Draft>?>(null)

    /** What has just been written leaves something to the user. Whoever asks for it sets it back. */
    var asks by mutableStateOf(false)
    private var refused = false

    /** Failures the user has put away. Each kind of help has its own, so that none brings an old one of the other back. */
    private var readPolish by mutableStateOf<String?>(null)
    private var readReply by mutableStateOf<String?>(null)

    /** Something was dictated, which is when polishing helps most. */
    /** Send was held too long for a tap and too short to polish. */
    var between by mutableStateOf(false)
    var offered by mutableStateOf(false)

    val polishing: Boolean get() = polish.running
    var writing by mutableStateOf(false)
        private set
    val busy: Boolean get() = polishing || writing
    val canUndo: Boolean get() = before != null && !busy && !turn.moving && draft.string == written
    /** The user's own words, while others stand in their place that say it differently. */
    val original: String? get() = before?.text?.takeIf { canUndo && it.isNotEmpty() && it != written }

    /** What was written for the user is taken over as it is, so there is no way back to offer any more. */
    fun accept() { before = null }

    /** What can be undone is a drafted reply. */
    val replied: Boolean get() = canUndo && before?.text.isNullOrEmpty()

    /** A message that was polished in the user's own language stands as it came. */
    val inOwnLanguage: Boolean get() = canUndo && !replied && !english && draft.gaps.isEmpty() && !looksEnglish(written)
    val error: String? get() = polish.error?.takeIf { it != readPolish } ?: reply?.error?.takeIf { it != readReply }

    /** Whether [error] says that the user can pick a computer that steps in, in the settings. */
    val inSettings: Boolean get() = if (polish.error?.takeIf { it != readPolish } != null) polish.inSettings else reply?.inSettings == true

    fun dismissError() {
        readPolish = polish.error
        readReply = reply?.error
    }

    fun startPolish(place: ComposerPlace, skills: Map<String, String>, models: Map<String, String>, english: Boolean = false, practice: ScriptedSmart? = null, style: dev.mako.vita.protocol.PolishStyle = dev.mako.vita.protocol.PolishStyle.Better) {
        if (busy) return
        begin()
        this.english = english
        raw = Gapped(draft.string, draft.gaps)
        stood = draft.text.selection
        // Rewording a message asks nobody again what they have said already.
        raw.gaps.forEach { gap -> if (gap.taken) gap.question?.let { said[it.lowercase()] = raw.text.substring(gap.start, gap.end) } }
        dismissError()
        readPolish = null
        before = null
        offered = false
        turn.start()
        val apart = setAside(raw.text, skills, models, raw.gaps).also { aside = it }
        val to = thread
        when {
            practice != null -> practice.practicePolish(polishKey, apart.text)
            to != null -> smart.polishReply(polishKey, apart.text, to, english, style)
            else -> smart.polishTask(polishKey, apart.text, place.environmentId, place.projectId, english, style)
        }
    }

    fun startReply() {
        val to = thread ?: return
        if (busy || !draft.blank) return
        begin()
        dismissError()
        readReply = null
        before = null
        writing = true
        refused = false
        turn.start()
        smart.draftReply(draft.key, to)
    }

    fun cancel() {
        if (polishing) smart.cancel(polishKey)
        if (writing) {
            smart.cancel(draft.key)
            refused = true
            writing = false
        }
        turn.stop()
    }

    suspend fun undo() {
        val own = before ?: return
        before = null
        back = true
        draft.ways -= How.Polished
        val place = stood.takeIf { own.text == raw.text }
        turn.undo {
            draft.setText(own)
            if (place != null && place.max <= draft.string.length) draft.text.edit { selection = place }
        }
    }

    /** Something new is written. Only whoever just went back is asked the same again. */
    private fun begin() {
        if (!back) said.clear()
        back = false
    }

    fun answered(gap: Gap, words: String?) {
        val question = gap.question?.lowercase() ?: return
        if (words == null) said -= question else said[question] = words
    }

    /** Another reply in place of the one that was drafted. */
    suspend fun again() {
        undo()
        startReply()
    }

    /** Puts a finished text into the field. */
    private fun put(text: Gapped, instead: Gapped) {
        draft.setText(text)
        text.gaps.forEachIndexed { index, gap -> said[gap.question?.lowercase()]?.let { draft.fill(index, it, taken = true) } }
        written = draft.string
        before = instead
    }

    /** The words were changed where they were left to the user. They count as what was written. */
    fun wrote() { written = draft.string }

    /** Lets [text] form in place of [instead]. False when the user has written something else meanwhile. */
    private suspend fun settle(text: Gapped, instead: Gapped, onPut: () -> Unit = {}): Boolean {
        if (draft.string != instead.text) return false
        val change = { put(text, instead); onPut() }
        val there = if (turn.busy) turn.arrive(change) else true.also { change() }
        asks = there && draft.string == written && draft.gaps.any { !it.answered }
        return there
    }

    suspend fun takePolish(say: (String) -> Unit) {
        if (!polish.running && polish.finished <= tookPolish && turn.busy && !writing) turn.stop()
        if (polish.running || polish.finished <= tookPolish) return
        val whole = (aside?.restore(polish.text) ?: polish.text).trimEnd().let { if (aside != null && it.endsWith(')')) "$it " else it }
        val text = readGaps(whole, polish.known + bracketsIn(raw.text))
        tookPolish = polish.finished
        if (text.text.isBlank()) return turn.stop()
        // Something else was put in while this was on its way, and it must not be lost.
        if (!settle(text, raw) { draft.ways += How.Polished }) {
            turn.stop()
            say(Language.resources.getString(R.string.composer_changed_meanwhile))
        }
    }

    suspend fun follow(running: Boolean, finished: Int, text: String) {
        if (!running) refused = false
        when {
            refused -> Unit
            // Begun somewhere else, and shown as if it was asked for here.
            running -> { readReply = null; if (!writing && draft.blank) { begin(); writing = true; turn.start() } }
            finished > tookReply -> {
                tookReply = finished
                writing = false
                if (text.isNotBlank() && draft.blank) settle(readGaps(text.trim(), reply?.known.orEmpty()), Gapped(draft.string)) else turn.stop()
            }
            writing -> { writing = false; turn.stop() }
        }
    }

    @Composable
    fun Follow(say: (String) -> Unit) {
        val tell by rememberUpdatedState(say)
        LaunchedEffect(this, polish.running, polish.finished) { takePolish(tell) }
        if (reply != null) LaunchedEffect(this) {
            snapshotFlow { Triple(reply.running, reply.finished, reply.text) }.collect { (running, finished, text) -> follow(running, finished, text) }
        }
    }

    companion object {
        fun of(draft: Draft, smart: Smart, thread: ThreadKey?): Help = synchronized(draft) { draft.help as? Help ?: Help(draft, smart, thread).also { draft.help = it } }
    }
}

/** The words of the help beside a message: why it did not work, or that it could help now. */
@Composable
internal fun HelpLines(help: Help, hint: Boolean, onHinted: () -> Unit, onPolish: () -> Unit, /** Writes it in English from now on. Null where nobody needs that. */ onEnglish: (() -> Unit)? = null, onOwnLanguage: () -> Unit = {}) {
    val error = help.error
    when {
        error != null && help.inSettings -> LocalNavigator.current.let { navigator ->
            StatusLine(error, stringResource(R.string.composer_settings), Vita.colors.rose, urgent = true, onDismiss = help::dismissError) { help.dismissError(); navigator.open(Route.Settings(WritingHelpPage)) }
        }
        error != null -> StatusLine(error, color = Vita.colors.rose, urgent = true, onDismiss = help::dismissError)
        help.between -> StatusLine(stringResource(R.string.composer_neither), color = Vita.colors.ink)
        onEnglish != null && help.inOwnLanguage -> StatusLine(stringResource(R.string.composer_in_english_offer), stringResource(R.string.composer_in_english), onDismiss = onOwnLanguage) { onEnglish() }
        help.offered -> StatusLine(stringResource(R.string.composer_polish_what_you_said), stringResource(R.string.composer_polish), onDismiss = { help.offered = false }) { onPolish() }
        hint -> StatusLine(stringResource(R.string.composer_hold_send_hint), onDismiss = onHinted)
    }
}

/** The settings page on which the user picks the computer that steps in. */
internal const val WritingHelpPage = "writing-help"

/** The way back to one's own words, for as long as the new ones stand as they came. A drafted reply can also be written once more. */
@Composable
internal fun AfterHelp(replied: Boolean, onUndo: () -> Unit, /** Shows what became of the user's words. Null where they had none, or nothing changed. */ onChanges: (() -> Unit)? = null, onAgain: () -> Unit) = Row {
    if (onChanges != null) DockGlyph(Icons.Compare, stringResource(R.string.composer_show_changes), tint = Vita.colors.ink) { onChanges() }
    if (replied) DockGlyph(Icons.Refresh, stringResource(R.string.composer_write_again), tint = Vita.colors.ink) { onAgain() }
    DockGlyph(ComposerIcons.Undo, stringResource(R.string.composer_undo), tint = Vita.colors.ink) { onUndo() }
}

/** What a message can do to an agent at work, and which of it a tap does. */
internal class Steering(val byDefault: Boolean, val possible: Boolean)

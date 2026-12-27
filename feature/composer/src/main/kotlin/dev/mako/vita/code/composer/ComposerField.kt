package dev.mako.vita.code.composer

import androidx.compose.ui.graphics.graphicsLayer
import dev.mako.vita.code.ui.dock.LocalLift
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import dev.mako.vita.code.ui.dock.FieldWords
import dev.mako.vita.code.ui.PolishState
import dev.mako.vita.code.ui.polishText
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.contentDataType
import android.content.ClipData
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.ReturnKey
import dev.mako.vita.code.ui.runsOut
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.ComposerClip
import dev.mako.vita.protocol.ComposerToken
import dev.mako.vita.protocol.Gap
import dev.mako.vita.protocol.TextEdit
import dev.mako.vita.protocol.doubled
import dev.mako.vita.protocol.wholeGaps
import dev.mako.vita.protocol.clipHtml
import dev.mako.vita.protocol.composerTokens
import dev.mako.vita.protocol.encodeClip
import dev.mako.vita.protocol.referencedRecords
import dev.mako.vita.protocol.replaceReferences
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.wholeChips
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.JsonObject

/**
 * Finds the chips in a message and remembers them until it changes. Input, output, drawing and
 * touch all ask, several times a frame.
 */
@Stable
internal class Chips(skills: Map<String, String> = emptyMap(), models: Map<String, String> = emptyMap()) {
    private var skills by mutableStateOf(skills)
    private var models by mutableStateOf(models)

    /** Takes other names for what a message can refer to. */
    fun know(skills: Map<String, String>, models: Map<String, String>) {
        if (skills == this.skills && models == this.models) return
        this.skills = skills
        this.models = models
        synchronized(this) { text = null }
    }

    private var text: String? = null
    private var found: List<ComposerToken> = emptyList()

    @Synchronized
    fun of(next: CharSequence): List<ComposerToken> {
        val string = next.toString()
        if (string != text) {
            found = composerTokens(string, skills, models)
            text = string
        }
        return found
    }
}

/** A chip as it stands in the shown text, which is shorter than the text behind it. */
private class Shown(val token: ComposerToken, val look: ChipLook, val start: Int, val end: Int)

/** Room for the icon, which is drawn to fill it. It grows with the text, and the icon with it. */
private const val IconRoom = "\u00a0\u00a0\u00a0\u00a0\u00a0"
private const val Tail = "\u00a0"

private class ChipOutput(private val chips: Chips, private val records: () -> List<JsonObject>, private val gaps: (String) -> List<Gap>, private val colors: VitaColors) : OutputTransformation {
    var shown: List<Shown> = emptyList()
        private set

    /** Ends of what is shown longer or shorter than it is, in the text behind it, and how far everything after each has moved. */
    private var moved: List<Pair<Int, Int>> = emptyList()

    /** Where the place [index] of the text behind it stands in the one that is shown. */
    fun shownAt(index: Int): Int = index + (moved.lastOrNull { it.first <= index }?.second ?: 0)

    override fun TextFieldBuffer.transformOutput() {
        val text = asCharSequence().toString()
        val open = gaps(text).filter { it.open }
        val tokens = chips.of(text)
        // A sentence that ends with an open question would end twice.
        val doubled = open.map { it.end }.filter { at -> doubled(text, at) && tokens.none { at in it.start until it.end } }
        val next = ArrayList<Shown>(tokens.size)
        val moves = ArrayList<Pair<Int, Int>>(tokens.size + doubled.size)
        val byId = if (tokens.isEmpty()) emptyMap() else records().associateBy { it["contextId"].str() }
        var shift = 0
        for (at in (tokens.map { it.start } + doubled).sorted()) {
            val token = tokens.firstOrNull { it.start == at }
            if (token == null) {
                replace(at + shift, at + shift + 1, "")
                shift--
                moves += at + 1 to shift
                continue
            }
            val look = chipLook(token, byId[token.contextId], colors)
            val label = IconRoom + look.label.replace(' ', '\u00a0') + Tail
            val start = token.start + shift
            replace(start, token.end + shift, label)
            addStyle(SpanStyle(color = look.color ?: colors.ink), start, start + label.length)
            next += Shown(token, look, start, start + label.length)
            shift += label.length - (token.end - token.start)
            moves += token.end to shift
        }
        shown = next
        moved = moves
        // What nobody has answered is no word of the message yet.
        for (gap in open) addStyle(SpanStyle(color = colors.muted), shownAt(gap.start), shownAt(gap.end))
    }
}

/** Android tells us which text was replaced. Inferring that from a common prefix can
 * turn a replacement of "@one " by "@two" into a partial deletion of the first chip. */
private fun TextFieldBuffer.keepWhole(draft: Draft, chips: Chips) {
    if (changes.changeCount == 0) return
    val before = originalText.toString()
    val tokens = chips.of(before)
    val gaps = draft.gapsIn(before)
    if (tokens.isEmpty() && gaps.isEmpty()) return
    val edit = if (changes.changeCount == 1) {
        val old = changes.getOriginalRange(0)
        // A whole-field replacement cannot leave a partial chip or question behind.
        if (old.min == 0 && old.max == before.length) return
        val now = changes.getRange(0)
        val change = TextEdit(old.min, old.max, asCharSequence().substring(now.min, now.max))
        val expanded = wholeChips(change, tokens)
        wholeGaps(expanded ?: change, gaps) ?: expanded
    } else {
        // An IME may batch disjoint edits. Preserve the unchanged text between them.
        val after = asCharSequence().toString()
        val expanded = wholeChips(before, after, tokens)
        if (expanded == null) wholeGaps(before, after, gaps) else wholeGaps(expanded, gaps) ?: expanded
    } ?: return
    replace(0, length, before.replaceRange(edit.start, edit.end, edit.insert))
    placeCursorBeforeCharAt(edit.start + edit.insert.length)
}

/** Something put into the message that is more than typed text. */
internal class Paste(val uris: List<android.net.Uri>, val text: String?, val html: String?, val plain: Boolean)

/**
 * The message itself. The text field holds the exact text that is sent, and chips are only how some
 * stretches of it are shown.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ComposerField(
    draft: Draft,
    chips: Chips,
    placeholder: String,
    source: Pair<String, String?>,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    maxLines: Int = 5,
    style: TextStyle = Vita.type.body,
    returnKey: ReturnKey = ReturnKey.Send,
    placeholderLines: Int = 1,
    /** Whether [placeholder] is written into the empty field. Else it is only its name. */
    asks: Boolean = true,
    scroll: ScrollState = rememberScrollState(),
    /** Returns true when it took the paste over. */
    onPaste: (Paste) -> Boolean = { false },
    onSubmit: (opposite: Boolean) -> Unit = {},
    onChip: (ComposerToken) -> Unit = {},
    onAcceptSuggestion: (() -> Boolean)? = null,
    onRecall: ((older: Boolean) -> Boolean)? = null,
    onMenuKey: ((MenuKey) -> Boolean)? = null,
    onLongDraft: ((Boolean) -> Unit)? = null,
    /** Lets the text become another one before the eyes of the user. */
    turn: PolishState? = null,
    words: FieldWords? = null,
    /** What the message leaves to the user, and what a touch on it does. */
    marks: Marks? = null,
    onGap: (Int) -> Unit = {},
) {
    val colors = Vita.colors
    val output = remember(chips, draft, marks, colors) { ChipOutput(chips, { draft.records }, { if (marks == null) emptyList() else draft.gapsIn(it) }, colors) }
    val light = Vita.light
    var layout by remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    if (onLongDraft != null) {
        val report by rememberUpdatedState(onLongDraft)
        LaunchedEffect(draft) {
            // Count rendered lines, including wrapping at the current width and font scale.
            snapshotFlow { (layout?.invoke()?.lineCount ?: 0) >= 5 }.collect { report(it) }
        }
    }
    val paste by rememberUpdatedState(onPaste)
    val submit by rememberUpdatedState(onSubmit)
    val tap by rememberUpdatedState(onChip)
    val open by rememberUpdatedState(onGap)
    // Every change of the text by itself, before the next one makes both look like one that lies over all between them.
    LaunchedEffect(draft) { snapshotFlow { draft.string }.collect { draft.follow() } }
    val accept by rememberUpdatedState(onAcceptSuggestion)
    val recall by rememberUpdatedState(onRecall)
    val menuKey by rememberUpdatedState(onMenuKey)
    // The shortcut and the paste it causes arrive separately.
    val asText = remember { booleanArrayOf(false) }
    val system = LocalClipboard.current
    val clipboard = remember(system, draft, source) { if (system is AndroidClipboard) ChipClipboard(system, draft, source) else system }
    val receiver = remember {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                val clip = transferableContent.clipEntry.clipData
                val uris = ArrayList<android.net.Uri>()
                var html: String? = null
                val text = StringBuilder()
                for (index in 0 until clip.itemCount) {
                    val item = clip.getItemAt(index)
                    item.uri?.let { uris += it }
                    html = html ?: item.htmlText
                    if (item.uri == null) item.text?.let { text.append(it) }
                }
                val plain = asText[0].also { asText[0] = false }
                return if (paste(Paste(uris, text.toString().ifEmpty { null }, html, plain))) null else transferableContent
            }
        }
    }
    val icons = remember { HashMap<String, Path>() }
    // How wide it is, for a text that stands at its right.
    val wide = remember { intArrayOf(0) }
    val lift = LocalLift.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun aside(text: TextLayoutResult, room: Int): Float = if (rtl) (room - text.size.width).coerceAtLeast(0).toFloat() else 0f
    if (marks != null) SideEffect {
        marks.shownAt = { output.shownAt(it) }
        marks.rewording.look = { index -> layout?.invoke()?.let { text ->
            val painted = marks.painted(text)
            val all = output.shown
            marks.words(index)?.let { words -> Look(text, words, scroll.value, minOf(text.size.height, scroll.viewportSize.takeIf { it > 0 } ?: text.size.height), aside(text, wide[0])) { painted.forEach { mark(it, light) }; chips(text, all, icons, colors.ink) } }
        } }
    }
    // What the card is about is in sight, however long the message is.
    if (marks != null) LaunchedEffect(marks, scroll) {
        snapshotFlow { marks.front() }.collectLatest { index ->
            val line = layout?.invoke()?.let { marks.lines(index, it) }?.firstOrNull() ?: return@collectLatest
            val room = line.height
            if (line.top - room < scroll.value) scroll.animateScrollTo((line.top - room).toInt().coerceAtLeast(0), Springs.spatial())
            else if (line.bottom + room > scroll.value + scroll.viewportSize) scroll.animateScrollTo((line.bottom + room - scroll.viewportSize).toInt(), Springs.spatial())
        }
    }
    if (words != null) SideEffect {
        words.layout = { layout?.invoke() }
        words.scrolled = { scroll.value }
        words.aside = { layout?.invoke()?.let { aside(it, wide[0]) } ?: 0f }
        words.under = {
            val text = layout?.invoke()
            val painted = text?.let { marks?.painted(it) }.orEmpty()
            val all = output.shown;
            { seen -> painted.forEach { mark(Mark(it.line, it.strength * seen, it.open), light) }; if (text != null) chips(text, all, icons, colors.ink, seen) }
        }
    }
    if (turn != null) DisposableEffect(turn, scroll) {
        val field = Any()
        turn.shown(field, { layout?.invoke() }, { scroll.value })
        onDispose { turn.gone(field) }
    }
    CompositionLocalProvider(LocalClipboard provides clipboard) {
        BasicTextField(
            state = draft.text,
            modifier = modifier
                .semantics { contentDescription = placeholder; contentDataType = ContentDataType.None }
                .contentReceiver(receiver)
                .onPreviewKeyEvent { event ->
                    if (event.pasteAsText()) asText[0] = true
                    val enter = event.hardwareReturn(returnKey)
                    val key = event.menuKey(enter)
                    if (key != null && menuKey?.invoke(key) == true) return@onPreviewKeyEvent true
                    when (enter) {
                        ReturnPress.Swallow -> true
                        ReturnPress.Send -> { submit(false); true }
                        ReturnPress.SendOpposite -> { submit(true); true }
                        ReturnPress.NewLine -> { draft.insert("\n", spaced = false); true }
                        null -> event.recallKey()?.let { recall?.invoke(it) } ?: false
                    }
                }
                .pointerInput(output) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val result = layout?.invoke() ?: return@awaitEachGesture
                        val at = down.position + Offset(-aside(result, size.width), scroll.value.toFloat())
                        val gap = marks?.under(at, result, 10.dp.toPx())
                        val hit = if (gap != null) null else output.shown.firstOrNull { chip -> result.chipRects(chip).any { it.contains(at) } } ?: return@awaitEachGesture
                        val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                        if (up.uptimeMillis - down.uptimeMillis > viewConfiguration.longPressTimeoutMillis) return@awaitEachGesture
                        up.consume()
                        if (gap != null) open(gap) else if (hit != null) tap(hit.token)
                    }
                },
            readOnly = readOnly,
            inputTransformation = remember(chips, draft) {
                InputTransformation {
                    val before = originalText
                    val grown = asCharSequence()
                    if (before.isEmpty() && (grown.toString() == " " || grown.toString() == "\u3000") && accept?.invoke() == true) {
                        revertAllChanges()
                        return@InputTransformation
                    }
                    keepWhole(draft, chips)
                }
            },
            outputTransformation = output,
            textStyle = style.copy(color = colors.ink),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true),
            lineLimits = TextFieldLineLimits.MultiLine(1, maxLines),
            onTextLayout = { layout = it },
            cursorBrush = SolidColor(if (turn?.moving == true) Color.Transparent else colors.accent),
            scrollState = scroll,
            decorator = { field ->
                Box(
                    Modifier.runsOut(16.dp, { scroll.value.toFloat() }, { if (scroll.maxValue == Int.MAX_VALUE) 0f else (scroll.maxValue - scroll.value).toFloat() }).then(if (turn != null) Modifier.polishText(turn) else Modifier).then(if (marks != null) with(marks.rewording) { Modifier.moves(words) } else Modifier).then(if (words != null) Modifier.onPlaced { words.at = it } else Modifier).onSizeChanged { wide[0] = it.width }.clipToBounds().drawBehind {
                        // Asked for first, also without chips: it is what makes this draw again once there is one.
                        val result = layout?.invoke() ?: return@drawBehind
                        translate(aside(result, size.width.toInt()), -scroll.value.toFloat()) {
                            if (marks != null) with(marks) { draw(result, light) }
                            chips(result, output.shown, icons, colors.ink)
                        }
                    },
                ) {
                    if (asks && draft.text.text.isEmpty()) {
                        dev.mako.vita.code.ui.Text(placeholder, style, Modifier.graphicsLayer { alpha = lift.clear }, color = colors.faint, maxLines = placeholderLines)
                    }
                    field()
                }
            },
        )
    }
}

/** The ground and the icon of each chip, under its words. */
private fun DrawScope.chips(result: TextLayoutResult, shown: List<Shown>, icons: MutableMap<String, Path>, ink: Color, seen: Float = 1f) {
    for (chip in shown) {
        if (chip.end > result.layoutInput.text.length) continue
        val tint = chip.look.color ?: ink
        result.chipRects(chip).forEach { drawRoundRect(tint, it.topLeft, it.size, CornerRadius(8.dp.toPx()), alpha = 0.09f * seen) }
        val box = result.getBoundingBox(chip.start)
        val icon = icons.getOrPut(chip.look.icon) { PathParser().parsePathString(chip.look.icon).toPath() }
        val room = result.getBoundingBox(chip.start + IconRoom.length - 1).right - box.left
        val side = room * 0.62f
        translate(box.left + (room - side) / 2, box.center.y - side / 2) {
            scale(side / 24f, pivot = Offset.Zero) { drawPath(icon, tint, seen, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
    }
}

/** One rectangle a line, so a chip that wraps still looks like one thing. */
private fun TextLayoutResult.chipRects(chip: Shown): List<Rect> {
    if (chip.end > layoutInput.text.length || chip.start >= chip.end) return emptyList()
    val first = getLineForOffset(chip.start)
    val last = getLineForOffset(chip.end - 1)
    return (first..last).map { line ->
        val from = maxOf(chip.start, getLineStart(line))
        val to = minOf(chip.end, getLineEnd(line)) - 1
        val a = getBoundingBox(from)
        val b = getBoundingBox(to.coerceAtLeast(from))
        val inset = (getLineBottom(line) - getLineTop(line)) * 0.07f
        Rect(Offset(minOf(a.left, b.left), getLineTop(line) + inset), Size(maxOf(a.right, b.right) - minOf(a.left, b.left), getLineBottom(line) - getLineTop(line) - inset * 2))
    }
}

internal enum class MenuKey { Up, Down, Tab, Enter, Escape }

private fun KeyEvent.menuKey(enter: ReturnPress?): MenuKey? {
    val key = nativeKeyEvent
    if (key.action != AndroidKeyEvent.ACTION_DOWN || key.isCtrlPressed || key.isShiftPressed || key.isAltPressed || key.isMetaPressed) return null
    return when (key.keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_UP -> MenuKey.Up
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> MenuKey.Down
        AndroidKeyEvent.KEYCODE_ESCAPE -> MenuKey.Escape
        AndroidKeyEvent.KEYCODE_TAB -> if (key.repeatCount == 0) MenuKey.Tab else null
        else -> if (enter == ReturnPress.Send) MenuKey.Enter else null
    }
}

private enum class ReturnPress { Send, SendOpposite, NewLine, Swallow }

/** On-screen keyboards send Return too, and there it always means a new line. */
private fun KeyEvent.hardwareReturn(setting: ReturnKey): ReturnPress? {
    val key = nativeKeyEvent
    if (key.keyCode != AndroidKeyEvent.KEYCODE_ENTER && key.keyCode != AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) return null
    val device = key.device ?: return null
    if (device.isVirtual || device.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC || key.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD) return null
    if (key.action != AndroidKeyEvent.ACTION_DOWN) return ReturnPress.Swallow
    val other = key.isAltPressed || key.isMetaPressed
    val press = when (setting) {
        ReturnKey.Send -> when {
            key.isCtrlPressed && !key.isShiftPressed && !other -> ReturnPress.SendOpposite
            !key.isCtrlPressed && !key.isShiftPressed && !other -> ReturnPress.Send
            else -> ReturnPress.NewLine
        }
        ReturnKey.NewLine -> when {
            key.isCtrlPressed && !other -> if (key.isShiftPressed) ReturnPress.SendOpposite else ReturnPress.Send
            else -> ReturnPress.NewLine
        }
    }
    return if (key.repeatCount > 0 && press != ReturnPress.NewLine) ReturnPress.Swallow else press
}

private fun KeyEvent.pasteAsText(): Boolean =
    nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN && nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_V && nativeKeyEvent.isCtrlPressed && nativeKeyEvent.isShiftPressed

/** True for up, false for down, null for every other key. */
private fun KeyEvent.recallKey(): Boolean? = when {
    nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN || nativeKeyEvent.isShiftPressed || nativeKeyEvent.isCtrlPressed || nativeKeyEvent.isAltPressed -> null
    nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP -> true
    nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN -> false
    else -> null
}

/**
 * Copies what a selection means instead of what it shows. Another composer gets the chips back, and
 * every other app gets the text. The menu over a selection only takes an [AndroidClipboard].
 */
private class ChipClipboard(private val system: AndroidClipboard, private val draft: Draft, private val source: Pair<String, String?>) : AndroidClipboard by system {
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val selection = draft.text.selection
        val text = draft.text.text
        if (clipEntry == null || selection.collapsed || selection.max > text.length) return system.setClipEntry(clipEntry)
        val copied = text.substring(selection.min, selection.max)
        val records = referencedRecords(copied, draft.records)
        val fragment = if (records.isEmpty()) null else encodeClip(ComposerClip(source.first, source.second, records))
        val clip = if (fragment == null) ClipData.newPlainText("Message", copied) else ClipData.newHtmlText("Message", copied, clipHtml(replaceReferences(copied) { it.label }, fragment))
        system.setClipEntry(clip.toClipEntry())
    }
}

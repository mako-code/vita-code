package dev.mako.vita.code.live.browser

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import dev.mako.vita.protocol.portOf
import dev.mako.vita.code.live.FoldingBar
import dev.mako.vita.code.live.BarWords
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.R
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LiveWords
import dev.mako.vita.protocol.hostOf

/**
 * The browser's part of the bar. While the page is read it shrinks to a line with the page's host, and a tap
 * on that brings the rest back. What the page asks for opens the bar upwards, see [Asked]. For a page of a computer's
 * localhost [machine] is the computer's name, and [linked] whether it can be reached.
 */
@Composable
internal fun BrowserBar(
    url: String,
    expanded: Boolean,
    onExpand: () -> Unit,
    editable: Boolean,
    canGoBack: Boolean,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    onEditing: (Boolean) -> Unit = {},
    machine: String? = null,
    linked: Boolean = true,
    /** Shows the agent what is on the page. */
    onShow: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val open = animateFloatAsState(if (expanded) 1f else 0f, Springs.settle(), label = "browser bar")
    FoldingBar(
        open, expanded, stringResource(R.string.live_show_browser_controls), onExpand, modifier,
        line = { Site(url, machine, linked, Vita.type.small, Vita.colors.muted, Modifier.padding(horizontal = 24.dp)) { LiveWords.current.newTab() } },
    ) {
        Line(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 8.dp),
            before = {
                IconButton(Icons.Close, stringResource(R.string.live_close_browser), enabled = expanded, onClick = onClose)
                if (canGoBack) IconButton(Icons.Back, stringResource(R.string.live_back), enabled = editable && expanded, onClick = onBack)
            },
            after = {
                IconButton(Icons.Refresh, stringResource(R.string.live_reload), enabled = editable && expanded, onClick = onReload)
                if (onShow != null) IconButton(Icons.AddToMessage, stringResource(R.string.live_show_agent), enabled = expanded, onClick = onShow)
                trailing()
            },
        ) { Address(url, machine, linked, editable && expanded, onSubmit, onEditing, Modifier.fillMaxWidth()) }
    }
}

/**
 * Whose page this is. A long host loses its beginning, since its end says who it belongs to. A page of a [machine]'s
 * localhost has the machine and the port instead, and a point that says whether the machine is there.
 */
@Composable
private fun Site(url: String, machine: String?, linked: Boolean, style: TextStyle, color: Color, modifier: Modifier = Modifier, empty: @Composable () -> String) {
    val port = portOf(url)
    if (machine == null || port == null) {
        BasicText(hostOf(url).ifEmpty { empty() }, modifier, style.copy(color = color, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.StartEllipsis)
        return
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (linked) Vita.colors.mint else Vita.colors.faint, CircleShape))
        Text(machine, style, Modifier.padding(start = 8.dp).weight(1f, fill = false), color = color, maxLines = 1)
        // The port tells two pages of one computer apart, so a long name makes room for it.
        Text(" · $port", style, color = color, maxLines = 1)
    }
}

/** Something the page wants to know, above the address in the same bar. The bar grows for it and closes over it again. */
@Composable
internal fun <T : Any> ColumnScope.Asked(what: T?, scrolls: Boolean = true, content: @Composable (T) -> Unit) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (what != null) last[0] = what
    // Measure the address and control row first. Only the question can scroll.
    AnimatedVisibility(what != null, modifier = if (scrolls) Modifier.weight(1f, fill = false) else Modifier, enter = expandVertically(Springs.settle()) + fadeIn(), exit = shrinkVertically(Springs.settle()) + fadeOut()) {
        val line = Vita.colors.line
        @Suppress("UNCHECKED_CAST")
        Box(Modifier.drawBehind { drawLine(line, Offset(20.dp.toPx(), size.height), Offset(size.width - 20.dp.toPx(), size.height), 0.75.dp.toPx()) }) { (last[0] as T?)?.let { content(it) } }
    }
}

/** The address between the buttons, or above them where they leave it too little room. */
@Composable
private fun Line(modifier: Modifier, before: @Composable RowScope.() -> Unit, after: @Composable RowScope.() -> Unit, address: @Composable () -> Unit) = Layout(
    { Row(content = before); address(); Row(content = after) }, modifier,
) { (first, middle, last), constraints ->
    val width = constraints.maxWidth
    val start = first.measure(Constraints(maxWidth = width))
    val end = last.measure(Constraints(maxWidth = width))
    val rest = width - start.width - end.width
    val beside = rest >= LeastAddress.roundToPx()
    val field = middle.measure(Constraints.fixedWidth(if (beside) rest else width))
    val buttons = maxOf(start.height, end.height)
    val content = if (beside) maxOf(buttons, field.height) else field.height + buttons
    val height = maxOf(constraints.minHeight, content)
    layout(width, height) {
        val top = (height - content) / 2
        val row = if (beside) top + (content - buttons) / 2 else top + field.height
        start.placeRelative(0, row)
        end.placeRelative(width - end.width, row)
        field.placeRelative(if (beside) start.width else 0, if (beside) top + (content - field.height) / 2 else top)
    }
}

private val LeastAddress = 96.dp

/** Shows only the host until it is touched, then the whole address, ready to be replaced. */
@Composable
private fun Address(url: String, machine: String?, linked: Boolean, editable: Boolean, onSubmit: (String) -> Unit, onEditing: (Boolean) -> Unit, modifier: Modifier) {
    var editing by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    LaunchedEffect(editable) { if (!editable && editing) manager.clearFocus() }
    if (!editing) {
        val spoken = if (url.isEmpty()) stringResource(R.string.live_address_empty) else if (machine == null) stringResource(R.string.live_address_is, url) else stringResource(R.string.live_address_on, url, machine)
        val away = if (machine == null || linked) null else stringResource(R.string.live_not_connected, machine)
        Box(
            modifier.press(editable) {
                value = TextFieldValue(url, TextRange(0, url.length))
                editing = true
            }.semantics { contentDescription = spoken; if (away != null) stateDescription = away }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            BarWords {
                Site(url, machine, linked, Vita.type.label, if (editable) Vita.colors.ink else Vita.colors.muted) { stringResource(R.string.live_enter_address) }
            }
        }
        return
    }
    val name = stringResource(R.string.live_address)
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value, { value = it },
        modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp).focusRequester(focus)
            .semantics { contentDescription = name }
            .onFocusChanged {
                if (it.isFocused) {
                    focused = true
                    onEditing(true)
                } else if (focused) {
                    focused = false
                    editing = false
                    onEditing(false)
                }
            },
        textStyle = Vita.type.row.copy(color = Vita.colors.ink), cursorBrush = SolidColor(Vita.colors.accent), singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = {
            onSubmit(value.text)
            manager.clearFocus()
        }),
        decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { field() } },
    )
}

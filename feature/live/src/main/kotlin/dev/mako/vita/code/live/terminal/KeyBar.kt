package dev.mako.vita.code.live.terminal

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import dev.mako.vita.code.live.BarWords
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import dev.mako.vita.code.ui.motion.Springs
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.LiveIcons
import dev.mako.vita.code.live.R
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HostPlatform
import dev.mako.vita.protocol.TerminalKey
import dev.mako.vita.protocol.TerminalModifier
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Cap = Squircle(14.dp)

/**
 * The keys a shell needs and a phone keyboard lacks. They fill the bar whether the keyboard is up or not, since
 * stopping a program or calling up the last command takes no typing. [onFold] puts them away to read.
 */
@Composable
internal fun KeyBar(
    host: HostPlatform,
    held: TerminalModifier?,
    typing: Boolean,
    onHold: (TerminalModifier) -> Unit,
    onKey: (String) -> Unit,
    onClear: () -> Unit,
    onPaste: () -> Unit,
    onAttach: () -> Unit,
    onKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
    onFold: (() -> Unit)? = null,
) {
    @Composable fun Tools() {
        Key(null, stringResource(R.string.live_attach_output), icon = LiveIcons.Quote, onClick = onAttach)
        Key(null, stringResource(R.string.live_paste), icon = LiveIcons.Paste, onClick = onPaste)
    }
    @Composable fun Fold() {
        if (onFold != null) Key(null, stringResource(R.string.live_hide_keys), icon = LiveIcons.Fold, onClick = onFold)
    }
    val ground = Vita.colors.sheet
    val line = Vita.colors.line
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        // Arrows take drags for the cursor. Keep some room to swipe the strip even with all four in sight.
        val narrow = maxWidth <= 48.dp * 7 + 9.dp
        // Where height is short there is width, so the key that gives the height back is always in sight there.
        val roomy = maxWidth > 48.dp * 8 + 9.dp
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .drawWithContent {
                        drawContent()
                        // Keys that go on beyond the edge run out before it.
                        val fade = 20.dp.toPx()
                        if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(listOf(ground.copy(alpha = 0f), ground), size.width - fade, size.width), Offset(size.width - fade, 0f), Size(fade, size.height))
                        if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(ground, ground.copy(alpha = 0f)), 0f, fade), size = Size(fade, size.height))
                    }
                    .horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Key(stringResource(R.string.live_key_esc), stringResource(R.string.live_key_esc_name)) { onKey("\u001b") }
                Key(stringResource(R.string.live_key_ctrl), stringResource(R.string.live_key_ctrl_name), held == TerminalModifier.Ctrl) { onHold(TerminalModifier.Ctrl) }
                if (host == HostPlatform.Mac) Key(stringResource(R.string.live_key_cmd), stringResource(R.string.live_key_cmd_name), held == TerminalModifier.Meta) { onHold(TerminalModifier.Meta) }
                else Key(stringResource(R.string.live_key_alt), stringResource(R.string.live_key_alt_name), held == TerminalModifier.Meta) { onHold(TerminalModifier.Meta) }
                Key(stringResource(R.string.live_key_tab), stringResource(R.string.live_key_tab_name)) { onKey("\t") }
                Arrow(TerminalKey.Up, LiveIcons.Up, stringResource(R.string.live_key_up_name), onKey)
                Arrow(TerminalKey.Down, LiveIcons.Down, stringResource(R.string.live_key_down_name), onKey)
                // Left stays left of right in every script, as on a keyboard.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row {
                        Arrow(TerminalKey.Left, LiveIcons.Left, stringResource(R.string.live_key_left_name), onKey)
                        Arrow(TerminalKey.Right, LiveIcons.Right, stringResource(R.string.live_key_right_name), onKey)
                    }
                }
                Key("/", stringResource(R.string.live_key_slash_name)) { onKey("/") }
                Key("-", stringResource(R.string.live_key_dash_name)) { onKey("-") }
                Key("|", stringResource(R.string.live_key_pipe_name)) { onKey("|") }
                Key("~", stringResource(R.string.live_key_tilde_name)) { onKey("~") }
                Key(stringResource(R.string.live_key_clear), stringResource(R.string.live_key_clear_name), onClick = onClear)
                if (narrow) Tools()
                if (!roomy) Fold()
            }
            Spacer(Modifier.padding(horizontal = 4.dp).size(1.dp, 28.dp).background(line))
            if (!narrow) Tools()
            Key(null, stringResource(if (typing) R.string.live_hide_keyboard else R.string.live_show_keyboard), icon = if (typing) LiveIcons.KeyboardHide else LiveIcons.Keyboard, onClick = onKeyboard)
            if (roomy) Fold()
        }
    }
}

private fun tapFeedback(view: View) = Haptics.key(view)

/** [on] is null for a plain key, and says whether a key that stays down is held. */
@Composable
private fun Key(label: String?, name: String, on: Boolean? = null, icon: String? = null, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val click by rememberUpdatedState(onClick)
    val state = on?.let { stringResource(if (it) R.string.live_key_held else R.string.live_key_not_held) }
    val view = LocalView.current
    KeyCap(
        pressed, on == true, label, icon,
        Modifier.clearAndSetSemantics {
            contentDescription = name
            role = Role.Button
            if (state != null) stateDescription = state
            onClick { click(); true }
        }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                pressed = true
                tapFeedback(view)
                val up = waitForUpOrCancellation()
                pressed = false
                if (up != null) {
                    up.consume()
                    click()
                }
            }
        },
    )
}

/** An arrow. Held down it repeats, and dragged it moves the cursor along with the finger. */
@Composable
private fun Arrow(key: TerminalKey, icon: String, name: String, onKey: (String) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val send by rememberUpdatedState(onKey)
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    KeyCap(
        pressed, false, null, icon,
        Modifier.clearAndSetSemantics {
            contentDescription = name
            role = Role.Button
            onClick { send(key.sequence()); true }
        }.pointerInput(key) {
            val acrossStep = 11.dp.toPx()
            val alongStep = 18.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                pressed = true
                tapFeedback(view)
                var repeated = false
                val repeating: Job = scope.launch {
                    delay(HoldMs)
                    repeated = true
                    while (true) {
                        send(key.sequence())
                        delay(RepeatMs)
                    }
                }
                var dragging = false
                var x = 0f
                var y = 0f
                try {
                    while (true) {
                        // One that comes used was taken by Android for a gesture of its own, and is no press.
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }?.takeIf { !it.isConsumed } ?: break
                        if (!change.pressed) {
                            change.consume()
                            if (!dragging && !repeated) send(key.sequence())
                            break
                        }
                        val moved = change.positionChange()
                        x += moved.x
                        y += moved.y
                        change.consume()
                        if (!dragging && maxOf(abs(x), abs(y)) > viewConfiguration.touchSlop) {
                            dragging = true
                            repeating.cancel()
                        }
                        if (!dragging) continue
                        // The larger direction wins, so a sideways drag does not call up old commands.
                        if (abs(x) >= abs(y)) y *= 0.6f else x *= 0.6f
                        while (abs(x) >= acrossStep) {
                            send((if (x > 0) TerminalKey.Right else TerminalKey.Left).sequence())
                            x -= if (x > 0) acrossStep else -acrossStep
                            Haptics.tick(view)
                        }
                        while (abs(y) >= alongStep) {
                            send((if (y > 0) TerminalKey.Down else TerminalKey.Up).sequence())
                            y -= if (y > 0) alongStep else -alongStep
                            Haptics.tick(view)
                        }
                    }
                } finally {
                    repeating.cancel()
                    pressed = false
                }
            }
        },
    )
}

@Composable
private fun KeyCap(pressed: Boolean, on: Boolean, label: String?, icon: String?, modifier: Modifier) {
    val colors = Vita.colors
    // A held key is a choice and wears the white bar. One under the finger only lights up.
    val fill by animateColorAsState(if (on) colors.accent else if (pressed) colors.lifted else colors.lifted.copy(alpha = 0f), if (pressed || on) snap() else Springs.settle(), label = "key")
    val ink = if (on) colors.onAccent else colors.ink
    // The cap is smaller than what answers to the finger, like the keys below it.
    Box(modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(min = 40.dp).widthIn(min = 40.dp).background(fill, Cap).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, size = 20.dp, color = ink, stroke = 1.7f) else BarWords { Text(label.orEmpty(), Vita.type.label, color = ink, maxLines = 1) }
        }
    }
}

private const val HoldMs = 340L
private const val RepeatMs = 45L

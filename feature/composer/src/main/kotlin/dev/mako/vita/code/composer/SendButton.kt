package dev.mako.vita.code.composer

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.PolishSign
import dev.mako.vita.code.ui.PolishState
import dev.mako.vita.code.ui.dock.Knob
import dev.mako.vita.code.ui.dock.Signs
import dev.mako.vita.code.ui.dock.dockKnob
import dev.mako.vita.code.ui.keyRing
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.polishButton
import dev.mako.vita.code.ui.strand.polish
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.launch

/** What the one button of the composer does now. */
internal enum class Primary(@StringRes val label: Int) {
    Send(R.string.composer_send),
    Steer(R.string.composer_steer_the_agent),
    Queue(R.string.composer_queue),
    Save(R.string.composer_update_queued_message),
    /** Starts by itself at a time the user chose. */
    Later(R.string.composer_send_later),
    Stop(R.string.composer_stop),
    Resume(R.string.composer_resume),
    Voice(R.string.composer_dictate_3),
    /** Ends what is being said and puts it into the message, where it can be read before it is sent. */
    Finish(R.string.composer_finish_recording_2),
}

private fun mark(primary: Primary) = when (primary) {
    Primary.Stop -> Signs.square
    Primary.Resume -> Signs.play
    Primary.Save, Primary.Finish -> Signs.check
    else -> Signs.arrow
}

/** What pressing and holding the button does: the message is polished. Its light gathers in the button and goes out from there. */
internal class Hold(val turn: PolishState, /** Whether there is something to polish. */ val ready: Boolean, /** It writes a reply, which began elsewhere. */ val drafts: Boolean, val onPolish: () -> Unit, val onCancel: () -> Unit, /** It was let go when it was no tap any more and not full yet. */ val onShort: () -> Unit = {})

/** How much longer than the phone's own long press it takes until it is full. */
private const val Beyond = 120

/**
 * Fills up while the finger rests on it, and polishes when it is full. What is shorter than a long press of this phone
 * is a tap, however slow. Let go between the two, it does neither and says so. With nothing to polish each press is a tap.
 *
 * A finger that came down here belongs to the button until it leaves the glass. Whatever way it slips, it pulls nothing along
 * that lies beneath, or the box of a new thread would close under it.
 */
private fun Modifier.takesFinger(hold: Hold, enabled: Boolean, onHeld: (Boolean) -> Unit, onTap: () -> Unit): Modifier = composed {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val now by rememberUpdatedState(hold)
    val takes by rememberUpdatedState(enabled)
    val tap by rememberUpdatedState(onTap)
    val held by rememberUpdatedState(onHeld)
    pointerInput(hold.turn) {
        val long = viewConfiguration.longPressTimeoutMillis.toInt().coerceAtLeast(400)
        val whole = long + Beyond
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            down.consume()
            val fills = now.ready
            if (takes) held(true)
            var full = false
            val filling = if (!fills) null else scope.launch {
                val beats = launch { snapshotFlow { now.turn.charge.value }.collect { Haptics.charge(view, it) } }
                try {
                    now.turn.fill(whole / 5, whole)
                } finally {
                    beats.cancel()
                }
                full = true
                Haptics.release(view)
                now.onPolish()
                now.turn.empty()
            }
            fun letGo() {
                held(false)
                if (full || filling == null) return
                filling.cancel()
                scope.launch { now.turn.empty() }
            }
            var inside = true
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                // Android took the finger for a gesture of its own, such as Back. That comes as an up that is already used.
                if (change == null || change.isConsumed) {
                    if (inside) letGo()
                    break
                }
                change.consume()
                if (inside && change.pressed && !full && change.isOutOfBounds(size, extendedTouchPadding)) {
                    inside = false
                    letGo()
                }
                if (change.pressed) continue
                if (!inside) break
                letGo()
                when {
                    full || !takes -> Unit
                    !fills || change.uptimeMillis - down.uptimeMillis < long -> tap()
                    else -> now.onShort()
                }
                break
            }
        }
    }
}

/** Beside a button of the box there is at most this much up to the edge of the screen, and as much of it as [Near] to what lies above and below. */
private val Margin = 32.dp
private val Near = 8.dp

/**
 * Android takes a finger at the edge of the screen for Back, and there it leaves the chat. A thumb that means a button of the
 * box comes down on it or between it and the edge.
 */
private fun Modifier.keepsBackAway(): Modifier = composed {
    val density = LocalDensity.current
    systemGestureExclusion { here ->
        val left = here.positionInRoot().x
        val right = here.findRootCoordinates().size.width - left - here.size.width
        with(density) {
            fun reach(room: Float) = if (room in 0f..Margin.toPx()) room else 0f
            Rect(-reach(left), -Near.toPx(), here.size.width + reach(right), here.size.height + Near.toPx())
        }
    }
}

/** One button for the whole life of a message. It turns from send into stop by changing shape. */
@Composable
internal fun PrimaryButton(primary: Primary, enabled: Boolean, modifier: Modifier = Modifier, name: String? = null, stands: Boolean = false, hold: Hold? = null, onClick: () -> Unit) {
    val colors = Vita.colors
    val polishing = hold != null && (hold.turn.busy || hold.turn.moving)
    val spoken = if (polishing) stringResource(R.string.composer_cancel) else name ?: stringResource(primary.label)
    val polish = stringResource(R.string.composer_polish)
    val works = stringResource(if (hold?.drafts == true) R.string.composer_writing_a_reply else R.string.composer_polishing)
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val touched by source.collectIsPressedAsState()
    var held by remember { mutableStateOf(false) }
    // Under the finger it can turn into a button that has nothing to hold.
    if (hold != null) LaunchedEffect(enabled) { if (!enabled) { held = false; hold.turn.empty() } }
    val pressed = touched || held
    val work = remember { Animatable(if (polishing) 1f else 0f) }
    LaunchedEffect(polishing) {
        // The press has already drawn the sign.
        if (polishing && (hold?.turn?.charge?.value ?: 0f) > 0.5f) work.snapTo(1f) else work.animateTo(if (polishing) 1f else 0f, Springs.settle())
    }
    val give = remember { Animatable(1f) }
    // Once it is full it springs up under the finger that still rests on it.
    val sinks = touched || held && !polishing
    LaunchedEffect(sinks) { if (sinks) give.animateTo(0.9f, Springs.quick()) else give.animateTo(1f, Springs.bouncy(), initialVelocity = if (held) 4f else 0f) }
    val fill by animateColorAsState(
        when {
            polishing -> colors.lifted
            primary == Primary.Voice -> Color.Transparent
            !enabled -> colors.lifted
            // Stopping is no alarm. It only turns red under the finger.
            primary == Primary.Stop -> if (pressed) colors.rose else colors.lifted
            else -> colors.accent
        },
        Springs.settle(), label = "primary fill",
    )
    val ink by animateColorAsState(if (primary == Primary.Voice || polishing) colors.ink else if (primary == Primary.Stop) (if (pressed) colors.onAccent else colors.ink) else if (enabled) colors.onAccent else colors.faint, Springs.settle(), label = "primary ink")
    val target = mark(primary)
    var from by remember { mutableStateOf(target) }
    val morph = remember(from, target) { Morph(from, target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target === from) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, Springs.bouncy())
        from = target
    }
    val voice by animateFloatAsState(if (primary == Primary.Voice) 1f else 0f, Springs.bouncy(), label = "mic")
    val tray by animateFloatAsState(if (primary == Primary.Queue || primary == Primary.Later) 1f else 0f, Springs.bouncy(), label = "tray")
    val native = remember { android.graphics.Path() }
    val shape = remember { Path() }
    val matrix = remember { Matrix() }
    val sign = remember { PolishSign() }
    val light = Vita.polish
    val mic = remember { PathParser().parsePathString(Icons.Mic).toPath() }
    // As it will stand, also while its colors still turn.
    val knob = remember(primary, enabled, colors) {
        val calm = primary == Primary.Stop || primary == Primary.Voice || !enabled
        Knob(if (primary == Primary.Voice) colors.sheet else if (calm) colors.lifted else colors.accent, if (!enabled) colors.faint else if (calm) colors.ink else colors.onAccent, target, 40.dp, 20.dp, 9.5.dp)
    }
    val press = { if (polishing) hold.onCancel() else { Haptics.commit(view); onClick() } }
    Spacer(
        modifier.then(if (stands) Modifier.dockKnob(knob) else Modifier).size(48.dp).keepsBackAway()
            .then(if (hold == null) Modifier else Modifier.polishButton(hold.turn))
            .semantics {
                contentDescription = spoken
                if (polishing) stateDescription = works
                if (hold?.ready == true && enabled) onLongClick(polish) { hold.onPolish(); true }
            }
            .then(if (hold == null) Modifier else Modifier.takesFinger(hold, enabled || polishing, { held = it }, press))
            .keyRing(source).combinedClickable(source, indication = null, enabled = enabled || polishing, role = Role.Button, onClick = press)
            .graphicsLayer {
                scaleX = give.value
                scaleY = give.value
            }
            .drawBehind {
                val charge = hold?.turn?.charge?.value ?: 0f
                // The sign of polishing takes the place of the arrow while the press fills up, and flows while it works.
                val turns = maxOf(work.value, PolishSign.eased(charge)).coerceIn(0f, 1f)
                drawCircle(fill, 20.dp.toPx())
                if (hold != null) with(sign) { ring(hold.turn, light) }
                if (turns > 0.01f) with(sign) { words(turns * 1.3f - 0.3f, if (polishing) hold.turn.since else 0f, ink) }
                val stays = 1f - PolishSign.eased(turns * 2f)
                if (voice < 0.99f && stays > 0.01f) {
                    native.rewind()
                    morph.toPath(if (target === from) 1f else progress.value.coerceIn(0f, 1.1f), native)
                    shape.rewind()
                    shape.addPath(native.asComposePath())
                    val reach = 9.5.dp.toPx() * (1f - voice.coerceIn(0f, 1f)) * (1f - 0.2f * tray) * stays
                    matrix.reset()
                    matrix.translate(center.x, center.y - 2.dp.toPx() * tray)
                    matrix.scale(reach, reach)
                    shape.transform(matrix)
                    drawPath(shape, ink)
                    if (tray > 0.01f) {
                        val half = 6.5.dp.toPx() * tray
                        val y = center.y + 9.dp.toPx()
                        drawLine(ink, Offset(center.x - half, y), Offset(center.x + half, y), 2.4.dp.toPx(), StrokeCap.Round, alpha = tray.coerceIn(0f, 1f))
                    }
                }
                if (voice > 0.01f) {
                    val side = 22.dp.toPx() * voice
                    translate(center.x - side / 2, center.y - side / 2) {
                        scale(side / 24f, pivot = Offset.Zero) { drawPath(mic, ink, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
                    }
                }
            },
    )
}

/** A plus that turns into a cross while what it opened is open. */
@Composable
internal fun PlusButton(open: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Vita.colors
    val view = LocalView.current
    val turn by animateFloatAsState(if (open) 45f else 0f, Springs.bouncy(), label = "plus")
    val source = remember { MutableInteractionSource() }
    Spacer(
        modifier.size(48.dp).keepsBackAway()
            .semantics { contentDescription = if (open) Language.resources.getString(R.string.composer_close_3) else Language.resources.getString(R.string.composer_add_photos_or_files) }
            .keyRing(source).combinedClickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = { Haptics.press(view); onClick() })
            .graphicsLayer { rotationZ = turn }
            .drawBehind {
                val half = 7.5.dp.toPx()
                val width = 1.9.dp.toPx()
                val ink = if (enabled) colors.ink else colors.faint
                drawLine(ink, center - Offset(half, 0f), center + Offset(half, 0f), width, StrokeCap.Round)
                drawLine(ink, center - Offset(0f, half), center + Offset(0f, half), width, StrokeCap.Round)
            },
    )
}

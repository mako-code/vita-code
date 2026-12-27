package dev.mako.vita.code.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

@Stable
class SheetStack {
    internal class Entry(val id: Long, val content: @Composable (() -> Unit) -> Unit) {
        /** 0 is out of sight below the screen, 1 is resting. */
        val rise = Animatable(0f)
        var height = 1f

        /** Work is running that closing would cut short. */
        var held by mutableStateOf(false)

        /** What it is about, for a screen reader. */
        var title by mutableStateOf<String?>(null)
        var leaves by mutableStateOf(false)

        /** It is on its way out, and nothing else moves it any more. */
        var closing = false

        /** How high above the lower edge that stands which the sheet grows out of, in pixels. 0 when it rises from below. */
        var from by mutableFloatStateOf(0f)

        /** The way from what it grows out of to its full size, which is all of the way for one that rises from below. */
        val grown: Float get() = (from / height).coerceIn(0f, 0.9f).let { start -> ((rise.value - start) / (1f - start)).coerceIn(0f, 1f) }

        /** Where a pull by [distance] of the sheet's height leads. A held sheet gives way less the further it goes. */
        fun pulled(distance: Float): Float {
            if (!held || distance < 0) return (rise.value - distance).coerceAtMost(1f)
            val room = ((rise.value - HeldLimit) / (1f - HeldLimit)).coerceIn(0f, 1f)
            return rise.value - distance * 0.35f * room
        }
    }

    internal val entries = mutableStateListOf<Entry>()
    private var nextId = 0L
    val open: Boolean get() = entries.isNotEmpty()

    /** Menus lie over the same pages, and over the sheets. */
    internal val menus = Menus()

    /** Whether something lies over the pages that has to be dealt with first. */
    val covers: Boolean get() = open || menus.isOpen

    /** Gives way to a page that was opened from elsewhere. A sheet with work running stays. */
    fun leave() {
        entries.forEach { if (!it.held) it.leaves = true }
        menus.close()
    }

    fun show(content: @Composable (close: () -> Unit) -> Unit) {
        entries += Entry(nextId++, content)
    }
}

private const val HeldLimit = 0.92f
private val LocalSheetEntry = staticCompositionLocalOf<SheetStack.Entry?> { null }

/**
 * Keeps the sheet this is called in from being closed by the user while [busy]: by a swipe, by Back and
 * by touching beside it alike. It gives way a little and springs back. The sheet's own `close` still works.
 */
@Composable
fun HoldSheet(busy: Boolean) {
    val entry = LocalSheetEntry.current ?: return
    SideEffect { entry.held = busy }
    DisposableEffect(entry) { onDispose { entry.held = false } }
}

/** Lets the sheet this is called in grow out of [bounds], given in the root, instead of rising from below. */
@Composable
fun SheetGrowsFrom(bounds: Rect) {
    val entry = LocalSheetEntry.current ?: return
    val bottom = LocalView.current.rootView.height
    SideEffect { if (entry.from == 0f && bounds.height > 0f) entry.from = (bottom - bounds.top).coerceAtLeast(0f) }
}

/** Lets nothing inside open the keyboard while [covered], though a field there may keep its place. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WithoutKeyboard(covered: Boolean, content: @Composable () -> Unit) {
    val interceptor = remember(covered) {
        PlatformTextInputInterceptor { request, next -> if (covered) awaitCancellation() else next.startInputMethod(request) }
    }
    InterceptPlatformTextInput(interceptor, content)
}

/**
 * Sheets follow the finger, the back gesture and the keyboard, and settle with a spring.
 *
 * [beneath] is what they cover. Its keyboard goes when the first sheet comes and stays away until the last
 * one is gone, so only a field in the sheet itself can bring it up. Then it returns if it was there before.
 *
 * Menus open here too, above everything else, whether what was held lies in a page or in a sheet. Without
 * [beneath] this only lies over other content and has none.
 */
@Composable
fun SheetHost(stack: SheetStack, beneath: (@Composable () -> Unit)? = null) = if (beneath == null) Sheets(stack) { } else MenuHost(stack.menus) { Sheets(stack, beneath) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Sheets(stack: SheetStack, beneath: @Composable () -> Unit) {
    val covered = stack.open
    val keyboard = LocalSoftwareKeyboardController.current
    val typing by rememberUpdatedState(WindowInsets.isImeVisible)
    var returns by remember { mutableStateOf(false) }
    LaunchedEffect(covered) {
        if (covered) {
            returns = typing
            keyboard?.hide()
        } else if (returns) {
            returns = false
            // The field below takes up its input again first.
            repeat(2) { withFrameNanos { } }
            keyboard?.show()
        }
    }
    // A keyboard goes on in the sheet, and afterwards where it was.
    val keys = LocalInputModeManager.current
    val under = remember { FocusRequester() }
    val left = remember { booleanArrayOf(false) }
    LaunchedEffect(covered) {
        if (!covered && left[0]) {
            left[0] = false
            withFrameNanos { }
            under.restoreFocusedChild()
        }
    }
    // Real keys would otherwise go on writing into what is covered.
    Box(
        Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics { } else Modifier).focusRequester(under).focusGroup()
            .onPreviewKeyEvent { covered && it.key != Key.Back && it.key != Key.Escape },
        propagateMinConstraints = true,
    ) {
        WithoutKeyboard(covered, beneath)
    }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    fun close(entry: SheetStack.Entry, velocity: Float = 0f) {
        if (entry.closing) return
        entry.closing = true
        // The confirmation may still be sliding away when Back is pressed on the sheet below.
        entry.leaves = true
        scope.launch {
            entry.rise.animateTo(0f, Springs.settle(), -velocity / entry.height)
            stack.entries.remove(entry)
        }
    }
    fun move(entry: SheetStack.Entry, way: suspend Animatable<Float, AnimationVector1D>.() -> Unit) {
        scope.launch { if (!entry.closing) entry.rise.way() }
    }
    /** What the user does to close it. A held sheet answers, and stays. */
    fun dismiss(entry: SheetStack.Entry, velocity: Float = 0f) {
        if (entry.closing) return
        if (!entry.held) return close(entry, velocity)
        Haptics.reject(view)
        move(entry) {
            // Touching beside it or a tap on Back has not moved it yet.
            if (value > 0.985f) animateTo(0.965f, Springs.quick())
            animateTo(1f, Springs.bouncy())
        }
    }
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val away = stringResource(R.string.core_close)
    stack.entries.forEach { entry ->
        key(entry.id) {
            LaunchedEffect(Unit) {
                if (entry.from > 0f) {
                    // Its own height is known after the first frame, in which it can't be seen yet.
                    withFrameNanos { }
                    if (entry.closing) return@LaunchedEffect
                    entry.rise.snapTo((entry.from / entry.height).coerceIn(0f, 0.9f))
                }
                entry.rise.animateTo(1f, Springs.spatial())
            }
            LaunchedEffect(entry.leaves) { if (entry.leaves) close(entry) }
            val inside = remember { FocusRequester() }
            var focused by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (keys.inputMode != InputMode.Keyboard) return@LaunchedEffect
                if (entry === stack.entries.firstOrNull()) left[0] = under.saveFocusedChild()
                // One with a field asks for itself.
                repeat(2) { withFrameNanos { } }
                if (!focused) inside.requestFocus()
            }
            // Back belongs to the last sheet still in use, or to the newly opened page.
            // A sheet still doing work stays in charge until it can be dismissed.
            PredictiveBackHandler(enabled = entry === stack.entries.lastOrNull { !it.leaves }) { events ->
                try {
                    events.collect { if (!entry.closing) entry.rise.snapTo(1f - it.progress * if (entry.held) 0.06f else 0.25f) }
                    dismiss(entry)
                } catch (_: CancellationException) {
                    move(entry) { animateTo(1f, Springs.spatial()) }
                }
            }
            val drag = rememberDraggableState { delta ->
                move(entry) { snapTo(entry.pulled(delta / entry.height)) }
            }
            fun release(velocity: Float) {
                if (entry.rise.value < 0.62f && velocity > -400f || velocity > 1_600f || (entry.held && entry.rise.value < 0.97f)) dismiss(entry, velocity)
                else move(entry) { animateTo(1f, Springs.spatial(), -velocity / entry.height) }
            }
            val grip = remember { Grip() }
            val nested = remember(entry) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        // A list that glides on goes through its own rows only.
                        if (available.y >= 0 || source != NestedScrollSource.UserInput || !grip.on || entry.closing || entry.rise.value >= 1f) return Offset.Zero
                        val next = (entry.rise.value - available.y / entry.height).coerceAtMost(1f)
                        val used = (next - entry.rise.value) * entry.height
                        move(entry) { snapTo(next) }
                        return Offset(0f, -used)
                    }

                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                        if (available.y <= 0 || source != NestedScrollSource.UserInput || !grip.on || entry.closing) return Offset.Zero
                        move(entry) { snapTo(entry.pulled(available.y / entry.height)) }
                        return available
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        if (entry.closing || entry.rise.value >= 1f) return Velocity.Zero
                        release(available.y)
                        return available
                    }
                }
            }
            val shade = Vita.colors.shade
            val front = entry === stack.entries.lastOrNull()
            Box(
                Modifier.fillMaxSize().then(if (front) Modifier else Modifier.clearAndSetSemantics { })
                    .drawBehind { drawRect(shade, alpha = 0.5f * entry.grown) }
                    .pointerInput(entry) { detectTapGestures { dismiss(entry) } },
                contentAlignment = Alignment.BottomCenter,
            ) {
                // Read last, after what the sheet says.
                Spacer(Modifier.matchParentSize().semantics { contentDescription = away; traversalIndex = 1f; onClick { dismiss(entry); true } })
                val lines = remember { RowLines() }
                Column(
                    Modifier
                        .semantics { isTraversalGroup = true; entry.title?.let { paneTitle = it } }
                        .onFocusChanged { focused = it.hasFocus }.focusRequester(inside).focusProperties { onExit = { if (entry === stack.entries.lastOrNull() && !stack.menus.isOpen) cancelFocusChange() } }.focusGroup()
                        .onPlaced { lines.sheet = it }
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .heightIn(max = screenHeight * 0.92f)
                        .onSizeChanged { entry.height = it.height.toFloat().coerceAtLeast(1f) }
                        .graphicsLayer {
                            translationY = size.height * (1f - entry.rise.value)
                            // What it grows out of floats a little inside the screen's edges.
                            if (entry.from > 0f) scaleX = 1f - (24.dp.toPx() / size.width) * (1f - entry.grown)
                        }
                        .clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
                        .background(Vita.colors.raised)
                        .pointerInput(entry) { detectTapGestures { } }
                        .draggable(drag, Orientation.Vertical, onDragStopped = { release(it) })
                        .feels(grip)
                        .nestedScroll(nested)
                        .navigationBarsPadding()
                        .imePadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Vita.colors.line))
                    CompositionLocalProvider(LocalSheetEntry provides entry, LocalRowLines provides lines) {
                        Box(Modifier.graphicsLayer { if (entry.from > 0f) alpha = (entry.grown * 1.8f - 0.1f).coerceIn(0f, 1f) }, propagateMinConstraints = true) {
                            WithoutKeyboard(!front) { entry.content { close(entry) } }
                        }
                    }
                }
            }
        }
    }
}

/** A titled sheet body. Use [scrolls] for plain content without a list or scroll of its own. */
@Composable
fun SheetBody(title: String?, scrolls: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val entry = LocalSheetEntry.current
    if (entry != null) SideEffect { entry.title = title }
    val body = if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Column(body.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 20.dp)) {
        if (title != null) Text(title, Vita.type.title, Modifier.semantics { heading() }.padding(start = 4.dp, bottom = 14.dp))
        content()
    }
}

/** Lets rows reach [by] past the text margin of what they lie in on both sides, so that their words meet the line of the others. */
fun Modifier.layoutWider(by: Dp): Modifier = layout { measurable, constraints ->
    val more = by.roundToPx()
    val placed = measurable.measure(if (constraints.hasBoundedWidth) constraints.copy(minWidth = constraints.maxWidth + more * 2, maxWidth = constraints.maxWidth + more * 2) else constraints)
    layout(placed.width - more * 2, placed.height) { placed.place(-more, 0) }
}

/** One entry of an action sheet. */
data class Action(val label: String, val icon: String? = null, val detail: String? = null, val danger: Boolean = false, val enabled: Boolean = true, val run: () -> Unit)

fun Navigator.actions(title: String?, actions: List<Action>) = sheet { close ->
    SheetBody(title, scrolls = true) {
        // Their words stand where the title does.
        Column(Modifier.layoutWider(16.dp)) {
            CardRows {
                actions.forEach { action ->
                    ValueRow(action.label, action.detail, enabled = action.enabled, danger = action.danger) {
                        close()
                        action.run()
                    }
                }
            }
        }
    }
}

/** Says what cannot be done. There is nothing to choose, so one button is enough. */
fun Navigator.notice(title: String, message: String) = sheet { close ->
    SheetBody(title, scrolls = true) {
        Text(message, Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 20.dp), color = Vita.colors.muted)
        Button(stringResource(R.string.core_close), Modifier.fillMaxWidth(), tone = Tone.Primary, onClick = close)
    }
}

/** Asks before something that cannot be undone. */
fun Navigator.confirm(title: String, message: String, action: String, danger: Boolean = true, onConfirm: () -> Unit) = sheet { close ->
    SheetBody(title, scrolls = true) {
        Text(message, Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 20.dp), color = Vita.colors.muted)
        Button(action, Modifier.fillMaxWidth(), tone = if (danger) Tone.Danger else Tone.Primary) {
            close()
            onConfirm()
        }
        Button(stringResource(R.string.core_cancel), Modifier.fillMaxWidth().padding(top = 10.dp), tone = Tone.Quiet, onClick = close)
    }
}

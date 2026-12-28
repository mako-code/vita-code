package dev.mako.vita.code.ui.menu

import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Solid

/** Opens menus. There is one for the whole app, [LocalMenus]. */
@Stable
class Menus {
    internal var shown by mutableStateOf<OpenMenu?>(null)

    /** The room around the last finger that came down, and when that was. */
    internal var finger: Rect? = null
    internal var fingerAt = 0L

    /** What a real key has the focus on beneath, see [givesKeys]. */
    internal var keys: FocusRequester? = null

    /** Whether a menu is there, also while it closes. What moves behind it may rest. */
    val isOpen: Boolean get() = shown != null

    @get:VisibleForTesting
    val currentMenu: Menu? get() = shown?.menu

    /**
     * [menu] grows out of [from]. Opened by a long press, the finger may go on: it slides over the choices
     * and takes the one where it lets go. What has no place of its own, such as a link in a text, opens beside the finger.
     */
    fun open(menu: Menu, from: Origin? = null) {
        shown?.origin?.taken = false
        shown = OpenMenu(menu, from, finger.takeIf { from == null && SystemClock.uptimeMillis() - fingerAt < FingerMs }, keys ?: shown?.keys)
    }

    /** Refresh the rows in place. A pending question stays put only while it would act on the same target. */
    @Composable
    fun Follow(from: Origin, confirmationKey: Any?, read: @Composable () -> Menu) {
        val open = shown ?: return
        if (open.origin !== from || open.closing || open.confirmed != null) return
        val current = read()
        if (open.asking != null && open.confirmationKey == confirmationKey) return
        val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
        if (open.levels.size <= 1 && open.hand == null && (!touch || open.levels.firstOrNull()?.glide?.under == null)) {
            SideEffect { open.refresh(current, confirmationKey) }
        }
    }

    /** Folds it away, whichever of its pages is open. */
    fun close() { shown?.close?.invoke() }

    internal fun gone(menu: OpenMenu) {
        if (shown !== menu) return
        menu.origin?.taken = false
        shown = null
    }
}

/** A menu that opens later than this after a touch has nothing to do with it. */
private const val FingerMs = 1_500L

/** What a finger covers around its middle. */
private val FingerRoom = 26.dp

val LocalMenus = staticCompositionLocalOf<Menus> { error("No menu host") }

private val LocalKeyMenus = staticCompositionLocalOf<Menus?> { null }

/** On what a real key can open a menu with: the keys go on in that, and come back here from it. */
@Composable
fun Modifier.givesKeys(): Modifier {
    val menus = LocalKeyMenus.current ?: return this
    val here = remember { FocusRequester() }
    return focusRequester(here).onFocusChanged { if (it.isFocused) menus.keys = here else if (menus.keys === here) menus.keys = null }
}

/** Shows the menus of everything in [beneath], which stays where it is, so that what reaches the edge of the screen still does. */
@Composable
fun MenuHost(menus: Menus = remember { Menus() }, beneath: @Composable () -> Unit) {
    val shown = menus.shown
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(shown) { if (shown != null) keyboard?.hide() }
    Box(Modifier.fillMaxSize().heldFinger(menus)) {
        Box(
            Modifier.fillMaxSize().then(if (shown != null) Modifier.clearAndSetSemantics { } else Modifier)
                .onPreviewKeyEvent { event ->
                    val open = menus.shown
                    // A field beneath still has the focus, and would take the Back key to leave itself.
                    open?.leaves(event)
                    open != null
                }
                .graphicsLayer {
                    // One picture that is drawn once, however long the menu moves over it.
                    if (menus.shown != null) compositingStrategy = CompositingStrategy.Offscreen
                },
            propagateMinConstraints = true,
        ) { CompositionLocalProvider(LocalMenus provides menus, LocalKeyMenus provides menus) { Solid({ menus.shown == null }, beneath) } }
        if (shown != null) key(shown) { Solid({ false }) { MenuLayer(shown) { menus.gone(shown) } } }
    }
}

/** The finger that opened a menu goes on in it, although it went down on something beneath. */
private fun Modifier.heldFinger(menus: Menus): Modifier = pointerInput(menus) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (menus.isOpen) return@awaitEachGesture
        menus.finger = Rect(down.position, FingerRoom.toPx())
        menus.fingerAt = SystemClock.uptimeMillis()
        var menu: OpenMenu? = null
        var from = Offset.Zero
        var slides = false
        try {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (menu == null) {
                    menu = menus.shown
                    from = change.previousPosition
                }
                val open = menu
                if (open == null) {
                    if (!change.pressed) break else continue
                }
                // A hand that only rests shakes a little.
                if (!slides && (change.position - from).getDistance() > viewConfiguration.touchSlop * 1.5f) slides = true
                if (slides && change.pressed) open.slide(change.position)
                // What Android takes over ends as a lifted finger that is used up already.
                val lifted = !change.isConsumed
                change.consume()
                if (!change.pressed) {
                    if (slides) open.letGo(lifted)
                    slides = false
                    break
                }
            }
        } finally {
            if (slides) menu?.letGo(false)
        }
    }
}

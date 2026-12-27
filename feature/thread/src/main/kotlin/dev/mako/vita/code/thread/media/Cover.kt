package dev.mako.vita.code.thread

import android.graphics.Color
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.ToastHost
import dev.mako.vita.code.ui.ToastState

/** Raises sheets and messages in front of the cover, and leaves it before going anywhere else. */
private class CoverNavigator(private val below: Navigator, val sheets: SheetStack, val toasts: ToastState, private val leave: () -> Unit) : Navigator by below {
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)

    override fun toast(message: String, action: String?, onAction: () -> Unit) = toasts.show(message, action, onAction)

    override fun open(route: Route, origin: Rect?, originRadius: Float) {
        leave()
        below.open(route, origin, originRadius)
    }

    override fun back() = leave()
}

/** Lets a window lie behind the bars and the camera. Dialogs keep out of both and draw black there, unless told otherwise. */
private fun Window.reachesEdges() {
    attributes = attributes.apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
    }
    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    @Suppress("DEPRECATION")
    statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    navigationBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    isStatusBarContrastEnforced = false
    isNavigationBarContrastEnforced = false
}

/**
 * Something over the whole screen, bars included. It is a window of its own, so it can be raised from
 * anywhere in the conversation. [darkBars] is true where the content is dark in every theme.
 */
@Composable
internal fun Cover(host: ThreadHost, darkBars: Boolean, onLeave: () -> Unit, content: @Composable () -> Unit) {
    val parts = host.mediaParts
    val leave by rememberUpdatedState(onLeave)
    Dialog({ leave() }, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val navigator = remember { CoverNavigator(host.navigator, SheetStack(), ToastState()) { leave() } }
        DisposableEffect(view, darkBars) {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                window.setDimAmount(0f)
                window.setWindowAnimations(0)
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                window.reachesEdges()
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkBars
                    isAppearanceLightNavigationBars = !darkBars
                }
            }
            onDispose { }
        }
        DisposableEffect(navigator) {
            parts.covers += navigator
            onDispose { parts.covers -= navigator }
        }
        CompositionLocalProvider(LocalNavigator provides navigator) {
            Box(Modifier.fillMaxSize()) {
                SheetHost(navigator.sheets, content)
                ToastHost(navigator.toasts, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
            }
        }
    }
}

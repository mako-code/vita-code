package dev.mako.vita.code.thread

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
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.MediaCover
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

@Composable
internal fun Cover(host: ThreadHost, darkBars: Boolean, onLeave: () -> Unit, content: @Composable () -> Unit) {
    val parts = host.mediaParts
    val leave by rememberUpdatedState(onLeave)
    val navigator = remember(host) { CoverNavigator(host.navigator, SheetStack(), ToastState()) { leave() } }
    DisposableEffect(parts, navigator) {
        parts.covers += navigator
        onDispose { parts.covers -= navigator }
    }
    MediaCover(darkBars, navigator::back) {
        CompositionLocalProvider(LocalNavigator provides navigator) {
            SheetHost(navigator.sheets, content)
            ToastHost(navigator.toasts, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
        }
    }
}

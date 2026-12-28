@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package dev.mako.vita.code.testing

import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import kotlinx.coroutines.Dispatchers

/** Robolectric replaces the Choreographer between cases. Each window must follow its own frame queue. */
private fun frameContext() = Dispatchers.Main.immediate + AndroidUiFrameClock(Choreographer.getInstance())

/** Includes replacement activities that install their own Compose content before the first draw. */
internal fun ComponentActivity.prepareTestWindow() {
    val root = window.decorView
    if (!root.isAttachedToWindow && root.compositionContext == null) {
        root.compositionContext = root.createLifecycleAwareWindowRecomposer(frameContext(), lifecycle)
    }
}

/** Use the same clock when the real activity installs its own content, including dialog
 * and replacement windows. Restore Compose's default factory even on a failed assertion. */
internal fun withTestWindows(block: () -> Unit) = WindowRecomposerPolicy.withFactory(
    { view -> view.createLifecycleAwareWindowRecomposer(frameContext()) }, block,
)

internal fun ComponentActivity.setTestContent(content: @Composable () -> Unit) {
    val parent = window.decorView.createLifecycleAwareWindowRecomposer(frameContext(), lifecycle)
    setContent(parent, content)
}

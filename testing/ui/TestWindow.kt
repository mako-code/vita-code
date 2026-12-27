@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package dev.mako.vita.code.testing

import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import kotlinx.coroutines.Dispatchers

/** Robolectric replaces the Choreographer between cases. Each window must follow its own frame queue. */
internal fun ComponentActivity.setTestContent(content: @Composable () -> Unit) {
    val context = Dispatchers.Main.immediate + AndroidUiFrameClock(Choreographer.getInstance())
    val parent = window.decorView.createLifecycleAwareWindowRecomposer(context, lifecycle)
    setContent(parent, content)
}

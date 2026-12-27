package dev.mako.vita.code.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Where a vertical fold splits the window, while the phone is held like a book. */
@Composable
fun rememberHinge(): Dp? {
    val activity = LocalActivity.current
    val density = LocalDensity.current.density
    val hinge by remember(activity) {
        if (activity == null) flowOf(null) else WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { info ->
            info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.orientation == FoldingFeature.Orientation.VERTICAL && it.isSeparating }?.bounds?.left
        }.distinctUntilChanged()
    }.collectAsState(null)
    return hinge?.let { (it / density).dp }
}

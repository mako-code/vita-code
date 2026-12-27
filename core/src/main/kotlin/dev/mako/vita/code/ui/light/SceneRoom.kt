package dev.mako.vita.code.ui.light

import android.os.Build
import android.view.RoundedCorner
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.HeadRoom

/** The room for the wave over the words of a scene, which is the one it has on Home. A low window has less of it. */
val sceneRoom: Dp
    @Composable get() = if (LocalWindowInfo.current.containerSize.height / LocalDensity.current.density < 480f) 56.dp else HeadRoom

/** So much of the height of a wave the clock and the room over the words are. It runs out behind these. */
const val WaveReach = 1.56f

/** How round the corners of this screen are, in pixels, or 0 where Android does not say. */
fun View.screenCorner(): Float = if (Build.VERSION.SDK_INT >= 31) rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f else 0f

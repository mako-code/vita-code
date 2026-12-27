package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.theme.Vita

/** The ground of something that floats over a page like the bar does, with the one soft shadow there is. */
@Composable
fun Modifier.floating(shape: Shape): Modifier {
    val shade = Color.Black.copy(alpha = if (Vita.colors.dark) 0.4f else 0.16f)
    return graphicsLayer {
        shadowElevation = 14.dp.toPx()
        this.shape = shape
        clip = true
        ambientShadowColor = shade
        spotShadowColor = shade
    }.background(Vita.colors.sheet)
}

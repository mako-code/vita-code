package dev.mako.vita.code.first

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.strand.ComputerShape
import dev.mako.vita.code.ui.theme.Vita

/** What the film told has come true: one computer, by its name, and its light comes to this phone. It goes on by itself, or with a touch. */
@Composable
fun Met(computer: EnvironmentConnection?, light: FirstLight, onDone: () -> Unit) {
    val view = LocalView.current
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(light) {
        light.meet(ComputerShape.of(computer?.descriptor?.value?.platform?.machine) == ComputerShape.Laptop, { Haptics.arrive(view) }, { done() })
    }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { light.hurry() } }.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Text(
            stringResource(R.string.first_met, computer?.saved?.label.orEmpty()), Vita.type.headline.copy(lineBreak = Phrases),
            Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp).padding(top = sceneRoom).graphicsLayer { alpha = light.said }.semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 4,
        )
    }
}

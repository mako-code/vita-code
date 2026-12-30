package dev.mako.vita.code.first

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.first.film.FilmClock
import dev.mako.vita.code.first.film.FilmMoment
import dev.mako.vita.code.first.film.FilmPrefs
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita

/** First use starts by pairing. Review also lets an existing user keep their connections. */
@Composable
internal fun Opening(light: FirstLight, onPair: (() -> Unit)? = null, onReview: (() -> Unit)? = null) {
    val prefs = LocalGraph.current.prefs
    val navigator = LocalNavigator.current
    val replay = onReview != null
    LaunchedEffect(Unit) { if (!replay) prefs[FilmPrefs.seen] = true }
    val round = 27 * LocalDensity.current.density
    val connect: (Rect) -> Unit = {
        onPair?.invoke()
        navigator.open(Route.Pair(), it, round)
    }
    val sample: (Rect) -> Unit = {
        if (replay) navigator.replace(Route.Examples(replay = true))
        else navigator.open(Route.Examples(), it, round)
    }
    val pair = stringResource(R.string.first_connect)
    val trySample = stringResource(R.string.first_look)
    if (onReview == null) Welcome(light, pair, connect, trySample, sample, getsServer = true)
    else Welcome(light, stringResource(R.string.first_review), { onReview() }, pair, connect, sample)
}

/** The film once more, for somebody who asks for it. */
@Composable
fun FilmAgain() {
    val navigator = LocalNavigator.current
    val light = rememberFirstLight(film = true)
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        LightGround(light, { true })
        Welcome(light, stringResource(CoreR.string.core_close), { navigator.back() })
    }
}

/** Without animations, and for somebody who hears the screen, the last picture is there at once. */
@Composable
internal fun rememberFilmClock(plays: Boolean): FilmClock {
    val context = LocalContext.current
    val still = rememberStill()
    return remember { FilmClock(plays && !still && context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) }
}

/** Lay out the welcome screen behind the animation so the wave lands in position. Tap anywhere to skip. */
@Composable
private fun Welcome(
    light: FirstLight, main: String, onMain: (Rect) -> Unit, second: String? = null, onSecond: (Rect) -> Unit = {},
    onSample: ((Rect) -> Unit)? = null, getsServer: Boolean = false,
) {
    val context = LocalContext.current
    val clock = light.clock
    val moment = remember { FilmMoment() }
    fun now(): FilmMoment { clock.lay(moment); return moment }
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val (width, height) = with(density) { window.width.toDp() to window.height.toDp() }
    val aside = width > height && height < 720.dp
    val playing by remember(clock) { derivedStateOf { !clock.over } }
    val visible = if (playing) Modifier.clearAndSetSemantics { } else Modifier
    val place = Modifier.fillMaxWidth().onGloballyPositioned { light.wave = it.boundsInRoot() }
    Box(
        Modifier.fillMaxSize().pointerInput(clock) {
            awaitPointerEventScope {
                while (!clock.over) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (!clock.over) { it.consume(); if (it.pressed && !it.previousPressed) clock.skip() } }
            }
        },
    ) {
        val words = @Composable {
            Column(visible.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp)) {
                fun Modifier.comes(part: (FilmMoment) -> Float) = graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = part(now())
                    translationY = 10.dp.toPx() * (1f - alpha)
                }
                Text(stringResource(R.string.first_welcome), Vita.type.headline.copy(lineBreak = Phrases), Modifier.comes { it.headline }.widthIn(max = 300.dp * density.fontScale.coerceAtLeast(1f)).semantics { heading() })
                Text(stringResource(R.string.first_welcome_about), Vita.type.body.copy(lineBreak = Phrases), Modifier.comes { it.about }.padding(top = 12.dp, bottom = 32.dp), color = Vita.colors.muted)
                Button(main, Modifier.fillMaxWidth().onGloballyPositioned { light.button = it.boundsInRoot() }.comes {
                    // It is what the next page grows out of, and that is drawn with the light.
                    it.button * (1f - 7f * light.risen()).coerceAtLeast(0f)
                }) { if (clock.over) onMain(light.button) }
                if (second != null) {
                    val at = remember { arrayOf(Rect.Zero) }
                    Button(second, Modifier.padding(top = 8.dp).fillMaxWidth().onGloballyPositioned { at[0] = it.boundsInRoot() }.comes { it.second }, Tone.Quiet) { if (clock.over) onSecond(at[0]) }
                }
                if (onSample != null) {
                    val at = remember { arrayOf(Rect.Zero) }
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).onGloballyPositioned { at[0] = it.boundsInRoot() }
                            .comes { it.second }.press { if (clock.over) onSample(at[0]) }.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.first_look), Vita.type.label) }
                }
                // Without it on a computer there is nothing to connect to.
                if (getsServer) Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).comes { it.second }.press { if (clock.over) context.openLink(ServerSite) }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.first_get_server), Vita.type.label, color = Vita.colors.muted) }
            }
        }
        // Wide and low, as a tablet on its side or half a window: the wave beside the words and not above them.
        if (aside) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Spacer(place.fillMaxHeight(0.72f)) }
            Box(Modifier.weight(1f).verticalScroll(rememberScrollState()).safeDrawingPadding().padding(vertical = 24.dp), contentAlignment = Alignment.CenterStart) { words() }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Spacer(place.align(Alignment.Center).fillMaxHeight(0.86f))
            }
            Box(Modifier.heightIn(max = height * 0.72f).verticalScroll(rememberScrollState()).safeDrawingPadding().padding(bottom = 24.dp)) { words() }
        }
    }
}

/** Where T3 Code is, with how to install it. */
private const val ServerSite = "https://github.com/pingdotgg/t3code"

/** Japanese breaks between phrases, not inside a word. */
internal val Phrases = LineBreak.Heading.copy(wordBreak = LineBreak.WordBreak.Phrase)

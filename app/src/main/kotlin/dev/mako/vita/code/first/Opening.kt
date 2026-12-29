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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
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

/** The same starting point for first use and review. Connecting directly keeps the current settings. */
@Composable
internal fun Opening(light: FirstLight, replay: Boolean, onSetUp: () -> Unit) {
    val prefs = LocalGraph.current.prefs
    val navigator = LocalNavigator.current
    LaunchedEffect(Unit) { if (!replay) prefs[FilmPrefs.seen] = true }
    val round = 27 * LocalDensity.current.density
    FirstWords(
        light, stringResource(if (replay) R.string.first_review else R.string.first_setup), { onSetUp() },
        stringResource(R.string.first_connect), { navigator.open(Route.Pair(), it, round) },
        onSample = {
            if (replay) navigator.replace(Route.Examples(replay = true))
            else navigator.open(Route.Examples(), it, round)
        },
    )
}

/** The film once more, for somebody who asks for it. */
@Composable
fun FilmAgain() {
    val navigator = LocalNavigator.current
    FilmPage(rememberFirstLight(film = true), stringResource(R.string.film_done), { navigator.back() })
}

/** Without animations, and for somebody who hears the screen, the last picture is there at once. */
@Composable
internal fun rememberFilmClock(plays: Boolean): FilmClock {
    val context = LocalContext.current
    val still = rememberStill()
    return remember { FilmClock(plays && !still && context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) }
}

/** The film with the page it ends in, and nothing after it. */
@Composable
fun FilmPage(light: FirstLight, main: String, onMain: (Rect) -> Unit, second: String? = null, onSecond: (Rect) -> Unit = {}, corner: Float? = null) = Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
    LightGround(light, { true }, corner)
    FirstWords(light, main, onMain, second, onSecond)
}

/** What the film says, and then the words and buttons of the first page. While it runs a touch anywhere leads to its end. */
@Composable
internal fun FirstWords(
    light: FirstLight, main: String, onMain: (Rect) -> Unit, second: String?, onSecond: (Rect) -> Unit,
    onSample: ((Rect) -> Unit)? = null,
) {
    val clock = light.clock
    val moment = remember { FilmMoment() }
    fun now(): FilmMoment { clock.lay(moment); return moment }
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val (width, height) = with(density) { window.width.toDp() to window.height.toDp() }
    val aside = width > height && height < 720.dp
    val playing by remember(clock) { derivedStateOf { !clock.over } }
    val place = Modifier.fillMaxWidth().onGloballyPositioned { light.wave = it.boundsInRoot() }
    Box(
        Modifier.fillMaxSize().pointerInput(clock) {
            awaitPointerEventScope {
                while (!clock.over) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (!clock.over) { it.consume(); if (it.pressed && !it.previousPressed) clock.skip() } }
            }
        },
    ) {
        val words = @Composable {
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp)) {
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
                }) { onMain(light.button) }
                if (second != null) {
                    val at = remember { arrayOf(Rect.Zero) }
                    Button(second, Modifier.padding(top = 8.dp).fillMaxWidth().onGloballyPositioned { at[0] = it.boundsInRoot() }.comes { it.second }, Tone.Quiet) { onSecond(at[0]) }
                }
                if (onSample != null) {
                    val at = remember { arrayOf(Rect.Zero) }
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).onGloballyPositioned { at[0] = it.boundsInRoot() }
                            .comes { it.second }.press { onSample(at[0]) }.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(R.string.first_look), Vita.type.label) }
                }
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
        if (playing) Titles { now() }
    }
}

/** The two short lines of the film. They take turns in one place, near the thumb, where the button will be, both as large as lets either stand in one line. */
@Composable
private fun Titles(now: () -> FilmMoment) = Box(Modifier.fillMaxSize().clearAndSetSemantics { }.safeDrawingPadding().padding(horizontal = 24.dp)) {
    Text(stringResource(R.string.film_skip), Vita.type.small,
        Modifier.align(Alignment.TopEnd).padding(top = 16.dp).graphicsLayer {
            val frame = now()
            alpha = (1f - frame.pill) * ((frame.written - 0.75f) * 2f).coerceIn(0f, 1f)
        }, color = Vita.colors.muted)
    val lines = listOf<Pair<String, (FilmMoment) -> Float>>(stringResource(R.string.film_there) to { it.there }, stringResource(R.string.film_here) to { it.here })
    val style = Vita.type.headline.copy(lineBreak = Phrases)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val room = LocalWindowInfo.current.containerSize.width - with(density) { 48.dp.toPx() }
    val fits = remember(lines.map { it.first }, style, room, density) {
        (room / lines.maxOf { measurer.measure(it.first, style, softWrap = false, maxLines = 1).size.width }).coerceIn(Smallest, 1f)
    }
    for ((line, seen) in lines) Text(
        line, style.copy(fontSize = style.fontSize * fits, lineHeight = style.lineHeight * fits),
        Modifier.align(Alignment.BottomStart).padding(bottom = 112.dp).graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = seen(now())
            translationY = 16.dp.toPx() * (1f - alpha)
        },
    )
}

/** Smaller than this share a line of the film would rather break. */
private const val Smallest = 0.6f

/** Japanese breaks between phrases, not inside a word. */
internal val Phrases = LineBreak.Heading.copy(wordBreak = LineBreak.WordBreak.Phrase)

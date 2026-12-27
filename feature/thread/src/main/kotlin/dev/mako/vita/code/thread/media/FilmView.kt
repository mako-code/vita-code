package dev.mako.vita.code.thread

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** So long the controls stay over a film that plays. */
private const val ChromeMs = 3_000L

/** A video over the whole screen. It is the same player as in the conversation, so it carries on where it was. */
@Composable
internal fun FilmView(host: ThreadHost, clip: Clip) {
    val parts = host.mediaParts
    val playback = parts.playback
    val scope = rememberCoroutineScope()
    val open = remember { Animatable(0f) }
    var chrome by remember { mutableStateOf(true) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { open.animateTo(1f, Springs.spatial()) }
    // One that has ended begins again.
    LaunchedEffect(clip.key) { if (!playback.holds(clip.key) || playback.ended) playback.toggle(clip) }
    val poster = remember(clip.key) { parts.posters[clip.key]?.let { Posters.kept[it] } }
    /** A finger is on the screen. What it holds must not go. */
    var touched by remember { mutableStateOf(false) }
    /** A service such as Switch Access asked for the controls. It goes through them at its own pace, until a finger comes back. */
    var asked by remember { mutableStateOf(false) }
    FollowPlayback(playback, clip.key)
    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            open.animateTo(0f, Springs.settle())
            if (parts.film === clip) parts.film = null
        }
    }
    Cover(host, darkBars = true, { leave() }) {
        val view = LocalView.current
        // The cover is a window of its own, with its own place for menus.
        val menus = LocalMenus.current
        val services = LocalAccessibilityManager.current
        val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
        LaunchedEffect(chrome, playback.playing, touched, asked, keyboard) {
            if (keyboard) chrome = true
            else if (chrome && playback.playing && !touched && !asked) {
                delay(services?.calculateRecommendedTimeoutMillis(ChromeMs, containsControls = true) ?: ChromeMs)
                // Whoever moves from thing to thing by swiping has to get to them first.
                if (view.context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) chrome = false
            }
        }
        DisposableEffect(playback.playing) {
            view.keepScreenOn = playback.playing
            onDispose { view.keepScreenOn = false }
        }
        BoxWithConstraints(
            Modifier.fillMaxSize().graphicsLayer { alpha = open.value.coerceIn(0f, 1f) }.background(OnPicture.ground)
                .semantics { contentDescription = say(R.string.thread_video, clip.target.name); onClick(say(R.string.thread_show_controls)) { chrome = true; asked = true; true } }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        touched = true
                        asked = false
                        try {
                            while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) Unit
                        } finally {
                            touched = false
                        }
                    }
                }
                .pointerInput(Unit) { detectTapGestures { chrome = !chrome } },
            contentAlignment = Alignment.Center,
        ) {
            val frame = Modifier.size(fitted(parts.sizes[clip.key], maxWidth, maxHeight, enlarge = true))
            VideoSurface(playback, frame)
            // The player has no picture left at the end.
            if (playback.ended && poster != null) Image(poster.image.asImageBitmap(), null, frame, contentScale = ContentScale.Fit)
            val problem = playback.failed
            if (problem != null) Text(problem, Vita.type.body, Modifier.padding(32.dp), color = OnPicture.ink)
            else if (playback.busy) Text(say(R.string.thread_loading), Vita.type.small, color = OnPicture.ink)
            if (playback.ended && problem == null) PlaySign(Modifier.press { playback.toggle(clip) }.semantics { contentDescription = say(R.string.thread_play_2, clip.target.name) })
            val shown = (chrome || !playback.playing) && !leaving
            AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter = fadeIn(Springs.settle()), exit = fadeOut(Springs.quick())) {
                Row(Modifier.fillMaxWidth().bar(top = true).statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.Close, say(R.string.thread_close), tint = OnPicture.ink, onClick = { leave() })
                    Text(clip.target.name, Vita.type.label, Modifier.weight(1f).padding(horizontal = 8.dp), color = OnPicture.ink, maxLines = 1)
                    IconButton(Icons.More, say(R.string.thread_save_or_share), tint = OnPicture.ink) { host.openMediaMenu(clip.target, over = menus) }
                }
            }
            AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(Springs.settle()), exit = fadeOut(Springs.quick())) {
                Row(
                    Modifier.fillMaxWidth().bar(top = false).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val digits = Vita.type.small.copy(fontFeatureSettings = "tnum")
                    val at by remember(playback) { derivedStateOf { clock(playback.positionMs) } }
                    IconButton(if (playback.playing) MediaIcons.Pause else MediaIcons.Play, if (playback.playing) say(R.string.thread_pause) else say(R.string.thread_play), tint = OnPicture.ink) { playback.toggle(clip) }
                    Text(at, digits, color = OnPicture.ink, maxLines = 1)
                    Box(Modifier.weight(1f)) { Scrubber(playback, clip.key, OnPicture.ink, OnPicture.ink.copy(alpha = 0.3f)) }
                    Text(clock(playback.durationMs), digits, color = OnPicture.ink, maxLines = 1)
                }
            }
        }
    }
}

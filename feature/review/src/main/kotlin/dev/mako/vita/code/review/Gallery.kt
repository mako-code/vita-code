package dev.mako.vita.code.review

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.MediaCover
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.label
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class GalleryItem(val name: String, val model: Any?)

/** Pictures raised from any pane or sheet, with their own menus above them. */
@Composable
fun Gallery(items: List<GalleryItem>, start: Int, menu: ((Int) -> Menu)? = null, onClose: () -> Unit) {
    if (items.isEmpty()) return
    MediaCover(darkBars = true, onLeave = onClose) {
        MenuHost {
            val menus = LocalMenus.current
            val origin = rememberOrigin(26.dp, 12.dp)
            val pages = rememberPagerState(start.coerceIn(items.indices)) { items.size }
            var zoomed by remember { mutableStateOf(false) }
            fun open() { menu?.let { menus.open(it(pages.currentPage), origin) } }
            Box(Modifier.fillMaxSize().background(OnPicture.ground)) {
                HorizontalPager(pages, Modifier.fillMaxSize(), userScrollEnabled = !zoomed) { page ->
                    GalleryPage(items[page], onZoom = { zoomed = it }, onClose = onClose, onHold = if (menu == null) null else ({ open() }))
                }
                Row(Modifier.fillMaxWidth().systemBarsPadding().menuOrigin(origin).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.Close, say(R.string.review_gallery_close), tint = OnPicture.ink, onClick = onClose)
                    Text(items[pages.currentPage].name, Vita.type.label, Modifier.weight(1f).padding(horizontal = 8.dp).menuPart(origin, OriginPart.Title), color = OnPicture.ink, maxLines = 1)
                    if (items.size > 1) Text(say(R.string.review_position, grouped(pages.currentPage + 1), grouped(items.size)), Vita.type.small, Modifier.padding(end = 12.dp), color = OnPicture.muted)
                    if (menu != null) IconButton(Icons.More, say(R.string.review_more), tint = OnPicture.ink) { open() }
                }
            }
        }
    }
}

private enum class PictureState { Loading, Ready, Failed }

@Composable
private fun GalleryPage(item: GalleryItem, onZoom: (Boolean) -> Unit, onClose: () -> Unit, onHold: (() -> Unit)?) {
    var attempt by remember(item.model) { mutableIntStateOf(0) }
    key(item.model, attempt) {
        var state by remember { mutableStateOf(PictureState.Loading) }
        // A new address replaces the picture and its zoom. Give the swipe back to the pager with it.
        val zoomed = remember { booleanArrayOf(false) }
        DisposableEffect(Unit) { onDispose { if (zoomed[0]) onZoom(false) } }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ZoomImage(item.model, item.name, dismissable = true, onZoom = { zoomed[0] = it; onZoom(it) }, onClose = onClose, onHold = onHold,
                onResult = { state = if (it) PictureState.Ready else PictureState.Failed })
            when (state) {
                PictureState.Loading -> {
                    var waiting by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { delay(250); waiting = true }
                    if (waiting) Text(say(R.string.review_loading), Vita.type.small, color = OnPicture.ink)
                }
                PictureState.Failed -> Column(Modifier.padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(say(dev.mako.vita.code.core.R.string.core_text_the_picture_couldnt_be_read), Vita.type.body, color = OnPicture.ink)
                    Text(say(R.string.review_try_again), Vita.type.label, Modifier.press(onClick = { onZoom(false); attempt++ }).padding(16.dp), color = OnPicture.ink)
                }
                PictureState.Ready -> Unit
            }
        }
    }
}

@Composable
fun ZoomImage(
    model: Any?, name: String, dismissable: Boolean = false, onZoom: (Boolean) -> Unit = {},
    onClose: () -> Unit = {}, modifier: Modifier = Modifier, onTap: (() -> Unit)? = null,
    onResult: ((Boolean) -> Unit)? = null, onHold: (() -> Unit)? = null,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val scale = remember { Animatable(1f) }
    var at by remember { mutableStateOf(Offset.Zero) }
    var fall by remember { mutableFloatStateOf(0f) }
    var picture by remember { mutableStateOf<Size?>(null) }
    AsyncImage(
        model, name,
        modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTap?.invoke() }, onLongPress = { if (onHold != null) { Haptics.lift(view); onHold() } }, onDoubleTap = { point ->
                    val next = if (scale.value > 1.05f) 1f else 2.6f
                    val from = at
                    val target = if (next == 1f) Offset.Zero else (Offset(size.width / 2f - point.x, size.height / 2f - point.y) * (next - 1f)).within(roomToMove(size.toSize(), picture, next))
                    onZoom(next > 1f)
                    scope.launch { scale.animateTo(next, Springs.spatial()) { val part = if (next == 1f) 1f - (value - 1f) / 1.6f else (value - 1f) / 1.6f; at = from + (target - from) * part.coerceIn(0f, 1f) } }
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var falling = false
                    var way = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (event.changes.count { it.pressed } > 1 || scale.value > 1.01f) {
                            val next = (scale.value * zoom).coerceIn(1f, 8f)
                            // The last finger to go up leaves no centroid. Its NaN would take the picture off the screen for good.
                            val centre = event.calculateCentroid().let { if (it.isSpecified) it - Offset(size.width / 2f, size.height / 2f) else Offset.Zero }
                            at = ((at - centre) * (next / scale.value) + centre + pan).within(roomToMove(size.toSize(), picture, next))
                            scope.launch { scale.snapTo(next) }
                            onZoom(next > 1.01f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (dismissable) {
                            // No finger goes straight or is quite still. A pull is known by its way, and one that went aside first turns the page.
                            val aside = abs(way.x) > viewConfiguration.touchSlop
                            way += pan
                            if (!aside && abs(way.y) > viewConfiguration.touchSlop && abs(way.y) > abs(way.x) * 1.4f && event.changes.none { it.isConsumed }) falling = true
                            if (falling) {
                                fall += pan.y
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (falling) {
                        if (abs(fall) > size.height * 0.14f) onClose() else scope.launch { Animatable(fall).animateTo(0f, Springs.spatial()) { fall = value } }
                    }
                }
            }
            .graphicsLayer {
                val shrink = 1f - (abs(fall) / size.height).coerceIn(0f, 0.4f)
                scaleX = scale.value * shrink
                scaleY = scale.value * shrink
                translationX = at.x
                translationY = at.y + fall
                alpha = 1f - (abs(fall) / size.height).coerceIn(0f, 0.6f)
            },
        contentScale = ContentScale.Fit,
        onSuccess = { state ->
            picture = state.painter.intrinsicSize.takeIf { it.isSpecified && it.minDimension > 0f }
            onResult?.invoke(true)
        },
        // A signed image can still be waiting for its URL.
        onError = { if (model != null) onResult?.invoke(false) },
    )
}

/**
 * How far a picture may move from the middle, to each side: until its edge meets that of the [view]. The [picture] is
 * fitted into the view, so it may leave room beside it, and nobody should end up looking at that alone.
 */
internal fun roomToMove(view: Size, picture: Size?, scale: Float): Offset {
    val fitted = if (picture == null) view else picture * minOf(view.width / picture.width, view.height / picture.height)
    return Offset(((fitted.width * scale - view.width) / 2).coerceAtLeast(0f), ((fitted.height * scale - view.height) / 2).coerceAtLeast(0f))
}

private fun Offset.within(room: Offset) = Offset(x.coerceIn(-room.x, room.x), y.coerceIn(-room.y, room.y))

/** The system's own player and controls. It stops when it leaves the screen, and begins at [played]. */
@Composable
fun VideoPlayer(
    url: String,
    modifier: Modifier = Modifier,
    autoplay: Boolean = true,
    played: MutableIntState = remember(url) { mutableIntStateOf(0) },
    onError: (() -> Unit)? = null,
) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    var running by remember { mutableStateOf(false) }
    val position by rememberUpdatedState(played)
    val failure by rememberUpdatedState(onError)
    val owner by rememberUpdatedState(LocalLifecycleOwner.current)
    val startOnLoad = remember { mutableStateOf(autoplay) }
    AndroidView(
        factory = { context ->
            object : VideoView(context) {
                override fun start() {
                    if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
                    super.start()
                    running = true
                }

                override fun pause() {
                    if (isPlaying) position.intValue = currentPosition
                    super.pause()
                    running = false
                }

                override fun seekTo(msec: Int) {
                    super.seekTo(msec)
                    position.intValue = msec
                }
            }.apply {
                setMediaController(MediaController(context).also { it.setAnchorView(this) })
                setOnErrorListener { _, _, _ ->
                    running = false
                    failure?.invoke()
                    failure != null
                }
                setOnCompletionListener {
                    running = false
                    position.intValue = 0
                }
                setOnPreparedListener {
                    // Show a frame even while paused. A background load cannot restart playback.
                    seekTo(position.intValue.coerceAtLeast(1))
                    if (startOnLoad.value) {
                        startOnLoad.value = false
                        start()
                    }
                }
            }.also { view = it }
        },
        modifier = modifier,
        update = {
            if (it.tag != url) {
                running = false
                it.tag = url
                startOnLoad.value = autoplay
                it.setVideoPath(url)
            }
        },
    )
    LifecycleResumeEffect(view) {
        val player = view
        onPauseOrDispose {
            if (player != null) {
                startOnLoad.value = false
                if (running) player.pause()
            }
        }
    }
    // The controller can pause, seek and restart on its own. Only sample an active film.
    if (running) WhileSeen(view) {
        val player = view ?: return@WhileSeen
        while (running) {
            if (player.isPlaying) position.intValue = player.currentPosition
            delay(500)
        }
    }
    DisposableEffect(Unit) { onDispose { view?.stopPlayback() } }
}

package dev.mako.vita.code.thread

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Size as CoilSize
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.picture
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.Scope
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** One picture for the viewer: a file of the machine, an address on the web, or a file on this phone. */
class GalleryImage(val name: String, val asset: AssetRef? = null, val url: String? = null, val file: File? = null, val mimeType: String? = null) {
    internal val target = MediaTarget(name, mimeType ?: mimeTypeOf(name), asset, url?.let(::plainSvg), file)

    internal constructor(target: MediaTarget) : this(target.name, target.asset, target.url, target.file, target.mimeType)

    /** What is known of it on the wall of pictures. */
    internal var note: PictureNote? = null
}

internal class GalleryCall(val images: List<GalleryImage>, val start: Int, val origin: Rect?)

/** Shows pictures over the whole screen, the [start]th first. It grows out of [origin], which is in root coordinates. */
fun ThreadHost.openGallery(images: List<GalleryImage>, start: Int, origin: Rect?) {
    if (images.isEmpty()) return
    mediaParts.gallery = GalleryCall(images, start.coerceIn(images.indices), origin?.takeIf { it.width > 1f && it.height > 1f })
}

/** A square ARGB preview takes at most 9, 16 or 25 MiB. Detail comes from the region reader. */
internal fun previewEdge(heap: Long): Int = when {
    heap < 192L * 1024 * 1024 -> 1536
    heap < 384L * 1024 * 1024 -> 2048
    else -> 2560
}

/**
 * A picture for the viewer, which shows [standIn] from memory until it is there. One picture can take most of the image
 * cache, and Coil would also hand a whole one to every thumbnail with its [key]. So it takes what memory has when that is
 * good enough, but is not put there itself: its pixels go with its page, and are read from this phone's disk the next time.
 */
internal fun viewerPicture(context: Context, model: Any, key: String, refresh: Boolean, standIn: String = key): ImageRequest.Builder =
    ImageRequest.Builder(context).picture(model, key, refresh).placeholderMemoryCacheKey(standIn).memoryCachePolicy(CachePolicy.READ_ONLY)

/** The whole picture, with no side longer than [edge]. A drawing made of lines is drawn as large as its place instead. */
internal fun wholePicture(context: Context, model: Any, key: String, mimeType: String, refresh: Boolean, standIn: String = key, edge: Int = previewEdge(Runtime.getRuntime().maxMemory())): ImageRequest =
    viewerPicture(context, model, key, refresh, standIn).maxBitmapSize(CoilSize(edge, edge))
        .apply { if (mimeType != "image/svg+xml") size(CoilSize.ORIGINAL) }.build()

private const val MostZoom = 8f
private const val TapZoom = 2.6f

/** How far one picture is zoomed and moved. Changes are read while drawing only. */
@Stable
private class Zoom {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    val zoomed: Boolean get() = scale > 1.01f

    /** Keeps the edge of the picture at the edge of the screen or beyond it. */
    fun held(at: Offset, scale: Float, screen: Size, picture: Size): Offset {
        val x = ((picture.width * scale - screen.width) / 2).coerceAtLeast(0f)
        val y = ((picture.height * scale - screen.height) / 2).coerceAtLeast(0f)
        return Offset(at.x.coerceIn(-x, x), at.y.coerceIn(-y, y))
    }

    suspend fun animate(to: Float, at: Offset) {
        val from = scale
        val start = offset
        Animatable(0f).animateTo(1f, Springs.spatial()) {
            scale = (from + (to - from) * value).coerceAtLeast(1f)
            offset = start + (at - start) * value
        }
    }
}

private fun fit(picture: Size, screen: Size): Size {
    if (picture.width <= 0 || picture.height <= 0) return screen
    val scale = minOf(screen.width / picture.width, screen.height / picture.height)
    return Size(picture.width * scale, picture.height * scale)
}

@Composable
internal fun GalleryView(host: ThreadHost, call: GalleryCall, onGone: () -> Unit = { if (host.mediaParts.gallery === call) host.mediaParts.gallery = null }) {
    val scope = rememberCoroutineScope()
    val open = rememberCoverMotion(onGone)
    var pull by remember { mutableStateOf(Offset.Zero) }
    var returning by remember { mutableStateOf<Job?>(null) }
    var chrome by remember { mutableStateOf(true) }
    fun pullTo(at: Offset) {
        returning?.cancel()
        returning = null
        pull = at
    }
    // Android can take over a drag to go Home before the viewer gets the finger up.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        pullTo(Offset.Zero)
        chrome = true
    }
    val pages = rememberPagerState(call.start) { call.images.size }
    val zooms = remember { HashMap<Int, Zoom>() }
    fun zoom(page: Int) = zooms.getOrPut(page) { Zoom() }
    // Derived, so that a pinch or a pull composes nothing while it moves.
    // An upward or leftward pull multiplied by zero can end at -0f. Offset compares packed bits.
    val resting by remember { derivedStateOf { pull.x == 0f && pull.y == 0f } }
    val still by remember { derivedStateOf { resting && !zoom(pages.currentPage).zoomed } }
    var comparing by remember { mutableStateOf<PictureNote?>(null) }
    var closingComparison by remember { mutableStateOf(false) }
    val shown = call.images[pages.currentPage].note
    if (shown?.copy?.available() == false || comparing?.earlier?.copy?.available() == false) {
        LaunchedEffect(call) { onGone() }
        return
    }
    Cover(host, darkBars = true, { if (comparing != null) closingComparison = true else open.leave() }) {
        Box(
            Modifier.fillMaxSize().drawBehind {
                val away = (hypot(pull.x, pull.y) / size.height * 1.8f).coerceIn(0f, 0.85f)
                drawRect(OnPicture.ground, alpha = open.value.coerceIn(0f, 1f) * (1f - away))
            },
        ) {
            HorizontalPager(pages, Modifier.fillMaxSize(), userScrollEnabled = still, beyondViewportPageCount = 0) { page ->
                val image = call.images[page]
                val target = image.target
                val sizes = (image.note?.host ?: host).mediaParts.sizes
                Picture(
                    image.note?.host ?: host, target, zoom(page), current = page == pages.currentPage, note = image.note,
                    onTap = { chrome = !chrome }, showControls = { chrome = true }, onPull = { pullTo(it) },
                    onRelease = { velocity, height ->
                        if (abs(pull.y) > height * 0.13f || velocity > 1_800f) open.leave()
                        else returning = scope.launch {
                            val from = pull
                            Animatable(1f).animateTo(0f, Springs.spatial()) { pull = from * value }
                        }
                    },
                    Modifier.graphicsLayer {
                        val t = open.value
                        val shrink = 1f - (hypot(pull.x, pull.y) / size.height * 0.5f).coerceIn(0f, 0.4f)
                        // It returns into the thing it came from only while that is what it shows.
                        val origin = call.origin?.takeIf { page == call.start }
                        val held = zoom(page)
                        if (origin != null) {
                            val known = sizes[target.key]
                            val shown = fit(if (known != null) Size(known.width.toFloat(), known.height.toFloat()) else origin.size, size)
                            val small = maxOf(origin.width / shown.width, origin.height / shown.height) / (if (t < 1f) held.scale else 1f).coerceAtLeast(1f)
                            val scale = small + (shrink - small) * t
                            scaleX = scale
                            scaleY = scale
                            translationX = pull.x * t + (origin.center.x - size.width / 2) * (1f - t) - held.offset.x * scale * (1f - t)
                            translationY = pull.y * t + (origin.center.y - size.height / 2) * (1f - t) - held.offset.y * scale * (1f - t)
                            alpha = (t * 5f).coerceIn(0f, 1f)
                        } else {
                            val scale = shrink * (0.94f + 0.06f * t)
                            scaleX = scale
                            scaleY = scale
                            translationX = pull.x
                            translationY = pull.y
                            alpha = t.coerceIn(0f, 1f)
                        }
                    },
                )
            }
            val image = call.images[pages.currentPage]
            val target = image.target
            val note = image.note
            val owner = note?.host ?: host
            val shown = chrome && !open.leaving && resting && comparing == null
            AnimatedVisibility(shown, enter = fadeIn(Springs.settle()), exit = fadeOut(Springs.quick())) {
                Row(
                    Modifier.fillMaxWidth().bar(top = true).statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(Icons.Close, say(R.string.thread_close), tint = OnPicture.ink, onClick = { open.leave() })
                    Text(note?.title ?: target.name, Vita.type.label, Modifier.weight(1f).padding(horizontal = 8.dp), color = OnPicture.ink, maxLines = 1)
                    if (call.images.size > 1) {
                        Text(
                            say(R.string.thread_of, pages.currentPage + 1, call.images.size), Vita.type.small.copy(fontFeatureSettings = "tnum"),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(end = 14.dp), color = OnPicture.muted, maxLines = 1,
                        )
                    }
                }
            }
            AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(Springs.settle()), exit = fadeOut(Springs.quick())) {
                // Keep the caption below the close button and give the actions their height first.
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 56.dp).bar(top = false).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (note != null) key(note) {
                        Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            NoteWords(note) { open.leave(); note.show() }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Labelled(MediaIcons.Save, say(R.string.thread_save), Modifier.weight(1f)) { owner.save(target) }
                        Labelled(Icons.Share, say(R.string.thread_share), Modifier.weight(1f)) { owner.share(target) }
                        if (owner.may(Scope.OrchestrationOperate)) Labelled(Icons.Plus, say(R.string.thread_add_to_chat), Modifier.weight(1f)) { owner.addToChat(target) }
                        if (note?.earlier != null) Labelled(Icons.Compare, say(R.string.thread_gallery_compare), Modifier.weight(1f)) { comparing = note }
                    }
                }
            }
            comparing?.let {
                Comparing(it, closingComparison, onLeave = { closingComparison = true }) {
                    comparing = null
                    closingComparison = false
                }
            }
        }
    }
}

/** How far a bar runs out over the picture. */
private val BarFade = 32.dp

/** Lets white text stand on any picture. Past the words the bar runs out softly, or a picture that is zoomed in would have an edge there. */
internal fun Modifier.bar(top: Boolean): Modifier = drawBehind {
    val fade = BarFade.toPx() / size.height
    val veil = OnPicture.veil
    val stops = arrayOf(0f to veil, 1f - fade to veil, 1f - fade * 0.55f to veil.copy(alpha = veil.alpha * 0.5f), 1f - fade * 0.2f to veil.copy(alpha = veil.alpha * 0.1f), 1f to Color.Transparent)
    drawRect(if (top) Brush.verticalGradient(*stops) else Brush.verticalGradient(*stops, startY = size.height, endY = 0f))
}.padding(top = if (top) 0.dp else BarFade, bottom = if (top) BarFade else 0.dp)

@Composable
internal fun Labelled(icon: String, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.press(onClick = onClick).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(icon, size = 24.dp, color = OnPicture.ink)
        Text(label, Vita.type.small.copy(textAlign = TextAlign.Center), color = OnPicture.ink, maxLines = 2)
    }
}

@Composable
private fun Picture(
    host: ThreadHost, target: MediaTarget, zoom: Zoom, current: Boolean, note: PictureNote? = null,
    onTap: () -> Unit, showControls: () -> Unit, onPull: (Offset) -> Unit, onRelease: (velocity: Float, height: Int) -> Unit, modifier: Modifier,
) {
    if (note != null && !note.copy.available()) return
    if (note?.copy?.picture?.film == true) return FilmStill(host, note, onTap, modifier)
    val scope = rememberCoroutineScope()
    val asset = rememberThreadAsset(host, target.asset)
    val sizes = host.mediaParts.sizes
    val model = target.file ?: asset.url?.url ?: target.url
    val key = asset.key ?: target.key
    var decoded by remember(model, key, asset.round) { mutableStateOf(false) }
    LaunchedEffect(current) { if (!current && zoom.zoomed) { zoom.scale = 1f; zoom.offset = Offset.Zero } }
    fun picture(screen: Size): Size = sizes[target.key]?.let { fit(Size(it.width.toFloat(), it.height.toFloat()), screen) } ?: screen
    Box(
        Modifier.fillMaxSize()
            .pointerInput(zoom, model, key, asset.round) {
                detectTapGestures(onTap = { if (decoded) onTap() else showControls() }, onDoubleTap = { point ->
                    val screen = Size(size.width.toFloat(), size.height.toFloat())
                    val to = if (zoom.zoomed) 1f else TapZoom
                    val at = if (to == 1f) Offset.Zero else zoom.held((Offset(screen.width / 2, screen.height / 2) - point) * (to - 1f), to, screen, picture(screen))
                    scope.launch { zoom.animate(to, at) }
                })
            }
            .pointerInput(zoom) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val screen = Size(size.width.toFloat(), size.height.toFloat())
                    val speed = VelocityTracker()
                    var pulling = false
                    var moved = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan()
                        if (event.changes.count { it.pressed } > 1 || (zoom.zoomed && !pulling)) {
                            val next = (zoom.scale * event.calculateZoom()).coerceIn(1f, MostZoom)
                            val middle = event.calculateCentroid(useCurrent = true).let { if (it == Offset.Unspecified) Offset(screen.width / 2, screen.height / 2) else it } - Offset(screen.width / 2, screen.height / 2)
                            val at = (zoom.offset - middle) * (next / zoom.scale) + middle + pan
                            zoom.offset = zoom.held(at, next, screen, picture(screen))
                            zoom.scale = next
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else {
                            moved += pan
                            if (!pulling && abs(moved.y) > viewConfiguration.touchSlop && abs(moved.y) > abs(moved.x) * 1.4f && event.changes.none { it.isConsumed }) {
                                pulling = true
                                moved = Offset.Zero
                            }
                            if (pulling) {
                                event.changes.firstOrNull()?.let { speed.addPosition(it.uptimeMillis, it.position) }
                                event.changes.forEach { it.consume() }
                                onPull(moved)
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (pulling) onRelease(abs(speed.calculateVelocity().y), size.height)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val problem = when {
            asset.unavailable -> asset.problem?.let { say(R.string.thread_this_picture_cant_be_shown, it) }
                ?: say(R.string.thread_this_picture_cant_be_shown_2)
            model == null && target.asset == null -> say(R.string.thread_this_picture_cant_be_shown_2)
            else -> null
        }
        // With the whole picture out of reach, the small copy of the wall is better than none. It stays until the whole one is there.
        var recovering by remember(target.key) { mutableStateOf(false) }
        LaunchedEffect(problem != null) { if (problem != null) recovering = true }
        var failedPreview by remember(asset, asset.round) { mutableStateOf(false) }
        val kept = if (!failedPreview && (problem != null || recovering)) host.savedPreview(target.asset, note?.copy) else null
        if (note != null) LaunchedEffect(problem, kept) { note.trouble = if (kept == null || problem == null) null else asset.problem ?: say(R.string.thread_gallery_copy, host.machine) }
        // Only one of the two says its name, or it would be read twice.
        if (kept != null) AsyncImage(
            remember(kept) { ImageRequest.Builder(host.graph.context).data(kept.file).memoryCacheKey(kept.name).build() },
            target.name.takeIf { problem != null || model == null },
            modifier.fillMaxSize().zoomed(zoom), contentScale = ContentScale.Fit, onError = { failedPreview = true },
        )
        if (problem != null) {
            if (current) LaunchedEffect(Unit) { showControls() }
            if (kept == null) Column(Modifier.padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(problem, Vita.type.body.copy(textAlign = TextAlign.Center), color = OnPicture.ink)
                if (asset.canRetry) Text(say(R.string.thread_try_again), Vita.type.label, Modifier.press(onClick = asset::retry).padding(16.dp), color = OnPicture.ink)
            }
        } else if (model != null) {
            val context = LocalContext.current
            val request = remember(model, key, target.mimeType, asset.round) {
                wholePicture(context, model, key, target.mimeType, asset.round > 0, standIn = note?.copy?.name ?: key)
            }
            var small by remember(request) { mutableStateOf<SuccessResult?>(null) }
            var room by remember { mutableStateOf(IntSize.Zero) }
            var sharp by remember(request) { mutableStateOf<SharpPart?>(null) }
            LaunchedEffect(small, current) {
                val loaded = small?.takeIf { current } ?: return@LaunchedEffect
                snapshotFlow { zoom.zoomed }.collectLatest { zoomed ->
                    if (!zoomed) return@collectLatest
                    try {
                        WholePicture.use(context, target, loaded.diskCacheKey) { whole ->
                            snapshotFlow { Triple(zoom.scale, zoom.offset, room) }.collectLatest { (scale, offset, space) ->
                                // Wait for the gesture to settle before decoding another tile.
                                delay(120)
                                val place = placeIn(space, IntSize(loaded.image.width, loaded.image.height))
                                val seen = seenOf(place, space, scale, offset)
                                sharp = if (place.width * scale <= loaded.image.width || seen.isEmpty) null else whole.read(place, seen, scale)
                            }
                        }
                    } finally {
                        sharp = null
                    }
                }
            }
            AsyncImage(
                request, target.name,
                modifier.fillMaxSize().onSizeChanged { room = it }.zoomed(zoom).drawWithContent {
                    drawContent()
                    sharp?.run { draw() }
                },
                contentScale = ContentScale.Fit,
                onSuccess = {
                    decoded = true
                    asset.loaded()
                    if (note == null) host.keepDisplayed(target, asset.url)
                    recovering = false
                    small = it.result.takeIf { result -> result.isSampled }
                    if (target.key !in sizes) sizes[target.key] = MediaSize(it.result.image.width, it.result.image.height)
                },
                onError = { asset.failed() },
            )
        }
        if (kept != null) PreviewMark(loading = problem == null, onRetry = if (asset.canRetry) asset::retry else null)
        else if (current && problem == null && !decoded) {
            // Signing the URL and decoding the picture can both take time. Avoid a flash on a cache hit.
            var waiting by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(250)
                waiting = true
                showControls()
            }
            if (waiting) Text(say(R.string.thread_loading), Vita.type.small, color = OnPicture.ink)
        }
    }
}

/** The same place in the picture, whichever copy of it shows. */
private fun Modifier.zoomed(zoom: Zoom): Modifier = graphicsLayer {
    scaleX = zoom.scale
    scaleY = zoom.scale
    translationX = zoom.offset.x
    translationY = zoom.offset.y
}

/** Says that this is only the small copy, with the way to the whole picture right beside it. Below the bar, so that it covers little of the picture. */
@Composable
private fun BoxScope.PreviewMark(loading: Boolean, onRetry: (() -> Unit)?) {
    Row(
        Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 68.dp, start = 16.dp, end = 16.dp).background(OnPicture.veil, CircleShape).padding(start = 18.dp, end = if (onRetry == null) 18.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            listOfNotNull(say(R.string.thread_detail_preview), say(R.string.thread_detail_loading_original).takeIf { loading }).joinToString(" · "), Vita.type.small,
            Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }.padding(vertical = 14.dp), color = OnPicture.muted, maxLines = 2,
        )
        if (onRetry != null) Text(say(R.string.thread_try_again), Vita.type.label, Modifier.press(onClick = onRetry).padding(horizontal = 14.dp, vertical = 14.dp), color = OnPicture.ink, maxLines = 1)
    }
}

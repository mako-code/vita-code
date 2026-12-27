package dev.mako.vita.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.BitmapImage
import coil3.Image
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.PictureHosts
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdImageSource
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.classifyImage
import dev.mako.vita.protocol.endOfName
import dev.mako.vita.protocol.strangerHost

@Composable
internal fun MediaBlock(block: MdBlock.Media) {
    val host = LocalMarkdown.current
    val slot = host.media
    if (slot != null) {
        slot(block, Modifier.fillMaxWidth())
        return
    }
    val source = (classifyImage(block.url) as? MdImageSource.Direct)?.url
    val actions = rememberLinkActions()
    if (block.kind != MdMediaKind.Image) {
        Chip(block.alt.ifEmpty { if (block.kind == MdMediaKind.Video) say(R.string.core_text_video) else say(R.string.core_text_sound) }, icon = if (block.kind == MdMediaKind.Video) FileIcons.Film else FileIcons.Sound) { actions.open(block.url) }
        return
    }
    val link = block.link
    val hosts = PictureHosts.of(LocalContext.current)
    val shown by hosts.shown.collectAsStateWithLifecycle()
    val from = remember(source) { source?.let { strangerHost(it) } }?.takeIf { it !in shown }
    MarkdownPicture(
        source, block.alt, host.mediaSize(block.url), unavailable = source == null, from = from, onShow = { from?.let(hosts::show) },
        onLongPress = { actions.menu(link ?: block.url) }, onTap = { if (link != null) actions.open(link) else host.onImage(block) },
    )
}

/** What a tap on a picture that waits for one does. A long host keeps its end, which says whose it is. */
fun loadFrom(host: String): String = say(R.string.core_text_load_from, endOfName(host, 48))

private const val HostMark = "\u0000"

/** Stands in the frame of a picture from the web host [from] until a tap fetches it. */
@Composable
fun PictureFrom(from: String, modifier: Modifier = Modifier) {
    Box(modifier.background(Vita.colors.raised), contentAlignment = Alignment.Center) {
        val style = Vita.type.label.copy(color = Vita.colors.ink, textAlign = TextAlign.Center)
        val smaller = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = style.fontSize, stepSize = 1.sp)
        val whole = loadFrom(from)
        // The host has a line of its own. In a narrow tile it gets smaller first, and if it must be cut it loses its beginning, never the end that says whose it is.
        Column(Modifier.padding(8.dp).clearAndSetSemantics { text = AnnotatedString(whole) }, horizontalAlignment = Alignment.CenterHorizontally) {
            say(R.string.core_text_load_from, HostMark).split(HostMark).map { it.trim() }.forEachIndexed { at, words ->
                if (at == 1) BasicText(from, style = style, maxLines = 1, overflow = TextOverflow.StartEllipsis, autoSize = smaller)
                if (words.isNotEmpty()) BasicText(words, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = smaller)
            }
        }
    }
}

/**
 * An image of a text with its description below. It takes its final space from [size] before anything
 * has loaded, so nothing below it moves.
 *
 * @param url null while the address is still being asked for.
 * @param key names the picture for the caches when [url] changes though the picture does not.
 * @param problem says why it is [unavailable], when there is something to do about it.
 * @param from the web host that is not asked for the picture before a tap, which [onShow] is told of.
 * @param onLoaded gets the size of the picture, and [onFailed] is told when [url] shows none. A tap then asks for it again.
 * @param onRetry requests a new signed address. Direct links retry the existing address.
 * @param refresh skips previously downloaded bytes when retrying a failed decode.
 * @param onTap gets where the picture is on screen, for the viewer to grow out of.
 */
@Composable
fun MarkdownPicture(
    url: String?,
    alt: String,
    size: IntSize?,
    modifier: Modifier = Modifier,
    key: String? = url,
    unavailable: Boolean = false,
    problem: String? = null,
    from: String? = null,
    onShow: () -> Unit = {},
    onLongPress: (() -> Unit)? = null,
    onLoaded: (IntSize) -> Unit = {},
    onFailed: () -> Unit = {},
    onRetry: (() -> Unit)? = null,
    refresh: Boolean = false,
    onTap: (Rect) -> Unit = {},
) {
    val colors = Vita.colors
    val memory = PictureMemory.of(LocalContext.current)
    val look = remember(key) { key?.let(memory::look) }
    var decoded by remember(key) { mutableStateOf<IntSize?>(null) }
    var retrying by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    var loaded by remember(key) { mutableStateOf(false) }
    val bounds = remember { arrayOf(Rect.Zero) }
    val broken = unavailable || failed
    val retryable = if (unavailable) onRetry != null else failed
    val own = size ?: look?.let { IntSize(it.width, it.height) } ?: decoded
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PictureStage(listOf(shapeOf(own)), widest = own?.width?.dp ?: Dp.Infinity, tallest = 480.dp) { _, _, shape ->
            Box(
                Modifier.fillMaxSize().onGloballyPositioned { bounds[0] = it.boundsInRoot() }.clip(shape).then(if (broken) Modifier.background(colors.raised) else Modifier)
                    .semantics { contentDescription = alt.ifEmpty { say(R.string.core_text_image) } }
                    .touchRow(
                        enabled = !unavailable || retryable, label = if (retryable) say(R.string.core_guest_again) else from?.let(::loadFrom) ?: say(R.string.core_text_view), inset = 0.dp, covered = true, onLongPress = onLongPress,
                    ) {
                        when {
                            broken && onRetry != null -> onRetry()
                            failed -> { retrying = true; failed = false }
                            from != null -> onShow()
                            else -> onTap(bounds[0])
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (broken) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (problem != null) say(R.string.core_text_image_unavailable, problem) else say(R.string.core_text_image_unavailable_2),
                            Vita.type.small.copy(textAlign = TextAlign.Center), color = colors.muted,
                        )
                        if (retryable) Text(say(R.string.core_guest_again), Vita.type.label, color = colors.ink)
                    }
                } else if (from != null) {
                    PictureFrom(from, Modifier.matchParentSize())
                } else {
                    // Once the picture is there nothing may show through its clear parts.
                    if (!loaded) PictureGround(look, shape)
                    if (url != null) {
                        AsyncImage(
                            ImageRequest.Builder(LocalContext.current).picture(url, key, refresh || retrying).crossfade(180).build(),
                            null, Modifier.matchParentSize(), contentScale = ContentScale.Fit,
                            onSuccess = {
                                val found = IntSize(it.result.image.width, it.result.image.height)
                                // Later loads report the size drawn, which would change the frame again.
                                if (decoded == null) decoded = found
                                loaded = true
                                if (key != null) (own ?: found).let { real -> memory.learn(key, it.result.image, real) }
                                onLoaded(found)
                            },
                            onError = {
                                failed = true
                                onFailed()
                            },
                        )
                    }
                }
            }
        }
        if (alt.isNotEmpty() && !isFileName(alt)) Text(alt, Vita.type.small, color = colors.muted)
    }
}

/** Learns a picture the loader has just drawn. Drawings made of lines have no pixels to look at. */
fun PictureMemory.learn(key: String, image: Image, size: IntSize) {
    (image as? BitmapImage)?.bitmap?.let { learn(key, it, size.width, size.height) }
}

private val FileName = Regex("^\\S*\\.[A-Za-z0-9]{2,5}$")

/** A description that only repeats the name of the file says nothing to a reader. A screen reader still says it. */
fun isFileName(alt: String): Boolean = FileName.matches(alt.trim())

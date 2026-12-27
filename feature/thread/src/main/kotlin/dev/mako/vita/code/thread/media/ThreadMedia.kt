package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.PictureHosts
import dev.mako.vita.code.ui.LocalMarkdown
import dev.mako.vita.code.ui.MarkdownPicture
import dev.mako.vita.code.ui.PictureFrom
import dev.mako.vita.code.ui.PictureGround
import dev.mako.vita.code.ui.PictureMemory
import dev.mako.vita.code.ui.PictureStage
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.isFileName
import dev.mako.vita.code.ui.learn
import dev.mako.vita.code.ui.loadFrom
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.picture
import dev.mako.vita.code.ui.shapeOf
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.ViewedImage
import dev.mako.vita.protocol.imageSizeKey
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.resolveViewedImageAsset
import dev.mako.vita.protocol.strangerHost
import dev.mako.vita.protocol.turnItemNeedsDetailFetch
import dev.mako.vita.protocol.turnItemOutputImages
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val ThreadHost.pictureHosts: PictureHosts get() = PictureHosts.of(graph.context)

/** The web host that [target] would be fetched from and that is none of this computer's own, or null. */
internal fun ThreadHost.strangerOf(target: MediaTarget?): String? = target?.url?.let { strangerHost(it, listOfNotNull(connection.baseUrl.toHttpUrlOrNull()?.host)) }

/** The web host whose answer [target] waits for until a tap, or null when it may be fetched. A sound is fetched by its own Play. */
@Composable
internal fun ThreadHost.heldFrom(target: MediaTarget?): String? {
    // Most of what a thread shows comes from the computer and has no address of its own.
    if (target?.url == null) return null
    val shown by pictureHosts.shown.collectAsStateWithLifecycle()
    val base = connection.baseUrl
    return remember(target, base) { strangerOf(target) }?.takeIf { it !in shown }
}

/**
 * A picture, video or sound inside an answer. It takes its space from [sizes], which the machine
 * recorded with the message, before anything has loaded.
 */
@Composable
fun ThreadMedia(host: ThreadHost, media: MdBlock.Media, sizes: Map<String, MediaSize>?, modifier: Modifier) {
    val cwd = host.cwd
    val target = remember(media, cwd) { mediaTarget(media, host.environmentId, host.threadId, cwd) }
    if (target == null) return MarkdownPicture(null, media.alt, null, modifier, unavailable = true)
    val markdown = LocalMarkdown.current
    val link = media.link
    val origin = rememberOrigin(16.dp, 0.dp)
    fun menu() = host.openMediaMenu(target, origin)
    val from = host.heldFrom(target)
    when (media.kind) {
        MdMediaKind.Image -> {
            val asset = rememberThreadAsset(host, target.asset)
            val preview = if (asset.unavailable) host.savedPreview(target.asset) else null
            val known = host.sizeOf(target, asset, sizes?.get(imageSizeKey(media.url)))
            MarkdownPicture(
                preview?.file?.absolutePath ?: asset.url?.url ?: target.url, media.alt, known?.let { IntSize(it.width, it.height) }, modifier.menuOrigin(origin),
                key = preview?.name ?: asset.key ?: target.key, unavailable = asset.unavailable && preview == null, problem = asset.problem,
                from = from, onShow = { from?.let(host.pictureHosts::show) },
                onLongPress = { menu() },
                onLoaded = {
                    if (preview == null) {
                        asset.loaded()
                        host.keepDisplayed(target, asset.url)
                        if (known == null) host.mediaParts.sizes[target.key] = MediaSize(it.width, it.height)
                    }
                },
                // An address on the web is as good as it was. Only one that was signed can be signed again.
                onFailed = { if (target.asset != null && preview == null) asset.failed() },
                onRetry = if (asset.canRetry) asset::retry else null, refresh = asset.round > 0,
            ) { origin ->
                // A picture that is a link is there to be followed.
                if (link == null || !markdown.onLink(link)) host.openWithOthers(media, target, sizes, origin)
            }
        }
        // The first frame of a film is fetched as a picture is.
        MdMediaKind.Video -> if (from != null) {
            val known = host.sizeOf(target, null, sizes?.get(imageSizeKey(media.url)))
            MarkdownPicture(null, media.alt, known?.let { IntSize(it.width, it.height) }, modifier, from = from, onShow = { host.pictureHosts.show(from) })
        } else {
            val asset = rememberThreadAsset(host, target.asset)
            sizes?.get(imageSizeKey(media.url))?.let { if (target.key !in host.mediaParts.sizes) host.mediaParts.sizes[target.key] = it }
            Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoTile(host, remember(target) { Clip(target.key, target, video = true) }, asset, Modifier.menuOrigin(origin), onLongPress = { menu() })
                if (media.alt.isNotEmpty() && !isFileName(media.alt)) Text(media.alt, Vita.type.small, color = Vita.colors.muted)
            }
        }
        MdMediaKind.Audio -> {
            val asset = rememberThreadAsset(host, target.asset)
            val path = target.path
            SoundCard(
                host, remember(target) { Clip(target.key, target, video = false) }, say(R.string.thread_sound), modifier.menuOrigin(origin),
                unavailable = if (asset.unavailable) say(R.string.thread_sound_unavailable, asset.problem.orEmpty()).trim() else null, onLongPress = { menu() },
                onOpen = if (path != null && cwd != null) ({ host.navigator.open(Route.File(host.environmentId, cwd, path, host.threadId)) }) else null,
            )
        }
    }
}

/** Opens a picture together with the others of its message, in the order they are read. */
private fun ThreadHost.openWithOthers(media: MdBlock.Media, target: MediaTarget, sizes: Map<String, MediaSize>?, origin: Rect) {
    mediaParts.scope.launch {
        val rows = states.value.rows
        val all = withContext(Dispatchers.Default) {
            val item = rows.lastOrNull { row -> row.item.text.orEmpty().contains(media.url) && (sizes == null || row.item.mediaSizes === sizes) }?.item
                ?: rows.lastOrNull { row -> row.item.text.orEmpty().contains(media.url) }?.item
            val sent = item?.attachments.orEmpty().filter(::isPicture).map { MediaTarget(it.name, it.mimeType, asset = attachmentRef(environmentId, it.id, it.name, it.mimeType)) }
            // Paging through the others must not fetch what still waits for its own tap.
            val shown = pictureHosts.shown.value
            sent + parseMarkdown(item?.text.orEmpty()).filterIsInstance<MdBlock.Media>().filter { it.kind == MdMediaKind.Image }.mapNotNull { mediaTarget(it, environmentId, threadId, cwd) }
                .filter { strangerOf(it).let { from -> from == null || from in shown } }
        }
        val at = all.indexOfFirst { it.key == target.key }
        if (at < 0) openGallery(listOf(GalleryImage(target)), 0, origin) else openGallery(all.map(::GalleryImage), at, origin)
    }
}

/** The size of a picture as far as anyone knows it: the machine, what was seen in this conversation, or an earlier visit. */
@Composable
internal fun ThreadHost.sizeOf(target: MediaTarget?, asset: ThreadAsset?, said: MediaSize? = null): MediaSize? {
    if (target == null) return null
    val memory = PictureMemory.of(LocalContext.current)
    val seen = remember(target.key) { memory.look(target.key)?.let { MediaSize(it.width, it.height) } }
    return said ?: asset?.url?.size ?: mediaParts.sizes[target.key] ?: seen
}

/** One picture that fills its frame, which has its proportions. [target] is null while there is nothing to ask for yet. */
@Composable
internal fun Thumbnail(host: ThreadHost, target: MediaTarget?, description: String, modifier: Modifier, shape: Shape = Shapes.image, more: Int = 0, asset: ThreadAsset = rememberThreadAsset(host, target?.asset), scale: ContentScale = ContentScale.Crop, onOpen: (Rect) -> Unit) {
    val colors = Vita.colors
    val context = LocalContext.current
    val memory = PictureMemory.of(context)
    var failedPreview by remember(asset, asset.round) { mutableStateOf(false) }
    val preview = if (asset.unavailable && !failedPreview) host.savedPreview(target?.asset) else null
    val missing = asset.unavailable && preview == null
    val model = preview?.file ?: target?.file ?: asset.url?.url ?: target?.url
    val key = preview?.name ?: asset.key ?: target?.key
    val look = remember(target?.key) { target?.let { memory.look(it.key) } }
    var loaded by remember(key) { mutableStateOf(false) }
    val bounds = remember { arrayOf(Rect.Zero) }
    val origin = rememberOrigin(16.dp, 0.dp)
    val from = host.heldFrom(target)
    Box(
        modifier.menuOrigin(origin).clip(shape).onGloballyPositioned { bounds[0] = it.boundsInRoot() }.then(if (missing) Modifier.background(colors.raised) else Modifier)
            .semantics { contentDescription = description }
            .then(
                if (target == null) Modifier else Modifier.touchRow(
                    enabled = from != null || !missing || asset.canRetry,
                    label = from?.let(::loadFrom) ?: if (missing && asset.canRetry) say(R.string.thread_try_again) else say(R.string.thread_view), inset = 0.dp, covered = true,
                    onLongPress = { host.openMediaMenu(target, origin) },
                ) { if (from != null) host.pictureHosts.show(from) else if (missing) asset.retry() else onOpen(bounds[0]) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (from != null) {
            PictureFrom(from, Modifier.fillMaxSize())
        } else if (missing) {
            Text(say(R.string.thread_image_unavailable), Vita.type.small.copy(textAlign = TextAlign.Center), Modifier.padding(8.dp), color = colors.muted, maxLines = 3)
        } else {
            if (!loaded) PictureGround(look, shape)
            if (model != null) {
                val request = remember(model, key) { ImageRequest.Builder(context).picture(model, key, asset.round > 0).crossfade(180).build() }
                AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = scale, onSuccess = {
                    loaded = true
                    if (preview != null) return@AsyncImage
                    asset.loaded()
                    if (target != null) {
                        host.keepDisplayed(target, asset.url)
                        val image = it.result.image
                        val size = asset.url?.size ?: MediaSize(image.width, image.height)
                        if (target.key !in host.mediaParts.sizes) host.mediaParts.sizes[target.key] = size
                        memory.learn(target.key, image, IntSize(size.width, size.height))
                    }
                }, onError = { if (preview == null) asset.failed() else failedPreview = true })
            }
        }
        if (more > 0 && from == null) Box(Modifier.fillMaxSize().background(OnPicture.veil), contentAlignment = Alignment.Center) { Text("+$more", Vita.type.title, color = OnPicture.ink, maxLines = 1) }
    }
}

/** Pictures that belong together, each in its own proportions. A null one is still on its way and has no file yet. */
@Composable
internal fun Pictures(
    host: ThreadHost, pictures: List<Pair<String, MediaTarget?>>, modifier: Modifier, sizes: List<MediaSize?> = emptyList(), alignment: Alignment.Horizontal = Alignment.Start,
    limit: Dp = 480.dp, tallest: Dp = 440.dp, onOpen: (index: Int, origin: Rect) -> Unit,
) {
    val assets = pictures.map { (_, target) -> key(target?.key) { rememberThreadAsset(host, target?.asset) } }
    val shapes = pictures.mapIndexed { index, (_, target) -> host.sizeOf(target, assets[index], sizes.getOrNull(index))?.let { shapeOf(IntSize(it.width, it.height)) } }
    PictureStage(shapes, modifier, limit = limit, tallest = tallest, alignment = alignment) { index, more, shape ->
        val (name, target) = pictures[index]
        val place = when {
            target == null -> say(R.string.thread_still_being_read, name)
            pictures.size == 1 -> name
            more > 0 -> many(R.plurals.thread_image_and_more, more, index + 1, pictures.size)
            else -> say(R.string.thread_image_of, index + 1, pictures.size)
        }
        Thumbnail(host, target, place, Modifier.fillMaxSize(), shape, more, assets[index]) { onOpen(index, it) }
    }
}

/** All pictures that follow each other in an answer. One alone keeps its description below it. */
@Composable
internal fun PicturesRow(host: ThreadHost, line: Line.Pictures, modifier: Modifier) {
    val blocks = line.blocks
    val place = modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp)
    if (blocks.size == 1) return ThreadMedia(host, blocks[0], line.sizes, place)
    val cwd = host.cwd
    val targets = remember(blocks, cwd) { blocks.map { mediaTarget(it, host.environmentId, host.threadId, cwd) } }
    val pictures = blocks.indices.mapNotNull { at -> targets[at]?.let { at to it } }
    if (pictures.isEmpty()) return ThreadMedia(host, blocks[0], line.sizes, place)
    val pair = remember(targets) {
        if (targets.size != 2 || pictures.size != 2) null else {
            val names = pictures.map { (_, image) -> image.path ?: image.url?.takeUnless { it.startsWith("data:") }?.substringBefore('?') ?: image.name }
            matchingCaptures(names)?.let { (before, after) ->
                listOf(pictures[names.indexOf(before)].second, pictures[names.indexOf(after)].second)
            }
        }
    }
    Column(place, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pair != null) CapturePair(host, pair)
        else Pictures(host, pictures.map { (at, target) -> blocks[at].alt.ifBlank { target.name } to target }, Modifier, pictures.map { (at, _) -> line.sizes?.get(imageSizeKey(blocks[at].url)) }) { index, origin ->
            val (at, target) = pictures[index]
            host.openWithOthers(blocks[at], target, line.sizes, origin)
        }
        val said = line.words
        if (said.isNotEmpty()) Text(said, Vita.type.small, color = Vita.colors.muted)
    }
}

@Composable
private fun ToolPictures(host: ThreadHost, pictures: List<Pair<String, MediaTarget?>>, modifier: Modifier) {
    val shown = pictures.mapNotNull { it.second }
    Pictures(host, pictures, modifier, limit = 360.dp, tallest = 300.dp) { index, origin -> pictures[index].second?.let { host.openGallery(shown.map(::GalleryImage), shown.indexOf(it), origin) } }
}

/** The pictures an agent looked at. One it is still reading keeps an empty frame, since the file may not exist yet. */
@Composable
fun ViewedImages(host: ThreadHost, images: List<ViewedImage>, modifier: Modifier) {
    val cwd = host.cwd
    val pictures = remember(images, cwd) {
        images.map { image ->
            val found = resolveViewedImageAsset(image.path, host.threadId, cwd)
            val name = found?.alt ?: image.path.substringAfterLast('/')
            name to found?.takeIf { !image.pending }?.let { MediaTarget(name, mimeTypeOf(name), asset = AssetRef.media(host.environmentId, it.threadId, it.path), path = it.path) }
        }
    }
    if (pictures.isNotEmpty()) ToolPictures(host, pictures, modifier)
}

/** The pictures inside a tool's result. */
@Composable
fun ToolImages(host: ThreadHost, item: TurnItem, ownerThreadId: String, modifier: Modifier) {
    val whole by produceState(item.takeIf { !turnItemNeedsDetailFetch(it) }, item) {
        value = if (!turnItemNeedsDetailFetch(item)) item else try {
            host.session.detail(ownerThreadId, item)
        } catch (_: RpcException) {
            null
        } catch (_: IOException) {
            null
        }
    }
    val pictures = remember(whole, ownerThreadId, LocalConfiguration.current.locales) {
        whole?.let(::turnItemOutputImages).orEmpty().map { image ->
            val name = say(R.string.thread_image_3, image.index + 1)
            name to MediaTarget("$name.png", "image/png", asset = outputImageRef(host.environmentId, ownerThreadId, image.itemId, image.index))
        }
    }
    if (pictures.isNotEmpty()) ToolPictures(host, pictures, modifier)
}

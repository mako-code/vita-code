package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Size
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.media
import dev.mako.vita.code.ui.DiffGlance
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.picture
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.readPaths
import dev.mako.vita.protocol.resolveViewedImageAsset
import dev.mako.vita.protocol.review.peekFiles
import dev.mako.vita.protocol.viewedImagePreviewPath

private val GlanceHeight = 120.dp
private val GlanceShape = Squircle(16.dp)

/** Three lines of what a step is changing right now. Nothing when it has not said yet. */
@Composable
internal fun DiffPeek(item: TurnItem, modifier: Modifier = Modifier) {
    val file = remember(item.diffStr) { item.diffStr?.takeIf { item.type == "file_change" && item.status != "failed" }?.let { peekFiles(it, item.changes.firstOrNull()?.path ?: item.fileName.orEmpty()).lastOrNull() } } ?: return
    DiffGlance(file, modifier)
}

/** The picture a step is looking at, whole. Nothing until it is there. */
@Composable
internal fun LookPeek(host: ThreadHost, item: TurnItem, modifier: Modifier = Modifier) {
    val path = remember(item) { readPaths(item).firstNotNullOfOrNull(::viewedImagePreviewPath) } ?: return
    val cwd = host.cwd
    val found = remember(path, cwd) { resolveViewedImageAsset(path, host.threadId, cwd) } ?: return
    val target = remember(found) { MediaTarget(found.alt, mimeTypeOf(found.alt), asset = AssetRef.media(host.environmentId, found.threadId, found.path), path = found.path) }
    val asset = rememberThreadAsset(host, target.asset)
    // A step can name its file before it has written it, so one that was missing is asked for again at the end.
    val done = item.status == "completed"
    LaunchedEffect(asset, done) { if (done && asset.unavailable) asset.retry() }
    val address = asset.url?.url ?: return
    val context = LocalContext.current
    val tall = with(LocalDensity.current) { GlanceHeight.roundToPx() }
    val key = assetKey(target.asset!!, asset.url)
    val painter = rememberAsyncImagePainter(
        remember(address, key, tall) { ImageRequest.Builder(context).picture(address, key, asset.round > 0).memoryCacheKey("$key@glance").size(Size(Dimension.Undefined, tall * 2)).build() },
        transform = ::withTransparency, onState = { state ->
            when (state) {
                is AsyncImagePainter.State.Success -> { asset.loaded(); host.keepDisplayed(target, asset.url) }
                is AsyncImagePainter.State.Error -> asset.failed()
                else -> Unit
            }
        },
    )
    val loaded by painter.state.collectAsStateWithLifecycle()
    val picture = (loaded as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize?.takeIf { it.isSpecified && it.height > 0 }
    val bounds = remember { arrayOf(Rect.Zero) }
    AnimatedVisibility(picture != null, modifier, enter = expandVertically(Springs.settle(), Alignment.Top) + fadeIn(Springs.settle()), exit = ExitTransition.None) {
        val size = picture ?: return@AnimatedVisibility
        Box(contentAlignment = Alignment.TopStart) {
            Image(
                painter, found.alt,
                Modifier.heightIn(max = GlanceHeight).aspectRatio(size.width / size.height, matchHeightConstraintsFirst = true).clip(GlanceShape).onGloballyPositioned { bounds[0] = it.boundsInRoot() }
                    .touchRow(label = say(R.string.thread_view), inset = 0.dp, covered = true) { host.openGallery(listOf(GalleryImage(target)), 0, bounds[0]) },
                contentScale = ContentScale.Fit,
            )
        }
    }
}

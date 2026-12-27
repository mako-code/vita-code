package dev.mako.vita.code.thread

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.RpcException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal class Poster(val image: Bitmap, val size: MediaSize, val lengthMs: Long)

private const val PosterSide = 960

internal object Posters {
    val kept = Spare.Pictures.Video.cache<String, Poster> { key, poster ->
        2L * key.length + poster.image.allocationByteCount
    }
    private val turns = Semaphore(2)

    /** The first frame. Reading it from a machine fetches only the start of the file and its index. */
    suspend fun load(key: String, address: String): Poster? = kept[key] ?: turns.withPermit {
        // The same video may have loaded while its row was waiting for a decoder.
        kept[key] ?: withContext(Dispatchers.IO) {
            runCatching {
                MediaMetadataRetriever().use { reader ->
                    if (address.startsWith("http", ignoreCase = true)) reader.setDataSource(address, emptyMap()) else reader.setDataSource(address)
                    fun number(what: Int) = reader.extractMetadata(what)?.toLongOrNull() ?: 0L
                    val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
                    val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
                    val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                    val frame = reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, PosterSide, PosterSide) ?: return@use null
                    val size = if (width <= 0 || height <= 0) MediaSize(frame.width, frame.height) else if (turned) MediaSize(height, width) else MediaSize(width, height)
                    Poster(frame, size, number(MediaMetadataRetriever.METADATA_KEY_DURATION))
                }
            }.getOrNull()
        }?.also { kept.put(key, it) }
    }
}

/** The space a picture or video takes: its own shape, within the width and a height a screen can show. */
internal fun fitted(size: MediaSize?, room: Dp, tallest: Dp = 480.dp, enlarge: Boolean = false): DpSize {
    if (size == null || size.width <= 0 || size.height <= 0) return DpSize(room, room * 9f / 16f)
    val scale = minOf(room.value / size.width, tallest.value / size.height).let { if (enlarge) it else minOf(1f, it) }
    // Very long or tall ones keep a side a finger can still hit.
    return DpSize((size.width * scale).dp.coerceAtLeast(minOf(48.dp, room)), (size.height * scale).dp.coerceAtLeast(48.dp))
}

private suspend fun ThreadHost.signedAgain(ref: AssetRef): String? = try {
    graph.assets.url(ref, renew = true).url
} catch (_: RpcException) {
    null
} catch (_: IOException) {
    null
}

/** A video in the conversation. It plays in place, and a button gives it the whole screen. */
@Composable
internal fun VideoTile(host: ThreadHost, clip: Clip, asset: ThreadAsset, modifier: Modifier = Modifier, room: Dp = 480.dp, onLongPress: () -> Unit) {
    val parts = host.mediaParts
    val playback = parts.playback
    val here = playback.holds(clip.key)
    val address = clip.target.file?.path ?: asset.url?.url ?: clip.target.url
    val pictured = asset.key ?: clip.key
    var poster by remember(pictured) { mutableStateOf(Posters.kept[pictured]) }
    val latest by rememberUpdatedState(address)
    LaunchedEffect(pictured, address != null) {
        parts.posters[clip.key] = pictured
        while (poster == null) {
            val from = latest ?: break
            val without = host.connection.link.value != Link.Online
            // The link may have run out, so it is signed again once. The film itself may still play when no picture of it can be had.
            poster = Posters.load(pictured, from) ?: clip.target.asset?.let { host.signedAgain(it) }?.let { Posters.load(pictured, it) }
            if (poster != null || clip.target.file != null) break
            host.connection.returned(without)
        }
        poster?.let { if (clip.key !in parts.sizes) parts.sizes[clip.key] = it.size }
    }
    FollowPlayback(playback, clip.key)
    BoxWithConstraints(modifier) {
        val frame = fitted(parts.sizes[clip.key], minOf(maxWidth, room), enlarge = true)
        Box(
            Modifier.size(frame).clip(Shapes.image).background(OnPicture.ground)
                .semantics { contentDescription = say(R.string.thread_video, clip.target.name) }
                .touchRow(enabled = !asset.unavailable, label = if (here && playback.playing) say(R.string.thread_pause) else say(R.string.thread_play), inset = 0.dp, covered = true, onLongPress = onLongPress) { playback.toggle(clip) },
            contentAlignment = Alignment.Center,
        ) {
            val problem = if (asset.unavailable) say(R.string.thread_video_unavailable, asset.problem.orEmpty()).trim() else if (here) playback.failed else null
            if (here && parts.film == null && problem == null) VideoSurface(playback, Modifier.fillMaxSize())
            val covered = !here || playback.ended || playback.notBegun()
            if (covered) poster?.let { Image(it.image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            when {
                problem != null -> Text(
                    if (asset.unavailable) problem else say(R.string.thread_tap_to_try_again, problem), Vita.type.small.copy(textAlign = TextAlign.Center),
                    Modifier.fillMaxWidth().background(OnPicture.veil).padding(16.dp), color = OnPicture.ink,
                )
                here && playback.busy -> Text(say(R.string.thread_loading), Vita.type.small, Modifier.background(OnPicture.veil, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp), color = OnPicture.ink)
                !(here && playback.playing) -> PlaySign()
            }
            val length = poster?.lengthMs ?: 0
            if (!here && length > 0 && problem == null) {
                Text(
                    clock(length), Vita.type.small.copy(fontFeatureSettings = "tnum"),
                    Modifier.align(Alignment.BottomEnd).padding(8.dp).background(OnPicture.veil, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp), color = OnPicture.ink, maxLines = 1,
                )
            }
            if (here && problem == null) {
                IconButton(MediaIcons.Expand, say(R.string.thread_full_screen), Modifier.align(Alignment.TopEnd), fill = OnPicture.veil, tint = OnPicture.ink) { parts.film = clip }
                Spacer(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).drawBehind {
                        val whole = playback.durationMs
                        if (whole > 0 && !playback.ended) drawRect(OnPicture.ink, size = Size(size.width * (playback.positionMs / whole.toFloat()).coerceIn(0f, 1f), size.height))
                    },
                )
            }
        }
    }
}

/** Lies on a film that can be played. */
@Composable
internal fun PlaySign(modifier: Modifier = Modifier) = Box(modifier.size(56.dp).background(OnPicture.veil, CircleShape), contentAlignment = Alignment.Center) {
    Icon(MediaIcons.Play, size = 24.dp, color = OnPicture.ink, stroke = 2.4f)
}

/** Only whether playback has begun, so that every frame of it does not compose anything. */
@Composable
private fun Playback.notBegun(): Boolean {
    val still by remember(this) { derivedStateOf { positionMs == 0L } }
    return still
}

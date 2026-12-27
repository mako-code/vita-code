package dev.mako.vita.code.thread

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.picture
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.MediaSize

/** What the viewer says of a picture from the wall, and what can be done with it there. */
@Stable
internal class PictureNote(
    val host: ThreadHost,
    /** The chat it is from. */
    val title: String,
    val copy: PictureCopy,
    /** One of the same size, from before. */
    val earlier: PictureNote?,
    /** Leads to its place in the chat. */
    val show: () -> Unit,
) {
    val said: String? get() = listOfNotNull(copy.picture.label, copy.picture.said).joinToString(" · ").ifEmpty { null }
    val at: Long get() = copy.picture.at

    /** Why only the small copy is there. */
    var trouble by mutableStateOf<String?>(null)
}

/** The words that belong to a picture. A touch leads to where they were said. */
@Composable
internal fun NoteWords(note: PictureNote, onShow: () -> Unit) {
    Column(Modifier.fillMaxWidth().touchRow(label = say(R.string.thread_gallery_in_chat), inset = 0.dp, onClick = onShow).padding(horizontal = 12.dp, vertical = 8.dp)) {
        note.trouble?.let { Text(it, Vita.type.small, Modifier.padding(bottom = 4.dp), color = OnPicture.muted) }
        note.said?.let { Text(it, Vita.type.body, Modifier.padding(bottom = 4.dp), color = OnPicture.ink) }
        Text(say(R.string.thread_gallery_in_chat) + " · " + clockTime(note.at), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = OnPicture.muted)
    }
}

/** A film among pictures: its first frame, and a touch plays it. */
@Composable
internal fun FilmStill(host: ThreadHost, note: PictureNote, onTap: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val parts = host.mediaParts
    // Nothing here could stop it once it is closed, also not over a chat, whose own place for it is covered.
    if (parts.film != null) DisposableEffect(parts) { onDispose { parts.playback.pause() } }
    Box(Modifier.fillMaxSize().pointerInput(note) { detectTapGestures { onTap() } }, contentAlignment = Alignment.Center) {
        AsyncImage(remember(note) { note.copy.request(context, host.graph) }, note.copy.target.name, modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        val play = say(R.string.thread_play)
        fun begin() {
            val clip = Clip(note.copy.target.key, note.copy.target, video = true)
            parts.playback.play(clip)
            parts.film = clip
        }
        Box(
            Modifier.size(72.dp).semantics { contentDescription = play }.press(label = play) { begin() }.background(OnPicture.veil, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(MediaIcons.Play, size = 30.dp, color = OnPicture.ink, stroke = 2.4f) }
    }
}

/** The earlier picture lies over the later one as far as the line. Wherever a finger goes, the line follows by the same way. */
@Composable
internal fun Comparing(note: PictureNote, closing: Boolean, onLeave: () -> Unit, onGone: () -> Unit) {
    val earlier = note.earlier ?: return
    var share by remember(note) { mutableFloatStateOf(0.5f) }
    val here = remember { Animatable(0f) }
    LaunchedEffect(closing) {
        here.animateTo(if (closing) 0f else 1f, Springs.settle())
        if (closing) onGone()
    }
    val divider = say(R.string.thread_gallery_divider)
    Column(Modifier.fillMaxSize().graphicsLayer { alpha = here.value.coerceIn(0f, 1f) }.background(OnPicture.ground).navigationBarsPadding()) {
        // The names stand above the pictures, so that nothing of them is covered.
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Close, say(R.string.thread_close), tint = OnPicture.ink, onClick = onLeave)
            Side(say(R.string.thread_gallery_before), earlier.at, TextAlign.Start, Modifier.weight(1f))
            Side(say(R.string.thread_gallery_after), note.at, TextAlign.End, Modifier.weight(1f).padding(end = 14.dp))
        }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .semantics {
                    contentDescription = divider
                    progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f, 9)
                    setProgress { share = it.coerceIn(0f, 1f); true }
                }
                .pointerInput(note) {
                    detectHorizontalDragGestures { change, by ->
                        change.consume()
                        share = (share + by / pictureWidth(note.copy.picture.size, size.width.toFloat(), size.height.toFloat())).coerceIn(0f, 1f)
                    }
                }
                .drawWithContent {
                    drawContent()
                    val wide = pictureWidth(note.copy.picture.size, size.width, size.height)
                    val x = (size.width - wide) / 2 + wide * share
                    drawLine(OnPicture.ink, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                },
        ) {
            Whole(note, Modifier)
            Whole(
                earlier,
                Modifier.drawWithContent {
                    val wide = pictureWidth(note.copy.picture.size, size.width, size.height)
                    clipRect(right = (size.width - wide) / 2 + wide * share) { this@drawWithContent.drawContent() }
                },
            )
        }
    }
}

private fun pictureWidth(size: MediaSize?, width: Float, height: Float): Float {
    if (size == null || size.width <= 0 || size.height <= 0) return width
    return size.width * minOf(width / size.width, height / size.height)
}

@Composable
private fun Side(name: String, at: Long, align: TextAlign, modifier: Modifier) {
    Column(modifier.padding(horizontal = 8.dp)) {
        Text(name, Vita.type.label.copy(textAlign = align), Modifier.fillMaxWidth(), color = OnPicture.ink, maxLines = 1)
        Text(clockTime(at), Vita.type.small.copy(textAlign = align, fontFeatureSettings = "tnum"), Modifier.fillMaxWidth(), color = OnPicture.muted, maxLines = 1)
    }
}

/** The whole picture, and its small copy until it is there or in its place. */
@Composable
private fun Whole(note: PictureNote, modifier: Modifier) {
    val context = LocalContext.current
    val target = note.copy.target
    val asset = rememberThreadAsset(note.host, target.asset)
    val model = asset.url?.url ?: target.url
    val key = asset.key ?: target.key
    val request = remember(model, key) {
        if (model == null) note.copy.request(context, note.host.graph)
        else ImageRequest.Builder(context).picture(model, key, asset.round > 0).placeholderMemoryCacheKey(note.copy.name).build()
    }
    AsyncImage(request, null, modifier.fillMaxSize(), contentScale = ContentScale.Fit, onSuccess = { if (model != null) asset.loaded() }, onError = { if (model != null) asset.failed() })
}

package dev.mako.vita.code.composer

import android.media.MediaMetadataRetriever
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.rememberLoop
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Files worth a look, plus any file whose upload failed, since a chip has no room for that. */
internal fun stripFiles(files: List<DraftFile>, uploads: Map<String, Upload>, environmentId: String?): List<DraftFile> =
    files.filter { it.visual || uploads["$environmentId/${it.id}"] is Upload.Failed }

@Composable
internal fun AttachmentStrip(
    files: List<DraftFile>,
    environmentId: String?,
    uploads: Map<String, Upload>,
    /** Where new tiles come from: the button that added them. */
    origin: () -> Rect,
    onOpen: (DraftFile) -> Unit,
    onRetry: (DraftFile) -> Unit,
    onReplace: (DraftFile) -> Unit,
    onRemove: (DraftFile) -> Unit,
    modifier: Modifier = Modifier,
    preparing: Int = 0,
    list: LazyListState = rememberLazyListState(),
) {
    val known = remember { HashSet<String>().apply { files.mapTo(this) { it.id } } }
    val failures = files.mapNotNull { file -> (uploads["$environmentId/${file.id}"] as? Upload.Failed)?.let { file to it } }
    val retryable = failures.filterNot { it.second.replace }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // With only one row left, put the reason beside its action in the scrolling strip.
        val compact = maxHeight < 156.dp
        Column {
            LazyRow(Modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (compact && retryable.size > 1) item(key = "retry-all") {
                    RetryAll { retryable.forEach { onRetry(it.first) } }
                }
                items(files, key = { it.id }) { file ->
                    val arrival = remember { Animatable(if (known.add(file.id)) 0f else 1f) }
                    LaunchedEffect(Unit) { arrival.animateTo(1f, Springs.spatial()) }
                    val here = remember { arrayOf(Rect.Zero) }
                    Box(
                        Modifier.animateItem(fadeInSpec = null, placementSpec = Springs.spatial(), fadeOutSpec = Springs.quick())
                            .onGloballyPositioned { if (here[0] == Rect.Zero) here[0] = it.boundsInRoot() }
                            .graphicsLayer {
                                val t = arrival.value
                                val from = origin()
                                if (t < 1f && from != Rect.Zero && here[0] != Rect.Zero) {
                                    translationX = (from.center.x - here[0].center.x) * (1f - t)
                                    translationY = (from.center.y - here[0].center.y) * (1f - t)
                                }
                                val scale = 0.3f + 0.7f * t
                                scaleX = scale
                                scaleY = scale
                                alpha = (t * 3f).coerceIn(0f, 1f)
                            },
                    ) {
                        Tile(file, uploads["$environmentId/${file.id}"], compact, { onOpen(file) }, { onRetry(file) }, { onReplace(file) }, { onRemove(file) })
                    }
                }
                if (preparing > 0) item(key = "preparing") {
                    Box(Modifier.size(72.dp).background(Vita.colors.lifted, Shapes.tile).semantics { contentDescription = Language.resources.getQuantityString(R.plurals.composer_preparing_files, preparing, preparing) }, contentAlignment = Alignment.Center) {
                        Dots()
                    }
                }
            }
            if (!compact && failures.isNotEmpty()) {
                val scroll = rememberScrollState()
                val style = Vita.type.small
                val limit = with(LocalDensity.current) {
                    val lines = if (fontScale > 1.3f) 2 else 3
                    style.lineHeight.toDp() * lines + 4.dp * (lines - 1)
                }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).heightIn(max = limit).softEnds(Vita.colors.sheet, scroll, size = 14.dp).verticalScroll(scroll),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for ((file, failure) in failures) {
                            Text(failure.description(file.name), style, color = Vita.colors.rose)
                        }
                    }
                    if (retryable.size > 1) RetryAll { retryable.forEach { onRetry(it.first) } }
                }
            }
        }
    }
}

@Composable
private fun RetryAll(retry: () -> Unit) {
    Text(
        stringResource(R.string.composer_retry_all), Vita.type.label,
        Modifier.widthIn(max = 126.dp).press(onClick = retry).padding(horizontal = 8.dp, vertical = 14.dp), maxLines = 2,
    )
}

@Composable
private fun Upload.Failed.description(name: String): String = when (status) {
    408, 504 -> stringResource(R.string.composer_timeout, name)
    413 -> stringResource(R.string.composer_is_too_large, name)
    415 -> stringResource(R.string.composer_format_unsupported, name)
    429 -> stringResource(R.string.composer_too_many_requests, name)
    502, 503 -> stringResource(R.string.composer_server_unavailable, name)
    else -> if (name in reason) reason else "$name · $reason"
}

@Composable
private fun Tile(file: DraftFile, upload: Upload?, compact: Boolean, onOpen: () -> Unit, onRetry: () -> Unit, onReplace: () -> Unit, onRemove: () -> Unit) {
    val colors = Vita.colors
    val graph = LocalGraph.current
    val failed = upload as? Upload.Failed
    val progress by animateFloatAsState((upload as? Upload.Running)?.progress ?: if (upload is Upload.Done) 1f else 0f, Springs.settle(), label = "upload")
    val busy = upload is Upload.Running
    val dim by animateFloatAsState(if (busy) 0.45f else 0f, Springs.settle(), label = "dim")
    val action = stringResource(if (failed?.replace == true) R.string.composer_replace else R.string.composer_retry)
    val state = when {
        failed?.replace == true -> action
        failed != null -> stringResource(R.string.composer_try_again)
        else -> stringResource(R.string.composer_open)
    }
    val weight = formatBytes(file.sizeBytes)
    val spoken = if (failed != null) stringResource(R.string.composer_was_not_uploaded, file.name, weight, failed.reason) else if (busy) stringResource(R.string.composer_is_uploading, file.name, weight) else stringResource(R.string.composer_attached_file, file.name, weight)
    // Give translated recovery actions space without changing the height of the strip.
    val width = if (failed != null && compact) 284.dp else if (failed == null) 72.dp else {
        val label = rememberTextMeasurer().measure(action, Vita.type.small)
        with(LocalDensity.current) { (label.size.width.toDp() + 40.dp).coerceIn(72.dp, 240.dp) }
    }
    Box(Modifier.width(width).height(72.dp)) {
        Box(
            Modifier.fillMaxSize().press(label = state) { if (failed?.replace == true) onReplace() else if (failed != null) onRetry() else onOpen() }
                .semantics { contentDescription = spoken }
                .clip(Shapes.image).background(colors.lifted)
                .then(if (failed != null) Modifier.border(2.dp, colors.rose, Shapes.image) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (compact && failed != null) {
                Row(Modifier.padding(start = 12.dp, end = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(action, Vita.type.label, color = colors.rose, maxLines = 1)
                    Text(failed.description(file.name), Vita.type.small, color = colors.muted, maxLines = 2)
                }
            } else if (file.image) {
                AsyncImage(graph.drafts.files.of(file), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else if (failed != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(file.name, Vita.type.small, Modifier.padding(horizontal = 18.dp), color = colors.muted, maxLines = 1)
                    Text(action, Vita.type.small, color = colors.rose, maxLines = 1)
                }
            } else {
                val length by produceState<Long?>(null, file.id) { value = withContext(Dispatchers.IO) { duration(graph.drafts.files.of(file).path) } }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (file.video) ComposerIcons.Film else if (file.audio) ComposerIcons.Sound else Icons.File, color = colors.ink)
                    Text(length?.let(::playingTime) ?: file.name, Vita.type.small, Modifier.padding(horizontal = 6.dp), color = colors.muted, maxLines = 1)
                }
            }
            if (failed != null) {
                if (file.image && !compact) Box(Modifier.fillMaxSize().background(colors.ground.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) { Text(action, Vita.type.small, color = colors.rose, maxLines = 2) }
            } else {
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        if (dim <= 0.01f) return@drawBehind
                        drawRect(OnPicture.ground, alpha = dim)
                        val side = 26.dp.toPx()
                        val at = Offset((size.width - side) / 2, (size.height - side) / 2)
                        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(OnPicture.ink, 0f, 360f, false, at, Size(side, side), alpha = 0.3f, style = stroke)
                        drawArc(OnPicture.ink, -90f, 360f * progress, false, at, Size(side, side), style = stroke)
                    },
                )
            }
        }
        // The touch area reaches past the drawn button, which would hide too much of a small picture.
        Box(Modifier.align(Alignment.TopEnd).offset(12.dp, (-12).dp).size(40.dp).semantics { contentDescription = Language.resources.getString(R.string.composer_remove, file.name) }.press(onClick = onRemove), contentAlignment = Alignment.Center) {
            Box(Modifier.size(20.dp).background(colors.ink, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Close, size = 12.dp, color = colors.ground, stroke = 3f) }
        }
    }
}

private fun duration(path: String): Long? = runCatching {
    MediaMetadataRetriever().use { reader ->
        reader.setDataSource(path)
        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    }
}.getOrNull()

/** Three dots that breathe while something short is under way. */
@Composable
internal fun Dots(modifier: Modifier = Modifier, color: Color = Vita.colors.muted) {
    val at = rememberLoop(1_100, rest = 0f)
    Box(
        modifier.size(28.dp, 12.dp).drawBehind {
            repeat(3) { index ->
                val phase = kotlin.math.sin((at.value - index * 0.16f) * 2 * Math.PI).toFloat()
                drawCircle(color, 2.6.dp.toPx(), Offset(size.width * (index + 0.5f) / 3, center.y), alpha = 0.35f + 0.65f * (phase * 0.5f + 0.5f))
            }
        },
    )
}

package dev.mako.vita.code.composer

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Gallery
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.theme.Vita
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Plays a video or a recording that is still only on this phone, and keeps or passes on a copy. */
@Composable
internal fun PlayerSheet(file: DraftFile, close: () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val colors = Vita.colors
    val owner = LocalLifecycleOwner.current
    val player = remember(file.id) { MediaPlayer() }
    var length by remember(file.id) { mutableIntStateOf(0) }
    var at by remember(file.id) { mutableFloatStateOf(0f) }
    var playing by remember(file.id) { mutableStateOf(false) }
    var broken by remember(file.id) { mutableStateOf(false) }
    var ratio by remember(file.id) { mutableFloatStateOf(16f / 9f) }

    fun play(on: Boolean) {
        if (length == 0) return
        if (on) player.start() else player.pause()
        playing = on
    }
    fun seek(share: Float) {
        if (length == 0) return
        at = share.coerceIn(0f, 1f)
        player.seekTo((at * length).toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    DisposableEffect(player) {
        player.setOnPreparedListener {
            length = it.duration.coerceAtLeast(1)
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) play(true)
        }
        player.setOnVideoSizeChangedListener { _, width, height -> if (width > 0 && height > 0) ratio = width.toFloat() / height }
        player.setOnCompletionListener { playing = false; at = 1f }
        player.setOnErrorListener { _, _, _ -> broken = true; playing = false; true }
        try {
            player.setDataSource(graph.drafts.files.of(file).path)
            player.prepareAsync()
        } catch (_: IOException) {
            broken = true
        }
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { if (playing) play(false) }
    LaunchedEffect(playing, player) {
        // For long recordings a frame may move the knob by less than a tenth of a pixel.
        val next = (length / 4_000L).coerceAtMost(100L)
        while (playing) {
            Beat.of.frame {
                if (playing && length > 0) at = (player.currentPosition.toFloat() / length).coerceIn(0f, 1f)
            }
            if (next > 8) delay(next - 8)
        }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (file.video && !broken) Box(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentAlignment = Alignment.Center) {
            AndroidView(
                { context -> TextureView(context).apply { surfaceTextureListener = Screen(player) } },
                Modifier.aspectRatio(ratio).clip(Shapes.image).semantics { contentDescription = file.name },
            )
        }
        Text(if (broken) stringResource(R.string.composer_this_phone_cant_play, file.name) else file.name, Vita.type.label, maxLines = 2)
        if (!broken) Box(
            Modifier.fillMaxWidth().height(48.dp)
                .semantics { contentDescription = Language.resources.getString(R.string.composer_position); progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f); setProgress { seek(it); true } }
                .pointerInput(length) { detectTapGestures { seek(it.x / size.width) } }
                .pointerInput(length) { detectHorizontalDragGestures { change, _ -> change.consume(); seek(change.position.x / size.width) } }
                .drawBehind {
                    val stroke = 5.dp.toPx()
                    drawLine(colors.line, Offset(0f, center.y), Offset(size.width, center.y), stroke, StrokeCap.Round)
                    drawLine(colors.ink, Offset(0f, center.y), Offset(size.width * at, center.y), stroke, StrokeCap.Round)
                },
        )
        if (!broken) Button(if (playing) stringResource(R.string.composer_pause) else stringResource(R.string.composer_play), Modifier.fillMaxWidth(), enabled = length > 0) { if (at >= 1f) seek(0f); play(!playing) }
        ButtonPair(
            back = { place ->
                Button(stringResource(R.string.composer_save), place, Tone.Quiet) {
                    scope.launch {
                        try {
                            Gallery.save(graph.context, file.name, file.mimeType) { out -> graph.drafts.files.of(file).inputStream().use { it.copyTo(out) } }
                            navigator.toast(Language.resources.getString(R.string.composer_saved_to, Gallery.place(file.mimeType)))
                        } catch (_: IOException) {
                            navigator.toast(Language.resources.getString(R.string.composer_could_not_be_saved, file.name))
                        }
                    }
                }
            },
            ahead = { place ->
                Button(stringResource(R.string.composer_share), place, Tone.Quiet) { close(); sendDraft(graph, file, navigator, share = true) }
            },
        )
    }
}

private class Screen(private val player: MediaPlayer) : TextureView.SurfaceTextureListener {
    private var surface: Surface? = null

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture).also { runCatching { player.setSurface(it) } }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        // The player may already be released, because the sheet closes both at once.
        runCatching { player.setSurface(null) }
        surface?.release()
        return true
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}

package dev.mako.vita.code.thread

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.keyRing
import dev.mako.vita.code.ui.menu.givesKeys
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A sound in the conversation: what it is, how far it has played, and a line to move along. */
@Composable
internal fun SoundCard(host: ThreadHost, clip: Clip, detail: String?, modifier: Modifier = Modifier, unavailable: String? = null, onLongPress: () -> Unit, onOpen: (() -> Unit)?) {
    val colors = Vita.colors
    val playback = host.mediaParts.playback
    val here = playback.holds(clip.key)
    val failed = if (here) playback.failed else null
    FollowPlayback(playback, clip.key)
    Row(
        modifier.widthIn(max = 340.dp).fillMaxWidth().background(colors.raised, Shapes.card).padding(start = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlayButton(playback, clip, unavailable == null)
        Column(Modifier.weight(1f)) {
            val view = LocalView.current
            val source = remember { MutableInteractionSource() }
            Text(
                clip.target.name, Vita.type.label,
                Modifier.fillMaxWidth().keyRing(source, 4.dp, 12.dp).givesKeys().combinedClickable(
                    source, LocalIndication.current,
                    onClickLabel = say(R.string.thread_open), onLongClickLabel = say(R.string.thread_save_or_share),
                    onLongClick = { Haptics.lift(view); onLongPress() }, onClick = { onOpen?.invoke() ?: playback.toggle(clip) },
                ).padding(top = 14.dp, bottom = 6.dp),
                maxLines = 1,
            )
            // The line can be touched in a wide band, which the times stand in.
            Box {
                Scrubber(playback, clip.key, colors.ink, colors.lifted, line = 8.dp)
                Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 14.dp)) {
                    val problem = unavailable ?: failed
                    if (problem != null) {
                        Text(if (unavailable != null) problem else say(R.string.thread_tap_play_to_try_again, problem), Vita.type.small, color = colors.muted)
                    } else {
                        val at by remember(playback) { derivedStateOf { clock(playback.positionMs) } }
                        val digits = Vita.type.small.copy(fontFeatureSettings = "tnum")
                        Text(if (here) at else detail.orEmpty(), digits, Modifier.weight(1f), color = colors.muted, maxLines = 1)
                        if (here && playback.durationMs > 0) Text(clock(playback.durationMs), digits, color = colors.muted, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayButton(playback: Playback, clip: Clip, enabled: Boolean) {
    val colors = Vita.colors
    val here = playback.holds(clip.key)
    val playing = here && (playback.playing || playback.busy)
    Box(
        Modifier.size(48.dp).semantics {
            contentDescription = if (playing) say(R.string.thread_pause_2, clip.target.name) else say(R.string.thread_play_2, clip.target.name)
            if (here && playback.busy) stateDescription = say(R.string.thread_loading_2)
        }.press(enabled) { playback.toggle(clip) }.background(if (enabled) colors.accent else colors.lifted, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (playing) MediaIcons.Pause else MediaIcons.Play, size = 20.dp, color = if (enabled) colors.onAccent else colors.faint, stroke = 2.4f)
    }
}

/** The line a sound or video moves along. It can be dragged once the length is known. [line] is how far down in its band it lies. */
@Composable
internal fun Scrubber(playback: Playback, key: String, ink: Color, track: Color, modifier: Modifier = Modifier, line: Dp = 24.dp) {
    val here = playback.holds(key)
    val length = if (here) playback.durationMs else 0L
    var drag by remember(key) { mutableStateOf<Float?>(null) }
    val part = { drag ?: if (length > 0) (playback.positionMs / length.toFloat()).coerceIn(0f, 1f) else 0f }
    Spacer(
        modifier.fillMaxWidth().height(48.dp)
            .semantics {
                contentDescription = say(R.string.thread_position)
                progressBarRangeInfo = ProgressBarRangeInfo(if (length > 0) (playback.positionMs / 1_000 * 1_000 / length.toFloat()).coerceIn(0f, 1f) else 0f, 0f..1f)
                if (length > 0) setProgress { playback.seek((it * length).toLong()); true }
            }
            .then(
                if (length <= 0) Modifier else Modifier
                    .pointerInput(length) { detectTapGestures { playback.seek((it.x / size.width * length).toLong()) } }
                    .pointerInput(length) {
                        detectHorizontalDragGestures(
                            onDragEnd = { drag?.let { playback.seek((it * length).toLong()) }; drag = null }, onDragCancel = { drag = null },
                        ) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) }
                    },
            )
            .drawBehind {
                val thick = 4.dp.toPx()
                val knob = if (length > 0) 5.dp.toPx() else 0f
                val at = size.width * part()
                val y = line.toPx()
                drawRoundRect(track, Offset(0f, y - thick / 2), Size(size.width, thick), CornerRadius(thick))
                drawRoundRect(ink, Offset(0f, y - thick / 2), Size(at, thick), CornerRadius(thick))
                if (knob > 0f) drawCircle(ink, knob, Offset(at.coerceIn(knob, maxOf(knob, size.width - knob)), y))
            },
    )
}

private const val Bars = 28
private const val LargestToShape = 4L * 1024 * 1024

/** A recording the user spoke. Its shape is that of the sound itself. */
@Composable
internal fun VoicePill(host: ThreadHost, clip: Clip, seconds: Double, sizeBytes: Long, modifier: Modifier = Modifier, onLongPress: () -> Unit) {
    val colors = Vita.colors
    val view = LocalView.current
    val playback = host.mediaParts.playback
    val here = playback.holds(clip.key)
    val playing = here && (playback.playing || playback.busy)
    val failed = here && playback.failed != null
    FollowPlayback(playback, clip.key)
    val shape by produceState(Measured[clip.key], clip.key) {
        if (value == null && sizeBytes <= LargestToShape) value = host.soundShape(clip)
    }
    val length = if (here && playback.durationMs > 0) playback.durationMs else (seconds * 1_000).toLong()
    val time by remember(playback, here, length) { derivedStateOf { clock(if (here && playback.positionMs in 1 until length) playback.positionMs else length) } }
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .semantics {
                contentDescription = say(R.string.thread_voice_message, clock(length))
                stateDescription = if (failed) say(R.string.thread_could_not_be_played) else if (here && playback.busy) say(R.string.thread_loading_2) else if (playing) say(R.string.thread_playing) else say(R.string.thread_paused)
            }
            .clip(CircleShape).background(colors.lifted)
            .keyRing(source, corner = 40.dp).givesKeys().combinedClickable(
                source, LocalIndication.current,
                role = Role.Button, onClickLabel = if (playing) say(R.string.thread_pause) else if (failed) say(R.string.thread_try_again) else say(R.string.thread_play), onLongClickLabel = say(R.string.thread_save_or_share),
                onLongClick = { Haptics.lift(view); onLongPress() }, onClick = { playback.toggle(clip) },
            )
            .heightIn(min = 52.dp).padding(start = 8.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (playing) MediaIcons.Pause else if (failed) Icons.Refresh else MediaIcons.Play, size = 17.dp, color = colors.onAccent, stroke = 2.4f)
        }
        Spacer(
            Modifier.size((Bars * 5 - 2).dp, 28.dp).drawBehind {
                val wide = 3.dp.toPx()
                val step = 5.dp.toPx()
                val played = if (here && length > 0 && (playback.positionMs > 0 || playing)) playback.positionMs / length.toFloat() else 1f
                repeat(Bars) { bar ->
                    val tall = (size.height * (shape?.getOrNull(bar) ?: 0f)).coerceAtLeast(wide)
                    val alpha = (played * Bars - bar).coerceIn(0f, 1f) * 0.65f + 0.35f
                    drawRoundRect(colors.ink, Offset(bar * step, center.y - tall / 2), Size(wide, tall), CornerRadius(wide), alpha = alpha)
                }
            },
        )
        Text(time, Vita.type.label.copy(fontFeatureSettings = "tnum"), maxLines = 1)
    }
}

/** Shapes measured since the app started. */
private val Measured = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>) = size > 64
}

private suspend fun ThreadHost.soundShape(clip: Clip): FloatArray? {
    val shape = try {
        val own = clip.target.file
        val file = own ?: graph.fetch(clip.target)
        try {
            withContext(Dispatchers.Default) { measure(file) }
        } finally {
            if (own == null) file.delete()
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // Without a shape the pill shows a plain line, and playing still says what is wrong.
        null
    }
    if (shape != null) Measured[clip.key] = shape
    return shape
}

/** Collects how loud each part of a recording is. */
internal class SoundShape(private val bars: Int) {
    private val peaks = FloatArray(bars)

    /** Adds 16-bit samples that lie at [part] of the whole. */
    fun add(samples: ByteBuffer, part: Float) {
        val bar = (part * bars).toInt().coerceIn(0, bars - 1)
        val shorts = samples.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        while (shorts.hasRemaining()) peaks[bar] = maxOf(peaks[bar], abs(shorts.get().toInt()) / 32_768f)
    }

    /** Heights from 0 to 1, the loudest part being 1. Quiet parts are lifted, as the ear does. */
    fun result(): FloatArray {
        val loudest = peaks.max()
        if (loudest < 0.004f) return FloatArray(bars)
        return FloatArray(bars) { sqrt(peaks[it] / loudest) }
    }
}

private suspend fun measure(file: File): FloatArray? {
    val reader = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        reader.setDataSource(file.path)
        val track = (0 until reader.trackCount).firstOrNull { reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
        val format = reader.getTrackFormat(track)
        val type = format.getString(MediaFormat.KEY_MIME) ?: return null
        val length = (if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L).coerceAtLeast(1)
        val shape = SoundShape(Bars)
        reader.selectTrack(track)
        if (type == "audio/raw") {
            val buffer = ByteBuffer.allocate(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = reader.readSampleData(buffer, 0)
                if (count < 0) return shape.result()
                buffer.position(0).limit(count)
                shape.add(buffer, reader.sampleTime / length.toFloat())
                buffer.clear()
                reader.advance()
            }
        }
        val decoder = MediaCodec.createDecoderByType(type).also { codec = it }
        decoder.configure(format, null, null, 0)
        decoder.start()
        val info = MediaCodec.BufferInfo()
        var fed = false
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!fed) {
                val slot = decoder.dequeueInputBuffer(5_000)
                if (slot >= 0) {
                    val count = reader.readSampleData(decoder.getInputBuffer(slot) ?: return null, 0)
                    if (count < 0) {
                        decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        decoder.queueInputBuffer(slot, 0, count, reader.sampleTime, 0)
                        reader.advance()
                    }
                }
            }
            val out = decoder.dequeueOutputBuffer(info, 5_000)
            if (out < 0) continue
            decoder.getOutputBuffer(out)?.let { samples ->
                samples.position(info.offset).limit(info.offset + info.size)
                shape.add(samples, info.presentationTimeUs / length.toFloat())
            }
            decoder.releaseOutputBuffer(out, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return shape.result()
        }
    } finally {
        codec?.release()
        reader.release()
    }
}

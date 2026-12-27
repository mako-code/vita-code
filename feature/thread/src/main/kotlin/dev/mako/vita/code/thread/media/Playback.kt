package dev.mako.vita.code.thread

import android.text.format.DateUtils
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.RpcException
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** No line is longer than so many points of a screen. */
private const val FinestSteps = 4_000

/** The time beside the line may be behind by so much. */
private const val LongestStepMs = 100L

/** A sound or video, with a key that stays the same while its address changes. */
@Stable
internal data class Clip(val key: String, val target: MediaTarget, val video: Boolean)

/**
 * The one player of a conversation. Starting something stops whatever played before. It belongs to
 * the conversation and not to a row, so a sound plays on while its row is scrolled away.
 */
@Stable
@OptIn(UnstableApi::class)
internal class Playback(private val host: ThreadHost) : Player.Listener {
    var current by mutableStateOf<Clip?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf<String?>(null)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    /** Read while drawing. */
    var positionMs by mutableLongStateOf(0L)
        private set
    var ended by mutableStateOf(false)
        private set
    private var opening: Job? = null
    private var renewed = false
    private var wanted = false
    private var made: ExoPlayer? = null
    private val places = HashMap<String, Long>()

    private val player: ExoPlayer
        get() = made ?: ExoPlayer.Builder(host.graph.context)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().also {
                it.addListener(this)
                made = it
            }

    fun holds(key: String): Boolean = current?.key == key

    /** Plays, pauses, or starts again after the end or a failure. */
    fun toggle(clip: Clip) {
        if (!holds(clip.key)) return open(clip)
        when {
            failed != null -> open(clip)
            wanted -> pause()
            else -> {
                if (ended) seek(0)
                wanted = true
                player.play()
            }
        }
        refresh()
    }

    /** Lets [clip] play from where it stopped. One that plays already goes on. */
    fun play(clip: Clip) {
        if (!holds(clip.key) || !wanted) toggle(clip)
    }

    private fun open(clip: Clip) {
        current?.let { places[it.key] = if (ended) 0 else positionMs }
        renewed = false
        current = clip
        durationMs = 0
        positionMs = places[clip.key] ?: 0
        start(clip, renew = false)
    }

    private fun start(clip: Clip, renew: Boolean) {
        opening?.cancel()
        player.stop()
        failed = null
        ended = false
        wanted = true
        busy = true
        opening = host.mediaParts.scope.launch {
            try {
                val target = clip.target
                val address = when {
                    target.file != null -> android.net.Uri.fromFile(target.file).toString()
                    target.asset != null -> host.graph.assets.url(target.asset, renew).url
                    else -> target.url.orEmpty()
                }
                player.setMediaItem(MediaItem.fromUri(address), positionMs)
                player.prepare()
                player.playWhenReady = wanted
            } catch (error: RpcException) {
                fail(error.message ?: say(R.string.thread_it_cant_be_played))
            } catch (_: IOException) {
                fail(say(R.string.thread_isnt_connected, host.machine))
            }
        }
    }

    private fun fail(why: String) {
        failed = why
        wanted = false
        busy = false
        playing = false
    }

    fun pause() {
        wanted = false
        made?.pause()
        refresh()
    }

    fun seek(toMs: Long) {
        val to = toMs.coerceIn(0, durationMs.coerceAtLeast(0))
        ended = false
        positionMs = to
        made?.seekTo(to)
    }

    /** Where playback is now. Called once a frame by whoever shows it. A step too small to be seen is not told, since each one draws the page. */
    fun tick() {
        val now = made ?: return
        if (now.playbackState != Player.STATE_READY) return
        val at = now.currentPosition.coerceAtLeast(0)
        if (positionMs == 0L || abs(at - positionMs) >= (durationMs / FinestSteps).coerceAtMost(LongestStepMs)) positionMs = at
    }

    fun show(view: TextureView) = player.setVideoTextureView(view)

    fun hide(view: TextureView) {
        made?.clearVideoTextureView(view)
    }

    fun release() {
        opening?.cancel()
        made?.release()
        made = null
        current = null
        playing = false
        busy = false
    }

    private fun refresh() {
        val now = made ?: return
        playing = now.isPlaying
        busy = wanted && (opening?.isActive == true || now.playbackState == Player.STATE_BUFFERING)
        if (now.duration != C.TIME_UNSET) durationMs = now.duration
    }

    override fun onEvents(player: Player, events: Player.Events) = refresh()

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        // A call, another player or unplugged headphones can stop it too.
        if (!playWhenReady) wanted = false
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (state != Player.STATE_ENDED) return
        ended = true
        wanted = false
        positionMs = durationMs
        made?.pause()
        current?.let { places.remove(it.key) }
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        val clip = current ?: return
        val width = (size.width * size.pixelWidthHeightRatio).toInt()
        if (width > 0 && size.height > 0) host.mediaParts.sizes[clip.key] = MediaSize(width, size.height)
    }

    override fun onPlayerError(error: PlaybackException) {
        val clip = current ?: return
        if (clip.target.asset != null && !renewed && error.errorCode in 2000..2999) {
            renewed = true
            start(clip, renew = true)
        } else {
            fail(if (error.errorCode in 2000..2999) say(R.string.thread_it_could_not_be_loaded) else say(R.string.thread_this_phone_cant_play_it))
        }
    }
}

/** Follows the player frame by frame while [key] is what plays. */
@Composable
internal fun FollowPlayback(playback: Playback, key: String) {
    val moving = playback.playing && playback.holds(key)
    LaunchedEffect(playback, moving) {
        while (moving) Beat.of.frame { playback.tick() }
    }
}

/** The moving picture. A texture, since a list clips it and rounds its corners. */
@Composable
internal fun VideoSurface(playback: Playback, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context -> TextureView(context).also(playback::show) },
        modifier = modifier, onRelease = playback::hide,
    )
}

internal fun clock(ms: Long): String = DateUtils.formatElapsedTime((ms / 1_000).coerceAtLeast(0)).removePrefix("0")

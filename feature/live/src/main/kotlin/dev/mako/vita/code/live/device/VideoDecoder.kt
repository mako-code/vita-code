package dev.mako.vita.code.live.device

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import dev.mako.vita.protocol.VideoConfig
import java.nio.ByteBuffer

/**
 * Puts H.264 on a surface with as little delay as the phone's decoder allows: nothing is buffered,
 * every picture is shown as soon as it is ready, and one that is late gives way to the next.
 */
internal class VideoDecoder(
    private val surface: Surface,
    /** Called for each picture that goes to the screen. */
    private val onPicture: () -> Unit,
    /** Called once when the decoder stops working. */
    private val onBroken: () -> Unit,
) {
    private class Picture(val data: ByteArray, val offset: Int, val keyframe: Boolean)

    private val lock = Any()
    private var codec: MediaCodec? = null
    private var config: VideoConfig? = null
    private val waiting = ArrayDeque<Picture>()
    private val free = ArrayDeque<Int>()
    private var needsKeyframe = true
    private var clock = 0L

    /** Sets the decoder up, or anew when the picture changed its shape. False when this phone can't play it. */
    fun configure(next: VideoConfig, rotation: Int): Boolean = synchronized(lock) {
        val now = config
        if (codec != null && now != null && now.sps.contentEquals(next.sps) && now.pps.contentEquals(next.pps)) return true
        stop()
        if (!surface.isValid) return false
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, next.size.width, next.size.height).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(next.sps))
            setByteBuffer("csd-1", ByteBuffer.wrap(next.pps))
            setInteger(MediaFormat.KEY_ROTATION, rotation)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(next.size.width * next.size.height, 1 shl 20))
        }
        val created = try {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        } catch (_: Exception) {
            return false
        }
        try {
            val capabilities = created.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            if (capabilities.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            // Without this some decoders clock down between pictures and answer late.
            else format.setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
            created.setCallback(Callbacks(created), handler)
            created.configure(format, surface, null, 0)
            created.start()
        } catch (_: Exception) {
            created.release()
            return false
        }
        codec = created
        config = next
        true
    }

    /** Takes one picture. False when the decoder has fallen behind and needs a fresh start. */
    fun decode(data: ByteArray, offset: Int, keyframe: Boolean): Boolean = synchronized(lock) {
        val now = codec ?: return true
        if (needsKeyframe && !keyframe) return true
        needsKeyframe = false
        waiting.addLast(Picture(data, offset, keyframe))
        if (waiting.size > MaxWaiting) {
            waiting.clear()
            needsKeyframe = true
            return false
        }
        feed(now)
        true
    }

    private fun feed(codec: MediaCodec) {
        while (free.isNotEmpty() && waiting.isNotEmpty()) {
            val index = free.removeFirst()
            val unit = waiting.removeFirst()
            val length = unit.data.size - unit.offset
            try {
                val buffer = codec.getInputBuffer(index) ?: continue
                if (buffer.capacity() < length) {
                    codec.queueInputBuffer(index, 0, 0, clock, 0)
                    needsKeyframe = true
                    continue
                }
                buffer.clear()
                buffer.put(unit.data, unit.offset, length)
                clock += 1_000
                codec.queueInputBuffer(index, 0, length, clock, if (unit.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            } catch (_: IllegalStateException) {
                broke(codec)
                return
            }
        }
    }

    private fun broke(from: MediaCodec) {
        if (codec !== from) return
        stop()
        onBroken()
    }

    /** Lets go of the decoder and the surface before returning. */
    fun stop() = synchronized(lock) {
        val old = codec
        codec = null
        config = null
        waiting.clear()
        free.clear()
        needsKeyframe = true
        old?.let {
            runCatching { it.stop() }
            it.release()
        }
    }

    private inner class Callbacks(private val owner: MediaCodec) : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            synchronized(lock) {
                if (this@VideoDecoder.codec !== owner) return
                free.addLast(index)
                feed(owner)
            }
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            synchronized(lock) {
                if (this@VideoDecoder.codec !== owner) return
                try {
                    // A time that has come makes the screen take the newest picture and drop any before it.
                    if (info.size > 0) owner.releaseOutputBuffer(index, System.nanoTime()) else owner.releaseOutputBuffer(index, false)
                } catch (_: IllegalStateException) {
                    return broke(owner)
                }
            }
            onPicture()
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit

        override fun onError(codec: MediaCodec, error: MediaCodec.CodecException) = synchronized(lock) { broke(owner) }
    }

    private companion object {
        const val MaxWaiting = 8
        val handler: Handler by lazy { Handler(HandlerThread("device-video", Process.THREAD_PRIORITY_DISPLAY).apply { start() }.looper) }
    }
}

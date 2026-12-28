package dev.mako.vita.code.thread

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.ReadAloudSettings
import dev.mako.vita.protocol.ALOUD_LEVEL_MS
import dev.mako.vita.protocol.AloudLevel
import dev.mako.vita.protocol.AloudPlayback
import dev.mako.vita.protocol.AloudTextLimit
import dev.mako.vita.protocol.AloudTimings
import dev.mako.vita.protocol.AloudTrack
import dev.mako.vita.protocol.AloudVoice
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.aloudCatalog
import dev.mako.vita.protocol.aloudLevel
import dev.mako.vita.protocol.aloudRequest
import dev.mako.vita.protocol.aloudWordAt
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.smoothAloudLevel
import dev.mako.vita.protocol.str
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** The loudness at the place that plays, eased the way a meter moves. */
private fun levels(now: () -> Float): Flow<Float> = flow {
    var level = 0f
    while (true) {
        level = smoothAloudLevel(level, now())
        emit(level)
        delay(ALOUD_LEVEL_MS.toLong())
    }
}

// The phone's own voices

/** Holds the phone's speech engine, which takes a moment to start. */
internal class PhoneVoices(private val context: Context) {
    private var engine: TextToSpeech? = null

    fun close() {
        engine?.shutdown()
        engine = null
    }

    private suspend fun engine(): TextToSpeech = engine ?: suspendCancellableCoroutine<TextToSpeech?> { continuation ->
        var made: TextToSpeech? = null
        // The answer can come before the constructor has returned.
        var answer: Int? = null
        fun settle() {
            val status = answer ?: return
            val tts = made ?: return
            if (continuation.isActive) continuation.resume(tts.takeIf { status == TextToSpeech.SUCCESS })
        }
        made = TextToSpeech(context) { answer = it; settle() }
        settle()
        continuation.invokeOnCancellation { made.shutdown() }
    }?.also {
        it.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        engine = it
    } ?: throw IllegalStateException(say(R.string.thread_this_phone_has_no_voice_to))

    fun voice(settings: ReadAloudSettings) = AloudVoice(limit = minOf(3_500, TextToSpeech.getMaxSpeechInputLength()), leadsIn = false) { text, _, speed ->
        val tts = engine()
        val chosen = settings.voice.ifEmpty { null }?.let { name -> runCatching { tts.voices }.getOrNull()?.find { it.name == name } }
        when {
            chosen != null -> tts.voice = chosen
            settings.language != "auto" -> tts.language = Locale.forLanguageTag(settings.language)
            else -> runCatching { tts.defaultVoice }.getOrNull()?.let { tts.voice = it }
        }
        tts.setSpeechRate(speed)
        PhoneSpeech(tts, text)
    }
}

/** Android's engines cannot pause, so going on speaks the rest from the last word again. */
private class PhoneSpeech(private val tts: TextToSpeech, private val text: String) : AloudPlayback {
    private val start = CompletableDeferred<Unit>()
    private val end = CompletableDeferred<Unit>()
    private val meter = PhoneMeter()
    @Volatile private var at = 0
    @Volatile private var turn = 0
    private var stopped = false
    override val word = MutableStateFlow<IntRange?>(null)
    override val level: Flow<Float> = levels(meter::now)

    override fun play() {
        if (stopped) return
        val mine = ++turn
        val from = at
        val id = "aloud-${System.identityHashCode(this)}-$mine"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun current(utterance: String?) = utterance == id && mine == turn

            override fun onStart(utterance: String?) {
                if (!current(utterance)) return
                meter.begin()
                start.complete(Unit)
            }

            override fun onRangeStart(utterance: String?, rangeStart: Int, rangeEnd: Int, frame: Int) {
                if (!current(utterance)) return
                at = from + rangeStart
                word.value = aloudWordAt(text, at)
            }

            override fun onBeginSynthesis(utterance: String?, sampleRate: Int, format: Int, channels: Int) {
                if (current(utterance)) meter.format(sampleRate, format, channels)
            }

            override fun onAudioAvailable(utterance: String?, audio: ByteArray?) {
                if (current(utterance) && audio != null) meter.add(audio)
            }

            override fun onDone(utterance: String?) {
                if (current(utterance)) end.complete(Unit)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utterance: String?) = onError(utterance, TextToSpeech.ERROR)

            override fun onError(utterance: String?, code: Int) {
                if (current(utterance)) end.completeExceptionally(IllegalStateException(phoneProblem(code)))
            }
        })
        if (tts.speak(text.substring(from), TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) {
            end.completeExceptionally(IllegalStateException(phoneProblem(TextToSpeech.ERROR)))
        }
    }

    override fun pause() {
        if (stopped) return
        turn++
        meter.end()
        tts.stop()
    }

    /** Often asked for twice. The second time, the engine may already speak for someone else. */
    override fun stop() {
        if (stopped) return
        pause()
        stopped = true
    }

    override suspend fun started() = start.await()
    override suspend fun finished() = end.await()
    override fun seek(at: Int) = false
    override fun setSpeed(speed: Float) = false
}

private fun phoneProblem(code: Int) = when (code) {
    TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT -> say(R.string.thread_this_voice_needs_an_internet_connection)
    TextToSpeech.ERROR_NOT_INSTALLED_YET -> say(R.string.thread_this_voice_is_still_being_downloaded)
    else -> say(R.string.thread_the_phones_voice_stopped_working_try)
}

/** Measures what an engine hands over a little ahead of its sound. Engines that don't leave the meter at rest. */
private class PhoneMeter {
    private var perStep = 0
    private var began = 0L
    private var seconds = 0.0
    private var track = AloudTrack("")

    @Synchronized
    fun format(sampleRate: Int, format: Int, channels: Int) {
        track = AloudTrack("")
        seconds = 0.0
        perStep = if (format == AudioFormat.ENCODING_PCM_16BIT) sampleRate * channels * ALOUD_LEVEL_MS / 1_000 else 0
    }

    @Synchronized
    fun begin() {
        began = SystemClock.elapsedRealtime()
    }

    @Synchronized
    fun end() {
        began = 0
    }

    @Synchronized
    fun add(audio: ByteArray) {
        if (perStep <= 0) return
        val samples = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val found = ArrayList<AloudLevel>()
        while (samples.hasRemaining()) {
            val count = minOf(perStep, samples.remaining())
            var sum = 0.0
            repeat(count) { val sample = samples.get() / 32_768.0; sum += sample * sample }
            found += AloudLevel(seconds, aloudLevel(sum / count).toDouble())
            seconds += count.toDouble() / perStep * ALOUD_LEVEL_MS / 1_000
        }
        track.add(AloudTimings(levels = found))
    }

    @Synchronized
    fun now(): Float = if (began == 0L) 0f else track.levelAt((SystemClock.elapsedRealtime() - began) / 1_000.0)
}

// Speech made on a computer

private const val SynthesisPath = "/api/voice/synthesis"
private const val MakeTimeoutMs = 130_000L
private val json = "application/json".toMediaType()

/** Speech that [connection] makes with a local model or a hosted service, streamed while it is made. */
internal fun machineVoice(context: Context, connection: EnvironmentConnection, settings: ReadAloudSettings): AloudVoice {
    var known: dev.mako.vita.protocol.AloudCatalog? = null
    return AloudVoice(AloudTextLimit, leadsIn = true) { text, from, speed ->
        val catalog = known ?: aloudCatalog(connection.get("$SynthesisPath/${settings.provider}/models")).also { known = it }
        catalog.error?.let { throw IllegalStateException(it) }
        val model = settings.model.ifEmpty { catalog.defaultModel }
        val request = aloudRequest(text, model, settings.voice, speed, settings.language, from)
        val token = connection.post("$SynthesisPath/${settings.provider}/stream", request.toString().toRequestBody(json), timeoutMs = MakeTimeoutMs)
            .obj()?.get("token").str() ?: throw IOException(say(R.string.thread_sent_no_speech, connection.saved.label))
        val url = connection.request { api, _ -> api.url("$SynthesisPath/audio").newBuilder().addQueryParameter("token", token).build() }
        // Sound that was made faster plays as it is. Later changes count from there.
        val made = if (catalog.appliesSpeed(model)) speed else 1f
        MachineSpeech(context, url, AloudTrack(text), speed, { it / made }) { after, levelsAfter ->
            WireJson.decodeFromJsonElement(AloudTimings.serializer(), connection.post("$SynthesisPath/timings", buildJsonObject {
                put("token", token)
                put("after", after)
                put("levelsAfter", levelsAfter)
            }))
        }
    }
}

@OptIn(UnstableApi::class)
private class MachineSpeech(
    context: Context,
    private val url: HttpUrl,
    private val track: AloudTrack,
    speed: Float,
    private val rate: (Float) -> Float,
    timings: suspend (after: Int, levelsAfter: Int) -> AloudTimings,
) : AloudPlayback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val start = CompletableDeferred<Unit>()
    private val end = CompletableDeferred<Unit>()
    private var stopped = false

    /** Where in the speech the player's sound begins. A stream of unknown length can't be moved in, so it is opened again there. */
    private var opensAt = 0.0
    private val sources = ProgressiveMediaSource.Factory(DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(60_000))
    private val player = ExoPlayer.Builder(context)
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 300, 1_000).build())
        .build()

    init {
        player.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH).build(), false,
        )
        player.setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) start.complete(Unit)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) end.complete(Unit)
            }

            override fun onPlayerError(error: PlaybackException) {
                end.completeExceptionally(IOException(say(R.string.thread_the_speech_broke_off_try_again), error))
            }
        })
        player.setPlaybackSpeed(rate(speed))
        open(url)
        scope.launch { follow(timings) }
    }

    private fun open(from: HttpUrl) {
        player.setMediaSource(sources.createMediaSource(MediaItem.fromUri(from.toString())))
        player.prepare()
    }

    /** Marking words is a bonus. The sound goes on without it. */
    private suspend fun follow(timings: suspend (Int, Int) -> AloudTimings) {
        var failures = 0
        while (failures < 3) {
            try {
                val next = timings(track.wordCount, track.levelCount)
                track.add(next)
                if (next.done) return
                failures = 0
            } catch (_: IOException) {
                failures++
                delay(1_000)
            }
        }
    }

    private val seconds: Double get() = opensAt + player.currentPosition / 1_000.0

    override val word: Flow<IntRange?> = flow {
        while (true) {
            emit(if (stopped) null else track.wordAt(seconds)?.let { it.start until it.end })
            delay(40)
        }
    }.distinctUntilChanged()

    override val level: Flow<Float> = levels { if (!stopped && player.isPlaying) track.levelAt(seconds) else 0f }

    override fun play() {
        if (!stopped) player.play()
    }

    override fun pause() {
        if (!stopped) player.pause()
    }

    override fun stop() {
        if (stopped) return
        stopped = true
        scope.cancel()
        player.release()
    }

    override suspend fun started() = start.await()
    override suspend fun finished() = end.await()

    override fun seek(at: Int): Boolean {
        val to = track.secondsAt(at) ?: return false
        opensAt = to
        open(url.newBuilder().addQueryParameter("at", to.toString()).build())
        return true
    }

    override fun setSpeed(speed: Float): Boolean {
        if (!stopped) player.setPlaybackSpeed(rate(speed))
        return true
    }
}

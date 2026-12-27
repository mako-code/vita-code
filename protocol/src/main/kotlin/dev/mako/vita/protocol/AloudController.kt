package dev.mako.vita.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** One piece of speech that can be heard. Offsets count in the text it was made for. */
interface AloudPlayback {
    fun play()
    fun pause()

    /** Lets go of everything. Nothing is called after it. */
    fun stop()

    /** Returns once the first sound is out. */
    suspend fun started()

    /** Returns at the end of the speech, and throws when it broke off. */
    suspend fun finished()

    /** The word being spoken, or null between words. */
    val word: Flow<IntRange?>

    /** How loud it is, from 0 to 1. */
    val level: Flow<Float>

    /** Moves to the word at [at]. False while its time is unknown. */
    fun seek(at: Int): Boolean

    /** False when the player can't change speed on the way. */
    fun setSpeed(speed: Float): Boolean
}

/** A way to make speech. */
class AloudVoice(
    /** The longest text it takes at once. */
    val limit: Int,
    /** It can speak a sentence from its start and leave out the sound before a word, so the word is said in context. */
    val leadsIn: Boolean,
    /** Makes speech for a text. The sound begins at the offset given, or at the start. */
    val make: suspend (text: String, from: Int?, speed: Float) -> AloudPlayback,
)

enum class AloudStatus { Idle, Preparing, Playing, Paused, Failed }

data class AloudState(val id: String? = null, val status: AloudStatus = AloudStatus.Idle, val error: String? = null) {
    val active: Boolean get() = status == AloudStatus.Preparing || status == AloudStatus.Playing || status == AloudStatus.Paused
}

enum class AloudAction { Read, Cancel, Stop, Resume }

/** What the button of message [id] does now. */
fun AloudState.action(id: String): AloudAction = if (this.id != id) AloudAction.Read else when (status) {
    AloudStatus.Preparing -> AloudAction.Cancel
    AloudStatus.Playing -> AloudAction.Stop
    AloudStatus.Paused -> AloudAction.Resume
    else -> AloudAction.Read
}

/** Reads one reply at a time. Call it from one thread, the one [scope] runs on. */
class AloudController(private val scope: CoroutineScope, private val explain: (Exception) -> String) {
    private class Reading(val id: String, val voice: AloudVoice, var speed: Float) {
        var speech: AloudSpeech? = null

        /** The spoken word everything has got to. */
        var at = 0
        var pieceStart = 0
        var pieceFrom = 0
        var pieceEnd = 0
        var started = false
        var paused = false
    }

    private val _state = MutableStateFlow(AloudState())
    private val _place = MutableStateFlow<AloudPlace?>(null)
    private val playback = MutableStateFlow<AloudPlayback?>(null)
    private var reading: Reading? = null
    private var job: Job? = null

    val state: StateFlow<AloudState> = _state.asStateFlow()

    /** What is being said, as a place in the reply. */
    val place: StateFlow<AloudPlace?> = _place.asStateFlow()

    /** Measured only while someone looks at it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val level: Flow<Float> = playback.flatMapLatest { it?.level ?: flowOf(0f) }

    /** What the reply being read sounds like, once it is known. */
    val speech: AloudSpeech? get() = reading?.speech

    /**
     * Reads message [id]. [write] works out what it sounds like, and [from] which spoken word to begin at. When
     * that finds nothing to read, nothing is read.
     */
    fun start(id: String, voice: AloudVoice, speed: Float, from: (AloudSpeech) -> Int? = { 0 }, write: suspend () -> AloudSpeech) =
        begin(Reading(id, voice, speed), from, write)

    private fun begin(next: Reading, from: (AloudSpeech) -> Int?, write: suspend () -> AloudSpeech) {
        halt()
        reading = next
        publish(next)
        job = scope.launch {
            val problem = try {
                val speech = write()
                next.speech = speech
                from(speech)?.let { read(next, speech, it) }
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                explain(error)
            }
            if (reading !== next) return@launch
            reading = null
            _place.value = null
            _state.value = if (problem == null) AloudState() else AloudState(next.id, AloudStatus.Failed, problem)
        }
    }

    private suspend fun read(now: Reading, speech: AloudSpeech, offset: Int) {
        now.at = offset
        val lead = if (now.voice.leadsIn && offset > 0) aloudSentenceStart(speech.text, offset) else offset
        for (piece in splitAloud(speech.text.substring(lead), now.voice.limit)) {
            now.pieceStart = lead + piece.start
            now.pieceEnd = now.pieceStart + piece.text.length
            now.pieceFrom = offset.coerceIn(now.pieceStart, now.pieceEnd)
            now.at = now.pieceFrom
            now.started = false
            publish(now)
            // A speed picked meanwhile holds for the pieces after it too.
            val sound = now.voice.make(piece.text, (now.pieceFrom - now.pieceStart).takeIf { it > 0 }, now.speed)
            try {
                currentCoroutineContext().ensureActive()
                playback.value = sound
                coroutineScope {
                    val words = launch {
                        sound.word.collect { word ->
                            if (word != null) now.at = now.pieceStart + word.first
                            _place.value = word?.let { speech.placeOf(now.pieceStart + it.first, now.pieceStart + it.last + 1) }
                        }
                    }
                    val starts = launch {
                        sound.started()
                        now.started = true
                        publish(now)
                    }
                    if (!now.paused) sound.play()
                    sound.finished()
                    words.cancel()
                    starts.cancel()
                }
            } finally {
                if (playback.value === sound) playback.value = null
                sound.stop()
            }
        }
    }

    private fun publish(now: Reading) {
        if (reading !== now) return
        _state.value = AloudState(now.id, if (now.paused) AloudStatus.Paused else if (now.started) AloudStatus.Playing else AloudStatus.Preparing)
    }

    private fun halt() {
        reading = null
        job?.cancel()
        job = null
        // The job lets go of its sound only when it runs again, which would let two be heard at once.
        playback.value?.stop()
        playback.value = null
        _place.value = null
    }

    fun stop() {
        halt()
        _state.value = AloudState()
    }

    fun pause() {
        val now = reading ?: return
        if (now.paused) return
        now.paused = true
        playback.value?.pause()
        publish(now)
    }

    fun resume() {
        val now = reading ?: return
        if (!now.paused) return
        now.paused = false
        playback.value?.play()
        publish(now)
    }

    /** Reads on from a spoken word, also after a pause: within the sound where its time is known, else by reading again from it. */
    fun seek(at: Int) {
        val now = reading ?: return
        val speech = now.speech ?: return
        if (at in now.pieceFrom until now.pieceEnd && playback.value?.seek(at - now.pieceStart) == true) {
            now.at = at
            resume()
            return
        }
        begin(Reading(now.id, now.voice, now.speed), { at }) { speech }
    }

    fun setSpeed(speed: Float) {
        val now = reading ?: return
        if (now.speed == speed) return
        now.speed = speed
        if (playback.value?.setSpeed(speed) == true) return
        // Speech not begun yet takes the new speed by itself.
        val speech = now.speech ?: return
        val at = now.at
        begin(Reading(now.id, now.voice, speed).also { it.paused = now.paused }, { at }) { speech }
    }
}

// Keeping what is read in view

/** Something along the height of the conversation, counted from the top of what is visible. */
data class AloudSpan(val top: Float, val height: Float)

enum class AloudAway { Above, Below }

const val ALOUD_FOLLOW_PAUSE_MS = 3_000L

/**
 * How far to scroll down so that [target] is in the middle part of a view [viewHeight] high. Null while following
 * waits: the user's own scroll is recent, or has left the target out of view, and they are never pulled back.
 */
fun aloudFollow(target: AloudSpan, viewHeight: Float, sinceUserScroll: Long?): Float? {
    if (sinceUserScroll != null && (sinceUserScroll < ALOUD_FOLLOW_PAUSE_MS || aloudAway(target, viewHeight) != null)) return null
    val inside = target.top >= viewHeight * 0.2f && target.top + target.height <= viewHeight * 0.8f
    return if (inside) 0f else target.top - viewHeight * 0.4f
}

/** Which way [target] lies when none of it shows. */
fun aloudAway(target: AloudSpan, viewHeight: Float): AloudAway? = when {
    target.top + target.height < 0 -> AloudAway.Above
    target.top > viewHeight -> AloudAway.Below
    else -> null
}

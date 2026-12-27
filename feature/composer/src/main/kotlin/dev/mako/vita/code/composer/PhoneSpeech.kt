package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import dev.mako.vita.protocol.SpokenText
import dev.mako.vita.protocol.matchSpeechLanguage
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun phoneCanTranscribe(context: Context): Boolean = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

/**
 * Android's recogniser that runs on this phone. The other kind Android offers may send the sound to a
 * server, so it is never used, not even when this one fails.
 */
@SuppressLint("MissingPermission")
internal class PhoneEngine(private val context: Context, private val scope: CoroutineScope, private val onWords: (String) -> Unit, private val onLevel: (Float) -> Unit) : VoiceEngine {
    private val wanted: String = Locale.getDefault().stripExtensions().toLanguageTag()
    private val spokenName get() = Locale.forLanguageTag(language).getDisplayLanguage(Locale.getDefault())
    override var language: String = wanted
        private set

    /** Android 12 has no way to hand sound to the recogniser, so there it opens the microphone itself. */
    override val listens = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
    private val result = CompletableDeferred<String>()
    override val over: Boolean get() = result.isCompleted

    private data class Feed(val count: Int, val ended: Boolean)
    private val feed = MutableStateFlow(Feed(0, false))
    private val sound = ArrayList<ByteArray>()

    /** The next piece of sound to hand over. A session that ends early gives its unheard part to the next. */
    @Volatile private var next = 0
    private var pauseAt = -1

    // Everything below belongs to the main thread, as the recogniser demands.
    private var recognizer: SpeechRecognizer? = null
    private val heard = SpokenText()
    private var session = 0
    private var pipe: Pair<ParcelFileDescriptor, ParcelFileDescriptor.AutoCloseOutputStream>? = null
    private var pump: Job? = null
    private var ending = false
    private var stumbles = 0

    override suspend fun prepare(say: (String) -> Unit) = withContext(Dispatchers.Main) {
        if (!phoneCanTranscribe(context)) throw VoiceException(Language.resources.getString(R.string.composer_this_phone_has_no_speech_recognition_of_2), elsewhere = true)
        val made = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        recognizer = made
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) fetchLanguage(made, say)
        listen()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun fetchLanguage(made: SpeechRecognizer, say: (String) -> Unit) {
        // Some recognisers can't tell. Then listening itself shows whether the language is there.
        val support = support(made) ?: return
        matchSpeechLanguage(wanted, support.installedOnDeviceLanguages)?.let { language = it; return }
        val pending = matchSpeechLanguage(wanted, support.pendingOnDeviceLanguages)
        val found = pending ?: matchSpeechLanguage(wanted, support.supportedOnDeviceLanguages)
            ?: throw VoiceException(Language.resources.getString(R.string.composer_this_phone_cant_transcribe, spokenName), elsewhere = true)
        language = found
        val later = Language.resources.getString(R.string.composer_android_is_downloading_for_speech_try_again, spokenName)
        if (pending != null) throw VoiceException(later, elsewhere = true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            made.triggerModelDownload(intent())
            throw VoiceException(later, elsewhere = true)
        }
        say(Language.resources.getString(R.string.composer_android_is_downloading_for_speech, spokenName))
        when (download(made) { say(Language.resources.getString(R.string.composer_android_is_downloading_for_speech_2, spokenName, percent(it / 100f))) }) {
            Download.Done -> say("")
            Download.Later -> throw VoiceException(Language.resources.getString(R.string.composer_android_will_download_for_speech_when_it, spokenName), elsewhere = true)
            Download.Failed -> throw VoiceException(Language.resources.getString(R.string.composer_android_could_not_download_for_speech_check, spokenName), elsewhere = true)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun support(made: SpeechRecognizer): RecognitionSupport? = withTimeoutOrNull(5_000) {
        suspendCancellableCoroutine { waiting ->
            made.checkRecognitionSupport(intent(), Executor(Runnable::run), object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) { if (waiting.isActive) waiting.resume(support) }
                override fun onError(error: Int) { if (waiting.isActive) waiting.resume(null) }
            })
        }
    }

    private enum class Download { Done, Later, Failed }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun download(made: SpeechRecognizer, onProgress: (Int) -> Unit): Download = suspendCancellableCoroutine { waiting ->
        fun end(how: Download) { if (waiting.isActive) waiting.resume(how) }
        made.triggerModelDownload(intent(), context.mainExecutor, object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) { if (waiting.isActive) onProgress(completedPercent) }
            override fun onSuccess() = end(Download.Done)
            override fun onScheduled() = end(Download.Later)
            // It downloads all the same, only without telling how far it is.
            override fun onError(error: Int) = end(if (error == SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS) Download.Later else Download.Failed)
        })
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

    /** Starts a stretch of listening. A long pause ends one, and the next takes over where it stopped. */
    private fun listen() {
        val recognizer = recognizer ?: return
        val mine = ++session
        recognizer.setRecognitionListener(Listener(mine))
        val request = intent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val (reader, writer) = ParcelFileDescriptor.createPipe()
            val out = ParcelFileDescriptor.AutoCloseOutputStream(writer)
            pipe = reader to out
            request.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, reader)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SampleRate)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                .putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            pump = scope.launch(Dispatchers.IO) { pour(out) }
        }
        recognizer.startListening(request)
    }

    private suspend fun pour(out: ParcelFileDescriptor.AutoCloseOutputStream) {
        try {
            out.use {
                while (true) {
                    val at = next
                    val now = feed.first { it.count > at || it.ended }
                    if (at >= now.count) break
                    it.write(synchronized(sound) { sound[at] })
                    // The next stretch may already have started from an earlier place.
                    currentCoroutineContext().ensureActive()
                    next = at + 1
                }
            }
        } catch (_: IOException) {
            // The recogniser closed its end. Its listener says why.
        }
    }

    override fun hear(buffer: ByteArray, count: Int) {
        val piece = buffer.copyOf(count)
        val size = synchronized(sound) { sound.add(piece); sound.size }
        feed.update { it.copy(count = size) }
    }

    private fun endSession() {
        session++
        pump?.cancel()
        pump = null
        pipe?.let { (reader, out) -> runCatching { reader.close() }; runCatching { out.close() } }
        pipe = null
    }

    /** One stretch is over. Goes on listening unless the user is done. */
    private fun roll(after: Long = 0) {
        endSession()
        if (pauseAt in 0 until next) next = pauseAt
        pauseAt = -1
        val left = feed.value.count - next
        if (ending && (listens || left <= 0)) {
            result.complete(heard.text)
            return
        }
        scope.launch(Dispatchers.Main) {
            delay(after)
            if (ending && listens) result.complete(heard.text)
            if (!result.isCompleted) listen()
        }
    }

    private inner class Listener(private val mine: Int) : RecognitionListener {
        private val current get() = mine == session
        private fun words(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        private fun finished(results: Bundle?) {
            heard.finish(words(results))
            stumbles = 0
            onWords(heard.text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val part = words(partialResults)
            if (!current || part.isEmpty()) return
            pauseAt = -1
            heard.hearing(part)
            onWords(heard.text)
        }

        override fun onSegmentResults(segmentResults: Bundle) { if (current) finished(segmentResults) }
        override fun onResults(results: Bundle?) { if (current) { finished(results); roll() } }
        override fun onEndOfSegmentedSession() { if (current) { finished(null); pauseAt = -1; roll() } }
        override fun onEndOfSpeech() { if (current) pauseAt = next }
        override fun onRmsChanged(rmsdB: Float) { if (current && listens) onLevel(((rmsdB + 2) / 12).coerceIn(0f, 1f)) }
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() { if (current) pauseAt = -1 }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onError(error: Int) {
            if (!current) return
            heard.finish("")
            when (error) {
                // Silence is not a failure. The user may be thinking.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { pauseAt = -1; roll(200) }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_CLIENT ->
                    if (stumbles++ < 3) roll(400) else fail(error)
                else -> fail(error)
            }
        }
    }

    private fun fail(error: Int) {
        endSession()
        // Words that were already understood are worth more than the reason the rest is missing.
        if (heard.text.isNotEmpty()) {
            result.complete(heard.text)
            return
        }
        result.completeExceptionally(
            when (error) {
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> VoiceException(Language.resources.getString(R.string.composer_this_phone_cant_transcribe, spokenName), elsewhere = true)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceException(Language.resources.getString(R.string.composer_androids_speech_recognition_may_not_use_the))
                SpeechRecognizer.ERROR_AUDIO -> VoiceException(Language.resources.getString(R.string.composer_the_microphone_stopped_check_that_no_other))
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> VoiceException(Language.resources.getString(R.string.composer_the_phones_speech_recognition_is_busy_try))
                else -> VoiceException(Language.resources.getString(R.string.composer_the_phone_could_not_transcribe_that_try), elsewhere = true)
            },
        )
    }

    override suspend fun finish(whole: ByteArray): String {
        // A recording that is tried again has not been heard yet, not even its beginning.
        if (!listens && feed.value.count == 0) withContext(Dispatchers.Default) {
            for (from in whole.indices step Piece) whole.copyOfRange(from, minOf(from + Piece, whole.size)).let { hear(it, it.size) }
        }
        feed.update { it.copy(ended = true) }
        withContext(Dispatchers.Main) {
            ending = true
            if (listens) recognizer?.stopListening()
        }
        // It has to work through what is left. One that does not notice the end is told, then no longer waited for.
        var text: String?
        do {
            val at = next
            text = withTimeoutOrNull(6_000) { result.await() }
        } while (text == null && next != at && next < feed.value.count)
        text = text ?: run {
            withContext(Dispatchers.Main) { recognizer?.stopListening() }
            withTimeoutOrNull(6_000) { result.await() } ?: withContext(Dispatchers.Main) { heard.text }
        }
        return text.ifBlank { throw nothingHeard }
    }

    private companion object {
        /** A tenth of a second, in bytes. */
        const val Piece = SampleRate / 5
    }

    // Dictation closes on Main, even when the scope has been cancelled.
    @androidx.annotation.MainThread
    override fun close() {
        endSession()
        result.cancel()
        recognizer?.destroy()
        recognizer = null
    }
}

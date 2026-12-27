package dev.mako.vita.code.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.mako.vita.code.composer.holdsRecording
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.MicrophoneKind
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.SpeechFormat
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.speechRequest
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.widenPcm16
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal const val TestSeconds = 15
private const val Rate = 16_000

/** A quarter of a second, in bytes. */
private const val Shortest = Rate / 2

/** Why a test gave no words. [text] is a sentence for the user. */
internal class VoiceTestException(val text: Int) : Exception()

/** What a recording goes through. It ends by itself when it is full, and then waits: only the user sends it on. */
internal interface TestListener {
    fun level(heard: Float)
    fun full()
    fun writing()
}

/** Records from the call on until [done], and gives what was understood. */
internal fun interface VoiceTrial {
    suspend fun run(done: CompletableDeferred<Unit>, listener: TestListener): String
}

/** One short recording that is kept nowhere. Nothing is recorded before [start], and nothing is sent on before [finish]. */
@Stable
internal class VoiceTest(private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State
        data class Listening(val full: Boolean = false) : State
        data object Writing : State
        data class Heard(val text: String) : State
        /** [text] is a resource, and [reason] what the computer said, which goes first. */
        data class Failed(val text: Int, val reason: String? = null) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set
    val level = mutableFloatStateOf(0f)
    val busy: Boolean get() = state is State.Listening || state == State.Writing
    private var job: Job? = null
    private var done: CompletableDeferred<Unit>? = null

    fun start(trial: VoiceTrial) {
        if (busy) return
        val finished = CompletableDeferred<Unit>()
        done = finished
        level.floatValue = 0f
        state = State.Listening()
        job = scope.launch {
            // What was discarded says nothing any more, not even about its end.
            fun change(next: State) { if (done === finished) { state = next; if (next !is State.Listening) level.floatValue = 0f } }
            val listener = object : TestListener {
                override fun level(heard: Float) { if (done === finished) level.floatValue = heard }
                override fun full() { level(0f); if (!finished.isCompleted) change(State.Listening(full = true)) }
                override fun writing() = change(State.Writing)
            }
            try {
                val text = trial.run(finished, listener).trim()
                change(if (text.isEmpty()) State.Failed(R.string.settings_voice_test_nothing) else State.Heard(text))
            } catch (error: CancellationException) {
                throw error
            } catch (error: VoiceTestException) {
                change(State.Failed(error.text))
            } catch (error: Exception) {
                change(State.Failed(R.string.settings_voice_test_failed, error.speechMessage("").ifEmpty { null }))
            }
        }
    }

    /** The user is done speaking and wants the words. */
    fun finish() { done?.complete(Unit) }

    /** Drops the recording and what came of it, wherever it is. */
    fun discard() {
        done = null
        job?.cancel()
        job = null
        level.floatValue = 0f
        state = State.Idle
    }

    /** Out of sight nothing goes on listening or sending. Words that are there stay. */
    fun leave() { if (busy) discard() }
}

/** Where speech becomes text, in the words that stand beside the choice. */
internal fun voicePlace(destination: VoiceDestination, computer: String, text: android.content.res.Resources): String {
    val company = destination.provider?.let(::speechCompany)
    return if (company == null) text.getString(R.string.settings_voice_at_computer, computer) else text.getString(R.string.settings_voice_at_cloud, company, computer)
}

/** Sends the recording to the chosen computer, and with its key to a company, once the user has asked for the words. */
internal class ComputerTrial(
    private val connection: EnvironmentConnection, private val destination: VoiceDestination,
    private val record: suspend (CompletableDeferred<Unit>, TestListener) -> ByteArray,
) : VoiceTrial {
    override suspend fun run(done: CompletableDeferred<Unit>, listener: TestListener): String {
        val sound = record(done, listener)
        done.await()
        if (sound.size < Shortest) throw VoiceTestException(R.string.settings_voice_test_nothing)
        listener.writing()
        val narrow = connection.descriptor.value?.has("voicePcm16") == true
        val body = withContext(Dispatchers.Default) { if (narrow) speechRequest(sound, SpeechFormat.Pcm16) else speechRequest(widenPcm16(sound), SpeechFormat.Float32) }
            .toRequestBody("application/octet-stream".toMediaType())
        val provider = destination.provider
        val answer = if (provider == null) connection.post("/api/voice/transcribe", body, timeoutMs = 120_000)
        else connection.post("/api/voice/cloud/$provider/transcribe", body, destination.model?.let { mapOf("model" to it) }.orEmpty(), 130_000)
        return (answer.obj()?.get("text").str() ?: answer.obj()?.get("transcript").str()).orEmpty()
    }
}

/** Android's own recogniser, only the one that works on this phone. */
internal class PhoneTrial(private val context: Context, private val record: suspend (CompletableDeferred<Unit>, TestListener) -> ByteArray) : VoiceTrial {
    override suspend fun run(done: CompletableDeferred<Unit>, listener: TestListener): String {
        // Before Android 13 a recogniser takes no sound and opens the microphone itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return recognize(null, done, listener)
        val sound = record(done, listener)
        done.await()
        if (sound.size < Shortest) throw VoiceTestException(R.string.settings_voice_test_nothing)
        listener.writing()
        return recognize(sound, done, listener)
    }

    private suspend fun recognize(sound: ByteArray?, done: CompletableDeferred<Unit>, listener: TestListener): String = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) throw VoiceTestException(R.string.settings_voice_phone_unable)
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        val result = CompletableDeferred<String>()
        val pipe = if (sound == null) null else ParcelFileDescriptor.createPipe()
        try {
            recognizer.setRecognitionListener(Hearing(result, listener::level))
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().stripExtensions().toLanguageTag())
            if (pipe != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) request
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Rate)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            recognizer.startListening(request)
            coroutineScope {
                val feeding = launch {
                    if (pipe != null && sound != null) withContext(Dispatchers.IO) {
                        // The recogniser may close its end first. Its listener says why.
                        try { ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(sound) } } catch (_: IOException) { }
                    } else {
                        withTimeoutOrNull(TestSeconds * 1_000L) { done.await() } ?: listener.full()
                        recognizer.stopListening()
                        done.await()
                        listener.writing()
                    }
                }
                val text = try {
                    withTimeoutOrNull(60_000) { result.await() } ?: throw VoiceTestException(R.string.settings_voice_test_failed)
                } finally {
                    // Nobody reads any more, so a writer that waits for room is let go.
                    runCatching { pipe?.get(0)?.close() }
                }
                feeding.cancel()
                text
            }
        } finally {
            pipe?.forEach { runCatching { it.close() } }
            recognizer.destroy()
        }
    }

    private class Hearing(private val result: CompletableDeferred<String>, private val onLevel: (Float) -> Unit) : RecognitionListener {
        private val parts = ArrayList<String>()
        private fun take(results: Bundle?) { results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.ifEmpty { null }?.let(parts::add) }
        private fun end() { result.complete(parts.joinToString(" ")) }
        override fun onResults(results: Bundle?) { take(results); end() }
        override fun onSegmentResults(segmentResults: Bundle) = take(segmentResults)
        override fun onEndOfSegmentedSession() = end()
        override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2) / 12).coerceIn(0f, 1f))
        override fun onError(error: Int) {
            if (parts.isNotEmpty() || error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) return end()
            result.completeExceptionally(VoiceTestException(when (error) {
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> R.string.settings_voice_test_language
                SpeechRecognizer.ERROR_AUDIO -> R.string.settings_voice_test_microphone
                else -> R.string.settings_voice_test_failed
            }))
        }
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

private fun AudioDeviceInfo.kind(): MicrophoneKind? = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicrophoneKind.BuiltIn
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> MicrophoneKind.Wired
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> MicrophoneKind.Bluetooth
    else -> null
}

/** Sound from the first microphone in the user's order, as 16-bit samples in memory. */
@SuppressLint("MissingPermission")
internal suspend fun recordTest(context: Context, prefs: Prefs, done: CompletableDeferred<Unit>, listener: TestListener): ByteArray = withContext(Dispatchers.IO) {
    val audio = context.getSystemService(AudioManager::class.java)
    val sound = ByteArrayOutputStream()
    var recorder: AudioRecord? = null
    var routed = false
    try {
        val smallest = AudioRecord.getMinBufferSize(Rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val opened = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(smallest, Rate)).build()
        recorder = opened
        val devices = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.kind() != null }
        val wanted = microphoneOrder(prefs[DevicePrefs.microphones]).firstNotNullOfOrNull { entry ->
            devices.find { if (entry.uid != null) "${it.type}:${it.productName}:${it.address}" == entry.uid else it.kind() == entry.kind }
        }
        if (wanted != null) {
            opened.preferredDevice = wanted
            if (wanted.kind() == MicrophoneKind.Bluetooth) audio.availableCommunicationDevices.find { it.type == wanted.type && it.address == wanted.address }?.let { routed = audio.setCommunicationDevice(it) }
        }
        opened.startRecording()
        if (opened.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw VoiceTestException(R.string.settings_voice_test_microphone)
        val buffer = ByteArray(Rate / 10)
        while (!done.isCompleted && sound.size() < Rate * 2 * TestSeconds) {
            ensureActive()
            val count = opened.read(buffer, 0, buffer.size)
            if (count <= 0) throw VoiceTestException(R.string.settings_voice_test_microphone)
            sound.write(buffer, 0, count)
            val heard = loud(buffer, count)
            withContext(Dispatchers.Main) { listener.level(heard) }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: VoiceTestException) {
        throw error
    } catch (_: Exception) {
        throw VoiceTestException(R.string.settings_voice_test_microphone)
    } finally {
        recorder?.let { runCatching { it.stop() }; it.release() }
        if (routed) audio.clearCommunicationDevice()
    }
    if (!done.isCompleted) withContext(Dispatchers.Main) { listener.full() }
    sound.toByteArray()
}

/** From 0 in a quiet room to 1 for someone speaking up. */
internal fun loud(buffer: ByteArray, count: Int): Float {
    var sum = 0.0
    for (at in 0 until count / 2) {
        val sample = (buffer[at * 2].toInt() and 0xff) or (buffer[at * 2 + 1].toInt() shl 8)
        sum += sample.toDouble() * sample
    }
    val level = sqrt(sum / (count / 2).coerceAtLeast(1)) / 32768.0
    return ((20 * log10(level.coerceAtLeast(1e-5)) + 52) / 40).coerceIn(0.0, 1.0).toFloat()
}

/** Tries what is chosen above with a few spoken words. [machine] is the chosen computer, or null for this phone. */
@Composable
internal fun VoiceTestRows(destination: VoiceDestination?, machine: Machine?) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    // A recording was made for one place. With another choice it is gone.
    val test = remember(destination?.id) { VoiceTest(scope) }
    DisposableEffect(test) { onDispose { test.discard() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { test.leave() }
    fun record() {
        if (graph.holdsRecording()) return navigator.toast(resources.getString(R.string.settings_voice_test_busy))
        val sound: suspend (CompletableDeferred<Unit>, TestListener) -> ByteArray = { done, listener -> recordTest(context, graph.prefs, done, listener) }
        val trial = if (destination == null) PhoneTrial(context, sound) else ComputerTrial(machine?.connection ?: return, destination, sound)
        Haptics.begin(view)
        test.start(trial)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> if (yes) record() else navigator.toast(resources.getString(R.string.settings_microphone_why)) }
    fun begin() = if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record() else ask.launch(Manifest.permission.RECORD_AUDIO)
    val state = test.state
    if (state == VoiceTest.State.Idle) {
        val able = if (destination == null) remember { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) } else machine?.ready == true
        ValueRow(
            stringResource(R.string.settings_voice_test_record), modifier = Modifier.spot(Spot.VoiceTest), enabled = able,
            note = if (able) stringResource(R.string.settings_voice_test_detail, TestSeconds) else stringResource(R.string.settings_voice_test_unready),
        ) { begin() }
        return
    }
    Column(Modifier.spot(Spot.VoiceTest).cardRow(RowEdge).fillMaxWidth().padding(top = 13.dp, bottom = 12.dp)) {
        val words = Modifier.padding(horizontal = RowEdge)
        val title = when (state) {
            is VoiceTest.State.Listening -> if (state.full) R.string.settings_voice_test_full else R.string.settings_voice_test_listening
            VoiceTest.State.Writing -> R.string.settings_voice_test_working
            is VoiceTest.State.Failed -> state.text
            else -> R.string.settings_voice_test_heard
        }
        Text((state as? VoiceTest.State.Failed)?.reason ?: stringResource(title), Vita.type.label, words.semantics { liveRegion = LiveRegionMode.Polite }, color = if (state is VoiceTest.State.Failed) Vita.colors.rose else Vita.colors.muted)
        if (state is VoiceTest.State.Heard) Text(state.text, Vita.type.body, words.padding(top = 4.dp))
        if (state is VoiceTest.State.Listening) {
            if (!state.full) Box(words.padding(top = 8.dp).fillMaxWidth().height(36.dp).clipToBounds().clearAndSetSemantics { }) {
                Wave(Vita.wave, 1f, Modifier.fillMaxSize().graphicsLayer { val heard = test.level.floatValue; scaleY = 0.35f + 1.5f * heard; alpha = 0.45f + 0.55f * heard })
            }
            val company = destination?.provider?.let(::speechCompany)
            val next = when {
                destination == null -> stringResource(R.string.settings_voice_phone)
                company != null -> stringResource(R.string.settings_voice_test_goes_cloud, company, machine?.label.orEmpty())
                else -> stringResource(R.string.settings_voice_test_goes, machine?.label.orEmpty())
            }
            Text(next, Vita.type.small, words.padding(top = 8.dp), color = Vita.colors.muted)
        }
        val buttons = Modifier.padding(horizontal = 12.dp).padding(top = 12.dp)
        if (state == VoiceTest.State.Writing) Button(stringResource(R.string.settings_voice_test_discard), buttons.fillMaxWidth(), Tone.Quiet) { test.discard() }
        else ButtonPair(
            buttons,
            back = { Button(stringResource(R.string.settings_voice_test_discard), it, Tone.Quiet) { test.discard() } },
            ahead = {
                if (state is VoiceTest.State.Listening) Button(stringResource(R.string.settings_voice_test_transcribe), it) { Haptics.finish(view); test.finish() }
                else Button(stringResource(R.string.settings_voice_test_again), it) { test.discard(); begin() }
            },
        )
    }
}

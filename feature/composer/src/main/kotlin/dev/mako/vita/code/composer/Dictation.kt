package dev.mako.vita.code.composer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import dev.mako.vita.code.ui.Haptics
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Ticking
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.insertTranscript
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.obj
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Puts a recording into the draft it is meant for by then, which can be another one than when it began. */
internal typealias RecordingAttachment = suspend (Draft, java.io.File, String) -> Unit

/**
 * The one recording the app can have. It belongs to a draft and not to a screen, so it goes on while
 * the user looks something up in another thread.
 */
@Stable
internal class Dictation private constructor(private val graph: Graph) {
    sealed interface State {
        data object Idle : State
        data object Preparing : State
        data class Recording(val since: Long) : State
        data object Transcribing : State
        /** With [elsewhere] one of the user's computers could do it. With [kept] the recording is still here for [again]. */
        data class Failed(val message: String, val quiet: Boolean, val elsewhere: Boolean = false, val kept: Boolean = false) : State
    }

    /** A recording that could not be made into words yet. It stays in memory, and goes only where it was meant to go. */
    private class Take(val sound: ByteArray, val before: String, val start: Int, val end: Int, val attach: RecordingAttachment?)

    /** What is being recorded, as far as it goes. */
    private class Running(val before: String, val start: Int, val end: Int, val attach: RecordingAttachment?) {
        val sound = ByteArrayOutputStream()
        @Volatile var engine: VoiceEngine? = null
        fun take() = Take(sound.toByteArray(), before, start, end, attach)
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    /** The recording itself goes into the message, and not its words. */
    var asSound by mutableStateOf(false)
        private set

    /** The draft the words will go to. */
    var draft by mutableStateOf<Draft?>(null)
        private set
    val level = mutableFloatStateOf(0f)

    /** What was understood so far, while it is still being said. Only the phone itself can tell. */
    var words by mutableStateOf("")
        private set

    /** What takes a while before listening can begin. */
    var note by mutableStateOf("")
        private set
    val busy: Boolean get() = state != State.Idle && state !is State.Failed

    /** A recording that is in no message yet waits for another try. The next [start] would end it. */
    val waits: Boolean get() = !busy && take != null
    private var job: Job? = null
    private var stop: CompletableDeferred<Unit>? = null
    var transcriptRevision = 0L
        private set
    private var afterwards: (() -> Unit)? = null
    private var take: Take? = null
    private var running: Running? = null

    init {
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (!busy) return
                // The recording ends here, and what was said until now is not lost with it.
                val until = running
                val whole = take ?: until?.take()?.takeIf { it.sound.size >= Shortest }
                val target = draft
                val said = words
                cancel()
                // One that listens by itself leaves no sound, only what it has understood.
                until?.engine?.takeIf { it.listens && target != null && said.isNotBlank() }?.let { put(checkNotNull(target), until.take(), said, it.language) }
                take = whole
                state = State.Failed(Language.resources.getString(R.string.composer_recording_stopped_because_the_app_went_to), quiet = false, kept = whole != null)
                if (whole != null && target != null) keepSound(target, whole)
            }
        }
        graph.scope.launch(Dispatchers.Main.immediate) {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            lifecycle.addObserver(observer)
            try {
                // A recording was allowed to go to one place only.
                graph.voice.destination.drop(1).collect {
                    if (busy) cancel()
                    take = null
                    (state as? State.Failed)?.let { state = it.copy(kept = false) }
                }
            } finally {
                lifecycle.removeObserver(observer)
            }
        }
    }

    /** With [asSound] the recording itself is attached, for models that listen. */
    fun start(target: Draft, attach: RecordingAttachment? = null) {
        if (busy) return
        draft = target
        asSound = attach != null
        take = null
        val recording = target.text.selection.let { Running(target.string, it.min, it.max, attach) }
        val finished = CompletableDeferred<Unit>().also { stop = it }
        listen { hold ->
            val engine = if (attach == null) prepared(hold) else null
            recording.engine = engine
            running = recording
            val whole = withContext(Dispatchers.IO) { record(engine, finished, recording.sound); recording.take() }
            note = ""
            // One that gave up at once knows a better reason than a short recording.
            if (engine?.listens != true && engine?.over != true && whole.sound.size < Shortest) throw nothingHeard
            if (attach != null) asFile(target, whole, attach)
            else {
                if (engine is MachineEngine) take = whole
                write(target, whole, checkNotNull(engine))
            }
        }
    }

    /** A recording that goes into the message as it is needs nobody to write it down, so one that was cut short stands there at once. */
    private fun keepSound(target: Draft, whole: Take) {
        val attach = whole.attach ?: return
        graph.scope.launch(Dispatchers.Main) {
            if (runCatching { asFile(target, whole, attach) }.isFailure || take !== whole) return@launch
            take = null
            (state as? State.Failed)?.let { state = it.copy(kept = false) }
        }
    }

    private suspend fun asFile(target: Draft, whole: Take, attach: RecordingAttachment) {
        val copy = graph.drafts.files.create("wav")
        try {
            withContext(Dispatchers.IO) { copy.writeBytes(wav(whole.sound)) }
            // The follow-up can send and clear the draft as soon as this returns.
            attach(target, copy, "recording-${System.currentTimeMillis()}.wav")
        } catch (error: Exception) {
            copy.delete()
            throw error
        }
    }

    /** Tries the recording that is still here once more. Nothing has to be said again. */
    fun again() {
        val target = draft ?: return
        val whole = take ?: return start(target)
        if (busy) return
        asSound = whole.attach != null
        listen { hold -> if (whole.attach != null) asFile(target, whole, whole.attach) else write(target, whole, prepared(hold)) }
    }

    private suspend fun prepared(hold: (VoiceEngine) -> Unit): VoiceEngine {
        // Preparing may already have acquired the recognizer when support fails or the user cancels.
        val engine = engine().also(hold)
        withContext(Dispatchers.IO) {
            engine.prepare { text -> graph.scope.launch(Dispatchers.Main) { note = text } }
        }
        return engine
    }

    private suspend fun write(target: Draft, whole: Take, engine: VoiceEngine) {
        state = State.Transcribing
        if (!put(target, whole, engine.finish(whole.sound), engine.language)) throw nothingHeard
        if (afterwards == null) transcriptRevision++
    }

    private fun put(target: Draft, whole: Take, words: String, language: String): Boolean {
        val result = insertTranscript(whole.before, whole.start, whole.end, target.string, words, language) ?: return false
        target.text.edit {
            replace(0, length, result.text)
            placeCursorBeforeCharAt(result.caret.coerceAtMost(length))
        }
        target.ways += How.Voice
        return true
    }

    /** Runs [work] as the one thing going on, and says what went wrong. [work] hands over the engine it opens, to be closed. */
    private fun listen(work: suspend (hold: (VoiceEngine) -> Unit) -> Unit) {
        state = State.Preparing
        words = ""
        note = ""
        afterwards = null
        running = null
        job = graph.scope.launch(Dispatchers.Main) {
            var engine: VoiceEngine? = null
            try {
                work { engine = it }
                take = null
                running = null
                state = State.Idle
                afterwards?.invoke()
            } catch (error: CancellationException) {
                throw error
            } catch (error: AttachException) {
                fail(error.message.orEmpty(), quiet = false)
            } catch (error: VoiceException) {
                // Where nothing was said there is nothing to try again.
                if (error.quiet) take = null
                fail(error.message.orEmpty(), error.quiet, error.elsewhere)
            } catch (error: Exception) {
                fail((error as? MicrophoneException)?.message ?: Language.resources.getString(R.string.composer_the_recording_could_not_be_finished_try), quiet = false)
            } finally {
                engine?.close()
                level.floatValue = 0f
                words = ""
                note = ""
            }
        }
    }

    private suspend fun fail(message: String, quiet: Boolean, elsewhere: Boolean = false) {
        if (!quiet && take == null) take = running?.take()?.takeIf { it.sound.size >= Shortest }
        running = null
        val failed = State.Failed(message, quiet, elsewhere, kept = take != null)
        state = failed
        if (quiet) {
            delay(2_500)
            if (state === failed) state = State.Idle
        }
    }

    private suspend fun engine(): VoiceEngine {
        val destination = graph.voice.destination.value ?: return PhoneEngine(
            graph.context, graph.scope,
            onWords = { words = it }, onLevel = { heard -> follow(heard) },
        )
        val connection = graph.environments.find(destination.environmentId) ?: throw VoiceException(Language.resources.getString(R.string.composer_the_computer_you_chose_for_voice_is))
        return MachineEngine(connection, destination)
    }

    private fun follow(heard: Float) {
        level.floatValue += (heard - level.floatValue) * if (heard > level.floatValue) 0.6f else 0.22f
    }

    private suspend fun record(engine: VoiceEngine?, finished: CompletableDeferred<Unit>, whole: ByteArrayOutputStream): Unit = kotlinx.coroutines.coroutineScope {
        if (engine?.listens == true) {
            withContext(Dispatchers.Main) { state = State.Recording(System.currentTimeMillis()) }
            withTimeoutOrNull(MaxMinutes * 60_000L) { while (!finished.isCompleted && !engine.over) delay(100) }
            return@coroutineScope
        }
        Microphone(graph.context, graph.prefs).use { microphone ->
            microphone.start()
            withContext(Dispatchers.Main) { state = State.Recording(System.currentTimeMillis()) }
            val buffer = ByteArray(SampleRate / 10)
            while (!finished.isCompleted && engine?.over != true && whole.size() < MaxBytes) {
                kotlinx.coroutines.currentCoroutineContext()[Job]?.let { if (!it.isActive) throw CancellationException() }
                val count = microphone.read(buffer)
                if (count <= 0) throw VoiceException(Language.resources.getString(R.string.composer_the_microphone_stopped_check_that_no_other))
                whole.write(buffer, 0, count)
                engine?.hear(buffer, count)
                follow(loudness(buffer, count))
            }
        }
    }

    /** Ends the recording and keeps it. [then] runs once the words are in the draft. */
    fun finish(then: (() -> Unit)? = null) {
        afterwards = then
        stop?.complete(Unit)
    }

    /** The draft [from] ends. What could not be written down for it yet goes to [to] with the next try. */
    fun handOver(from: Draft, to: Draft) {
        if (!busy && draft === from && (take != null || state is State.Failed)) draft = to
    }

    /** Leaving a draft keeps the recording and only calls off the sending that would follow. */
    fun dropFollowUp() {
        afterwards = null
    }

    fun cancel() {
        job?.cancel()
        afterwards = null
        take = null
        running = null
        state = State.Idle
        level.floatValue = 0f
    }

    fun dismiss() {
        if (state is State.Failed) state = State.Idle
        take = null
    }

    companion object {
        private const val MaxMinutes = 10

        /** A quarter of a second, in bytes. */
        private const val Shortest = SampleRate / 2
        private const val MaxBytes = SampleRate * 2 * 60 * MaxMinutes

        fun holdsRecording(graph: Graph): Boolean =
            graph.keptIfPresent(Dictation::class.java)?.let { it.busy || it.take != null } == true

        fun of(graph: Graph): Dictation = graph.kept(Dictation::class.java) { Dictation(graph) }
    }
}

/** Includes a recording still waiting to be transcribed or retried. */
fun Graph.holdsRecording(): Boolean = Dictation.holdsRecording(this)

/** Writing help can still be putting words in the draft after its page has been left. */
fun Draft.writingNow(): Boolean = (help as? Help)?.busy == true

/** Loads a computer's model ahead of the first word, at most every two minutes. */
private class Warmup {
    private val last = java.util.WeakHashMap<EnvironmentConnection, Long>()

    suspend fun run(connection: EnvironmentConnection) {
        if (connection.link.value != Link.Online) return
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(last) {
            if (last[connection]?.let { now - it < 120_000 } == true) return
            last[connection] = now
        }
        try {
            val status = connection.get("/api/voice/status").obj()
            if (status?.get("supported").bool() == false || status?.get("supportsConcurrentPreparation").bool() != true) return
            connection.post("/api/voice/models/prepare", kotlinx.serialization.json.JsonObject(emptyMap()))
        } catch (error: Exception) {
            synchronized(last) { if (last[connection] == now) last.remove(connection) }
            if (error !is IOException) throw error
        }
    }
}

/** Whether a microphone button makes sense here: the phone can do it, a computer was chosen, or one could be. */
@Composable
internal fun rememberCanDictate(): Boolean {
    val graph = LocalGraph.current
    val wanted by graph.prefs.state(DevicePrefs.dictation)
    if (!wanted) return false
    val microphone = remember(graph) { graph.context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) }
    if (!microphone) return false
    val destination by graph.voice.destination.collectAsStateWithLifecycle()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val chosen = destination?.takeIf { it.provider == null }?.let { voice -> connections?.find { it.id == voice.environmentId } }
    val link = chosen?.link?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(chosen, link) {
        if (chosen != null && link == Link.Online) {
            val warmup = graph.kept(Warmup::class.java) { Warmup() }
            // Changing the selected computer must not cancel an in-flight preparation
            // and clear its cooldown after the server has already received the request.
            graph.scope.launch(Dispatchers.IO) { warmup.run(chosen) }
        }
    }
    if (destination != null) return true
    if (connections.orEmpty().any { it.descriptor.collectAsStateWithLifecycle().value?.has("voiceTranscription") == true }) return true
    return remember(graph) { phoneCanTranscribe(graph.context) }
}

/** Asks for the microphone the first time, and leads to Android's settings once asking is no longer allowed. */
@Composable
internal fun rememberMicrophoneAccess(say: (String, String?, () -> Unit) -> Unit): ((() -> Unit) -> Unit) {
    val context = LocalContext.current
    // In a window of its own, such as the camera, the context is not the activity.
    val activity = LocalActivity.current
    val tell by rememberUpdatedState(say)
    var granted by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val next = granted
        granted = null
        if (allowed) next?.invoke()
        else if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false) {
            tell(Language.resources.getString(R.string.composer_vita_code_cant_use_the_microphone), Language.resources.getString(R.string.composer_settings)) { openAppSettings(context) }
        }
    }
    return remember(launcher) {
        { action ->
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
            else {
                granted = action
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}

/** Said once, for models that can listen to the recording itself. */
@Composable
internal fun AudioHintSheet(close: () -> Unit, onSettings: () -> Unit, onDictate: () -> Unit) {
    Box(Modifier.verticalScroll(rememberScrollState())) {
        SheetBody(stringResource(R.string.composer_this_model_can_listen)) {
            Text(stringResource(R.string.composer_it_can_take_your_recording_as_it), Vita.type.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 20.dp), color = Vita.colors.muted)
            Button(stringResource(R.string.composer_dictate_as_text), Modifier.fillMaxWidth()) { close(); onDictate() }
            Button(stringResource(R.string.composer_voice_settings), Modifier.fillMaxWidth().padding(top = 10.dp), Tone.Quiet) { close(); onSettings() }
        }
    }
}

/** Starts listening for a draft once the microphone is allowed, or says what is missing. */
@Composable
internal fun rememberDictationStart(): (Draft, RecordingAttachment?) -> Unit {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val dictation = remember(graph) { Dictation.of(graph) }
    val microphone = rememberMicrophoneAccess { message, action, run -> navigator.toast(message, action, run) }
    return { draft, attach ->
        if (attach == null && graph.voice.destination.value == null && !phoneCanTranscribe(graph.context)) {
            navigator.toast(Language.resources.getString(R.string.composer_this_phone_has_no_speech_recognition_of), Language.resources.getString(R.string.composer_voice_settings)) { navigator.open(Route.Settings("voice")) }
        } else {
            fun listen() = microphone { dictation.start(draft, attach) }
            // It can belong to another chat, and it is the only copy.
            if (dictation.waits) navigator.confirm(
                Language.resources.getString(R.string.composer_discard_recording), Language.resources.getString(R.string.composer_record_over),
                Language.resources.getString(R.string.composer_record_again),
            ) { listen() } else listen()
        }
    }
}

/** Speaks into [draft]: a microphone, then the voice and a way to finish or discard. Empty when dictation isn't possible. */
@Composable
fun DictationButton(draft: Draft, modifier: Modifier = Modifier) {
    val dictation = Dictation.of(LocalGraph.current)
    val can = rememberCanDictate()
    val begin = rememberDictationStart()
    if (dictation.draft === draft && dictation.busy) Row(modifier.widthIn(max = 280.dp), verticalAlignment = Alignment.CenterVertically) {
        Listening(dictation)
        IconButton(Icons.Check, stringResource(R.string.composer_finish_recording)) { dictation.finish() }
    } else if (can) IconButton(Icons.Mic, stringResource(R.string.composer_dictate), modifier, tint = Vita.colors.muted) { begin(draft, null) }
}

/** What is being heard for [draft], or what went wrong. Empty otherwise. */
@Composable
fun DictationStatus(draft: Draft, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val colors = Vita.colors
    val dictation = Dictation.of(LocalGraph.current)
    val mine = dictation.draft === draft
    val view = LocalView.current
    val hears = mine && dictation.state is Dictation.State.Recording
    val heard = remember(dictation) { booleanArrayOf(hears) }
    LaunchedEffect(hears) {
        if (hears != heard[0]) if (hears) Haptics.begin(view) else Haptics.finish(view)
        heard[0] = hears
    }
    val spoken = if (mine && dictation.busy) dictation.note.ifEmpty { dictation.words } else ""
    val trouble = (dictation.state as? Dictation.State.Failed)?.takeIf { mine }
    Column(modifier) {
        AnimatedVisibility(spoken.isNotEmpty()) {
            val last = remember { mutableStateOf(spoken) }
            if (spoken.isNotEmpty()) last.value = spoken
            // The end is what is being said now, so a long text loses its beginning.
            Text(last.value.let { if (it.length > 140) "…${it.takeLast(140).substringAfter(' ')}" else it }, Vita.type.small, Modifier.fillMaxWidth().padding(horizontal = if (LocalDocked.current) DockText else 24.dp).padding(top = if (LocalDocked.current) 16.dp else 8.dp, bottom = 8.dp), color = colors.muted, maxLines = 4)
        }
        AnimatedVisibility(trouble != null) {
            val last = remember { mutableStateOf(trouble) }
            if (trouble != null) last.value = trouble
            val shown = last.value ?: return@AnimatedVisibility
            val start = if (LocalDocked.current) DockText else 24.dp
            // With large letters the word beside it would leave the reason no room.
            val below = LocalDensity.current.fontScale > 1.35f
            val action: @Composable (Modifier) -> Unit = { place ->
                if (shown.elsewhere) Text(stringResource(R.string.composer_use_a_computer), Vita.type.label, place.press { dictation.dismiss(); navigator.open(Route.Settings("voice")) }.heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 15.dp), maxLines = 1)
                if (shown.kept) Text(stringResource(R.string.composer_try_again), Vita.type.label, place.press { dictation.again() }.heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 15.dp), maxLines = 1)
            }
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(start = start, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shown.message, Vita.type.small, Modifier.weight(1f).padding(vertical = 8.dp), color = if (shown.quiet) colors.muted else colors.rose)
                    if (!below) action(Modifier)
                    if (!shown.quiet) IconButton(Icons.Close, stringResource(R.string.composer_dismiss), tint = colors.muted, onClick = dictation::dismiss)
                }
                if (below) action(Modifier.padding(start = start - 6.dp))
            }
        }
    }
}

internal fun openAppSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** What the tools row becomes while someone speaks: a cross, their voice as a wave, and the time. */
@Composable
internal fun RowScope.Listening(dictation: Dictation) {
    val state = dictation.state
    IconButton(Icons.Close, stringResource(R.string.composer_discard_recording), tint = Vita.colors.muted, onClick = dictation::cancel)
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.keepScreenOn().fillMaxWidth().height(26.dp).clip(Shapes.image).semantics { contentDescription = if (state is Dictation.State.Recording) Language.resources.getString(R.string.composer_recording) else Language.resources.getString(R.string.composer_working) }) {
            VoiceWave(dictation, Modifier.fillMaxSize())
        }
        // Words and a recording are sent as different things, so it says all the time which of them this becomes.
        Text(stringResource(if (dictation.asSound) R.string.composer_mode_sound else R.string.composer_mode_words), Vita.type.tiny, color = Vita.colors.muted, maxLines = 1)
    }
    Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
        when (state) {
            is Dictation.State.Recording -> Ticking(state.since, Vita.colors.muted)
            else -> Dots()
        }
    }
}

/** The app's wave, as tall as the voice is loud. */
@Composable
private fun VoiceWave(dictation: Dictation, modifier: Modifier) {
    Wave(
        Vita.wave, energy = 1f,
        modifier = modifier.graphicsLayer {
            val heard = dictation.level.floatValue
            scaleY = 0.35f + 1.5f * heard
            alpha = 0.45f + 0.55f * heard
        },
    )
}

/** A recording that goes on after its screen was left. It sits at the edge, out of the way, and leads back. */
@Composable
fun DictationPill(shownDraft: String?, onReturn: (draftKey: String) -> Unit, modifier: Modifier = Modifier) {
    val dictation = Dictation.of(LocalGraph.current)
    val key = dictation.draft?.key
    val failed = dictation.state as? Dictation.State.Failed
    AnimatedVisibility(
        key != null && key != shownDraft && (dictation.busy || failed != null), modifier,
        enter = slideInHorizontally(Springs.bouncy()) { it } + fadeIn(), exit = slideOutHorizontally(Springs.settle()) { it } + fadeOut(),
    ) {
        Row(
            Modifier.padding(end = 8.dp).clip(Shapes.cut).background(Vita.colors.raised).padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (failed != null) {
                Text(failed.message, Vita.type.small, Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp).width(150.dp), maxLines = 3)
                IconButton(Icons.Refresh, stringResource(if (failed.kept) R.string.composer_try_again else R.string.composer_record_again)) { dictation.again() }
                IconButton(Icons.Close, stringResource(R.string.composer_dismiss), onClick = dictation::dismiss)
            } else {
                Box(Modifier.keepScreenOn().width(64.dp).height(36.dp).clip(CircleShape).semantics { contentDescription = Language.resources.getString(R.string.composer_go_back_to_the_message_being_dictated) }.press { key?.let(onReturn) }) {
                    VoiceWave(dictation, Modifier.fillMaxSize())
                }
                (dictation.state as? Dictation.State.Recording)?.let { Ticking(it.since, Vita.colors.muted) }
                IconButton(Icons.Close, stringResource(R.string.composer_discard_recording), tint = Vita.colors.muted, onClick = dictation::cancel)
                IconButton(Icons.Check, stringResource(R.string.composer_finish_recording)) { dictation.finish() }
            }
        }
    }
}

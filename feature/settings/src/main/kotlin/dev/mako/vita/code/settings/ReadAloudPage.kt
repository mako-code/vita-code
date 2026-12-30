package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.fillMaxWidth
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ReadAloudSettings
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val SpeakingCompanies = listOf("xai", "openrouter", "elevenlabs")
private const val WordTiming = "word-timing"

@Composable
fun ReadAloudPage(onBack: (() -> Unit)?) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val settings by graph.prefs.state(DevicePrefs.readAloud)
    val preview = remember { SpeechPreview(context, work) }
    DisposableEffect(preview) { onDispose { preview.close() } }
    fun change(next: ReadAloudSettings) {
        preview.stop()
        graph.prefs[DevicePrefs.readAloud] = next
    }
    val machine = state.machines.find { it.id == settings.environmentId }
    val remote = settings.provider != "off" && settings.provider != "system"
    var reads by remember { mutableIntStateOf(0) }
    var catalog by remember(settings.environmentId, settings.provider) { mutableStateOf<Result<JsonObject>?>(null) }
    val known = catalog?.getOrNull()
    val models = known?.get("models").arr().orEmpty().mapNotNull { it.obj() }
    val modelId = settings.model.ifEmpty { known?.get("defaultModel").str().orEmpty() }
    val model = models.find { it["id"].str() == modelId }
    val install = model?.get("install").obj().takeIf { settings.provider == "local" }
    val timing = known?.get("wordTimingModel").obj()
    val loading = listOf(install, timing).any { it?.get("state").str() in setOf("downloading", "verifying") }
    LaunchedEffect(settings.environmentId, settings.provider, machine?.ready, reads, loading) {
        if (!remote || machine?.ready != true) return@LaunchedEffect
        do {
            val read = attempt { machine.connection.get("/api/voice/synthesis/${settings.provider}/models").obj() ?: JsonObject(emptyMap()) }
            if (read.isSuccess || catalog == null) catalog = read
            delay(1_000)
        } while (loading)
    }
    val keys = rememberSpeechKeys(machine.takeIf { remote && settings.provider != "local" }, reads)
    val company = known?.get("apiKeyProvider").str()
    val keySaved = company?.let { keys?.get(it).bool() }

    SettingPage(stringResource(R.string.settings_read_aloud), onBack) {
        section("source", note = resources.getString(if (settings.provider == "off") R.string.settings_aloud_off else R.string.settings_aloud_note)) {
            LinkRow(stringResource(R.string.settings_aloud_with), aloudSource(settings, state), modifier = Modifier.spot(Spot.AloudWith)) { navigator.sheet { close -> SourceSheet(settings, state.machines, close, { change(it) }) } }
            if (settings.provider == "off") return@section
            if (remote && known?.get("supportsModelSelection").bool() == true && models.isNotEmpty()) {
                val title = stringResource(R.string.settings_model)
                ValueRow(title, model?.get("name").str() ?: modelId) {
                    val choices = models.map { one -> Choice(one["id"].str().orEmpty(), one["name"].str().orEmpty(), one["description"].str()) }
                    navigator.sheet { close -> SearchPicker(title, choices, modelId) { change(settings.copy(model = it, voice = "")); close() } }
                }
            }
            if (!remote || (known?.get("supportsVoiceSelection").bool() == true && models.isNotEmpty())) VoiceRow(settings, model, preview, { change(it) })
            PickRow(stringResource(R.string.settings_speed), Speeds.map { Choice(it, speedText(it)) }, settings.speed, modifier = Modifier.spot(Spot.AloudSpeed)) { change(settings.copy(speed = it)) }
            ValueRow(stringResource(if (preview.playing) R.string.settings_preview_stop else R.string.settings_preview), modifier = Modifier.spot(Spot.AloudSample), enabled = !remote || machine?.ready == true) {
                if (preview.playing) preview.stop() else preview.play(settings, modelId, machine, model?.get("speedAppliedByProvider").bool() ?: known?.get("speedAppliedByProvider").bool() ?: false)
            }
            Problem(preview.problem ?: known?.get("error").str()?.ifEmpty { null } ?: stringResource(R.string.settings_aloud_unread).takeIf { catalog?.isFailure == true })
            if (remote && machine?.ready != true) Problem(stringResource(R.string.settings_aloud_offline))
        }
        if (settings.provider == "off") return@SettingPage
        section("reading") {
            ToggleRow(stringResource(R.string.settings_aloud_background), settings.backgroundPlayback, Modifier.spot(Spot.AloudBackground)) { change(settings.copy(backgroundPlayback = it)) }
            ToggleRow(stringResource(R.string.settings_aloud_skip_code), settings.skipCodeBlocks, Modifier.spot(Spot.AloudSkipCode)) { change(settings.copy(skipCodeBlocks = it)) }
        }
        if (machine != null && install != null) section("install", resources.getString(R.string.settings_for_everyone, machine.label)) { ModelInstall(machine, modelId, model?.get("name").str() ?: modelId, install) { reads++ } }
        if (machine != null && timing != null) section("timing", resources.getString(R.string.settings_word_timing), resources.getString(R.string.settings_word_timing_note)) {
            ModelInstall(machine, WordTiming, stringResource(R.string.settings_word_timing_model), timing) { reads++ }
        }
        if (machine != null && company != null) section("key", resources.getString(R.string.settings_for_everyone, machine.label), if (keySaved == true) resources.getString(R.string.settings_key_shared) else null) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (keySaved == false) Text(stringResource(R.string.settings_key_needed, machine.label, speechCompany(company)), Vita.type.small, Modifier.padding(horizontal = 8.dp).padding(bottom = 10.dp), color = Vita.colors.amber)
                SpeechKeyForm(machine, company, keySaved == true) { reads++ }
            }
        }
    }
}

private val Speeds = listOf(0.75f, 1f, 1.25f, 1.5f)

internal fun speedText(speed: Float): String = "${java.text.NumberFormat.getInstance().format(speed.toDouble())}×"

/** Who reads, and on which computer. */
@Composable
internal fun aloudSource(settings: ReadAloudSettings, state: ScopeState): String {
    val label = state.machines.find { it.id == settings.environmentId }?.label ?: stringResource(R.string.settings_voice_gone)
    return when (settings.provider) {
        "off" -> stringResource(R.string.settings_off)
        "system" -> stringResource(R.string.settings_aloud_system)
        "local" -> label
        else -> "${speechCompany(settings.provider)}  ·  $label"
    }
}

@Composable
private fun SourceSheet(settings: ReadAloudSettings, machines: List<Machine>, close: () -> Unit, onChange: (ReadAloudSettings) -> Unit) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    fun pick(provider: String, environmentId: String?) {
        close()
        if (provider != settings.provider || environmentId != settings.environmentId) onChange(settings.copy(provider = provider, environmentId = environmentId, model = "", voice = ""))
    }
    SettingSheet(stringResource(R.string.settings_aloud_with)) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Rows {
                ChoiceRow(stringResource(R.string.settings_off), settings.provider == "off") { pick("off", null) }
                ChoiceRow(stringResource(R.string.settings_aloud_system), settings.provider == "system", stringResource(R.string.settings_aloud_system_detail)) { pick("system", null) }
            }
            machines.forEach { machine ->
                val here = settings.environmentId == machine.id
                Rows(title = machine.label) {
                    ChoiceRow(stringResource(R.string.settings_model_local), here && settings.provider == "local", stringResource(R.string.settings_aloud_local_detail)) { pick("local", machine.id) }
                    SpeakingCompanies.forEach { provider ->
                        val name = speechCompany(provider)
                        ChoiceRow(name, here && settings.provider == provider) {
                            if (here && settings.provider == provider) close()
                            else navigator.confirm(resources.getString(R.string.settings_aloud_use_title, name), resources.getString(R.string.settings_aloud_use, name, machine.label), resources.getString(R.string.settings_cloud_use_action), danger = false) { pick(provider, machine.id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceRow(settings: ReadAloudSettings, model: JsonObject?, preview: SpeechPreview, onChange: (ReadAloudSettings) -> Unit) {
    val navigator = LocalNavigator.current
    val title = stringResource(R.string.settings_voice)
    val standard = stringResource(R.string.settings_voice_default)
    val names = model?.get("voiceNames").obj()
    val listed = if (settings.provider == "system") preview.voices else model?.get("voices").arr().orEmpty().mapNotNull { it.str()?.ifEmpty { null } }.once("voices") { it }.map { Choice(it, names?.get(it).str() ?: it) }
    LaunchedEffect(settings.provider) { if (settings.provider == "system") preview.loadVoices() }
    ValueRow(title, listed.find { it.value == settings.voice }?.title ?: settings.voice.ifEmpty { standard }, Modifier.spot(Spot.AloudVoice)) {
        navigator.sheet { close ->
            if (listed.isEmpty() && settings.provider != "system") TypedVoice(title, settings.voice) { onChange(settings.copy(voice = it)); close() }
            else SearchPicker(title, listOf(Choice("", standard)) + listed, settings.voice) { onChange(settings.copy(voice = it)); close() }
        }
    }
}

/** Some providers take any voice name but publish no list of them. */
@Composable
private fun TypedVoice(title: String, voice: String, onSave: (String) -> Unit) = SettingSheet(title) {
    var text by remember { mutableStateOf(voice) }
    dev.mako.vita.code.ui.TextBox(text, { text = it.take(160) }, title, Modifier.padding(horizontal = 12.dp))
    dev.mako.vita.code.ui.Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp)) { onSave(text.trim()) }
}

@Composable
private fun ModelInstall(machine: Machine, id: String, name: String, install: JsonObject, onChanged: () -> Unit) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var asked by remember(id) { mutableStateOf(false) }
    var problem by remember(id) { mutableStateOf<String?>(null) }
    val state = install["state"].str()
    val size = (install["size"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
    val share = if (size > 0) ((install["downloaded"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) / size else 0.0
    val writes = machine.ready && machine.may(Scope.SettingsWrite)
    val running = asked || state == "downloading" || state == "verifying"
    fun run(action: String) {
        problem = null
        if (action == "download") asked = true
        graph.scope.launch {
            val done = attempt { machine.connection.postSlowly("/api/voice/synthesis/local/models/$action", change("modelId", JsonPrimitive(id))) }
            work.launch {
                done.onFailure { problem = it.speechMessage(resources.getString(R.string.settings_model_failed)) }
                if (action == "download") asked = false
                onChanged()
            }
        }
        if (action == "download") work.launch { delay(500); onChanged() }
    }
    when {
        running -> Column {
            ValueRow(name, if (state == "verifying") stringResource(R.string.settings_verifying) else stringResource(R.string.settings_model_cancel, percent(share)), enabled = writes) { run("cancel") }
            DownloadLine(if (state == "verifying") 1f else share.toFloat())
        }
        state == "installed" -> AskRow(
            stringResource(R.string.settings_method_remove, name), stringResource(R.string.settings_machine_remove_title, name), stringResource(R.string.settings_machine_remove_action),
            value = stringResource(R.string.settings_model_installed), detail = stringResource(R.string.settings_model_remove_detail, machine.label), enabled = writes,
        ) { run("remove") }
        else -> ValueRow(stringResource(R.string.settings_model_get, name), Formatter.formatShortFileSize(context, size.toLong()), enabled = writes) { run("download") }
    }
    Problem(problem)
}

/** Says one sentence with the chosen voice. It ends when the page closes. */
private class SpeechPreview(private val context: Context, private val scope: CoroutineScope) {
    var playing by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var voices by mutableStateOf<List<Choice<String>>>(emptyList())
        private set
    private var engine: TextToSpeech? = null
    private var player: MediaPlayer? = null
    private var job: Job? = null

    private fun withEngine(then: (TextToSpeech) -> Unit) {
        engine?.let { return then(it) }
        var made: TextToSpeech? = null
        made = TextToSpeech(context) { status ->
            scope.launch {
                val ready = made
                if (status == TextToSpeech.SUCCESS && ready != null) {
                    engine = ready
                    then(ready)
                } else fail()
            }
        }
    }

    fun loadVoices() = withEngine { tts ->
        voices = runCatching { tts.voices }.getOrNull().orEmpty().sortedWith(compareBy({ it.locale.displayName }, { it.name })).map { Choice(it.name, it.name, it.locale.displayName) }
    }

    private fun fail(message: String? = null) {
        playing = false
        problem = message ?: context.getString(R.string.settings_preview_failed)
    }

    fun play(settings: ReadAloudSettings, model: String, machine: Machine?, speedMade: Boolean) {
        stop()
        problem = null
        playing = true
        val text = context.getString(R.string.settings_preview_text)
        if (settings.provider == "system") {
            withEngine { tts ->
                tts.setSpeechRate(settings.speed)
                (runCatching { tts.voices }.getOrNull()?.find { it.name == settings.voice } ?: runCatching { tts.defaultVoice }.getOrNull())?.let { tts.voice = it }
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) { scope.launch { playing = false } }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) { scope.launch { fail() } }
                })
                if (playing && tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview") != TextToSpeech.SUCCESS) fail()
            }
            return
        }
        val connection = machine?.connection ?: return fail()
        job = scope.launch {
            attempt {
                val token = connection.postSlowly("/api/voice/synthesis/${settings.provider}/stream", buildJsonObject {
                    put("text", text)
                    put("model", model)
                    put("voice", settings.voice)
                    put("speed", settings.speed)
                    put("language", settings.language)
                }).obj()?.get("token").str() ?: throw java.io.IOException()
                connection.request { api, _ -> api.url("/api/voice/synthesis/audio").newBuilder().addQueryParameter("token", token).build().toString() }
            }.onSuccess { url ->
                player = MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    setOnCompletionListener { playing = false }
                    setOnErrorListener { _, _, _ -> fail(); true }
                    setOnPreparedListener {
                        if (!speedMade) runCatching { it.playbackParams = it.playbackParams.setSpeed(settings.speed) }
                        it.start()
                    }
                    runCatching { setDataSource(url); prepareAsync() }.onFailure { fail() }
                }
            }.onFailure { fail(it.speechMessage(context.getString(R.string.settings_preview_failed))) }
        }
    }

    fun stop() {
        job?.cancel()
        engine?.stop()
        player?.release()
        player = null
        playing = false
    }

    fun close() {
        stop()
        engine?.shutdown()
        engine = null
    }
}

package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.MicrophoneEntry
import dev.mako.vita.code.data.MicrophoneKind
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.str
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val FirstRouterModel = "openai/whisper-large-v3-turbo"
private val DictationCompanies = listOf("openai", "xai", "openrouter", "elevenlabs")

/** The order to show: what was saved, with every kind of microphone in it exactly once. */
internal fun microphoneOrder(saved: List<MicrophoneEntry>): List<MicrophoneEntry> {
    val natural = MicrophoneKind.entries
    val order = saved.map { if (it.kind == MicrophoneKind.BuiltIn) MicrophoneEntry(it.kind) else it }.distinctBy { it.key }.toMutableList()
    for (kind in natural) {
        if (order.any { it.uid == null && it.kind == kind }) continue
        // Unnamed devices come after the named ones of their kind.
        val after = order.indexOfLast { it.kind == kind }
        val before = order.indexOfFirst { it.uid == null && natural.indexOf(it.kind) > natural.indexOf(kind) }
        order.add(if (after >= 0) after + 1 else if (before >= 0) before else order.size, MicrophoneEntry(kind))
    }
    return order
}

@Composable
fun VoicePage(onBack: (() -> Unit)?) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val destination by graph.voice.destination.collectAsStateWithLifecycle()
    val saved by graph.prefs.state(DevicePrefs.microphones)
    fun choose(next: VoiceDestination?) = graph.scope.launch(Dispatchers.IO) { graph.voice.choose(next) }
    val machine = state.machines.find { it.id == destination?.environmentId }
    // Read here for the page and the list together. The list stays open while the connection is away for a moment.
    val models = machine?.let { rememberModels(it) }
    val latest by rememberUpdatedState(models)
    SettingPage(stringResource(R.string.settings_dictation), onBack) {
        section("dictation") {
            Setting(Spot.Dictation)
            MicrophoneAccess()
            Setting(Spot.RawAudio)
        }
        section("where", resources.getString(R.string.settings_transcribe_on)) {
            val context = LocalContext.current
            val able = remember { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }
            Box(Modifier.spot(Spot.Transcribe)) {
                ChoiceRow(
                    stringResource(R.string.settings_voice_by_android), destination == null,
                    if (able) "${stringResource(R.string.settings_voice_phone)}\n${stringResource(R.string.settings_voice_offline)}" else stringResource(R.string.settings_voice_phone_unable), enabled = able,
                ) { choose(null) }
            }
            state.machines.forEach { machine -> VoiceMachine(machine, destination?.takeIf { it.environmentId == machine.id }) { choose(VoiceDestination(machine.id)) } }
            destination?.takeIf { chosen -> state.machines.isNotEmpty() && state.machines.none { it.id == chosen.environmentId } }?.let {
                ChoiceRow(stringResource(R.string.settings_voice_gone), true, stringResource(R.string.settings_voice_gone_detail), enabled = false) {}
            }
        }
        val chosen = destination
        if (machine != null && models != null && chosen != null && machine.ready) section("method", resources.getString(R.string.settings_for_everyone, machine.label)) {
            LocalSpeech(machine, models, chosen.provider == null, { models.reload(); navigator.sheet { latest?.let { ModelSheet(machine, it) } } }) { choose(VoiceDestination(machine.id)) }
            if (machine.config.can("cloudVoiceTranscription") || chosen.provider != null) {
                LinkRow(stringResource(R.string.settings_cloud_provider), chosen.provider?.let(::speechCompany) ?: stringResource(R.string.settings_off), if (chosen.provider == "openrouter") chosen.model ?: FirstRouterModel else null) {
                    navigator.sheet { close -> CloudSheet(machine, chosen, { choose(it) }, close) }
                }
            }
        }
        section("test", resources.getString(R.string.settings_voice_test)) { VoiceTestRows(destination, machine) }
        section("microphones", resources.getString(R.string.settings_microphones), resources.getString(R.string.settings_microphones_note)) {
            val order = microphoneOrder(saved)
            // "Other" means something only beside one that has a name.
            fun title(entry: MicrophoneEntry) = if (entry.kind != MicrophoneKind.BuiltIn && order.none { it.uid != null && it.kind == entry.kind }) entry.headset else entry.title
            Box(Modifier.spot(Spot.Microphones)) {
                ReorderColumn(order, { it.key }, { it.name ?: resources.getString(title(it)) }, { graph.prefs[DevicePrefs.microphones] = it }) { entry, handle ->
                    ValueRow(
                        entry.name ?: stringResource(title(entry)), if (entry.uid != null) stringResource(entry.kindName) else null,
                        trailing = {
                            Row {
                                if (entry.uid != null) IconButton(Icons.Close, stringResource(R.string.settings_microphone_forget, entry.name.orEmpty()), Modifier.slim(), tint = Vita.colors.muted) { graph.prefs[DevicePrefs.microphones] = order.filter { it.key != entry.key } }
                                handle()
                            }
                        },
                    )
                }
            }
        }
    }
}

private val MicrophoneEntry.title: Int
    get() = when (kind) { MicrophoneKind.Wired -> R.string.settings_mic_other_wired; MicrophoneKind.Bluetooth -> R.string.settings_mic_other_bluetooth; MicrophoneKind.BuiltIn -> R.string.settings_mic_built_in }
private val MicrophoneEntry.headset: Int
    get() = if (kind == MicrophoneKind.Wired) R.string.settings_mic_headset_wired else R.string.settings_mic_headset_bluetooth
private val MicrophoneEntry.kindName: Int
    get() = when (kind) { MicrophoneKind.Wired -> R.string.settings_mic_wired; MicrophoneKind.Bluetooth -> R.string.settings_mic_bluetooth; MicrophoneKind.BuiltIn -> R.string.settings_mic_built_in }

@Composable
private fun MicrophoneAccess() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun granted() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    var has by remember { mutableStateOf(granted()) }
    var blocked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        has = yes
        blocked = !yes && activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { has = granted() }
    Reveal(!has) {
        LinkRow(stringResource(if (blocked) R.string.settings_microphone_settings else R.string.settings_microphone_allow), detail = stringResource(R.string.settings_microphone_why)) {
            if (blocked) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) else ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable
private fun VoiceMachine(machine: Machine, /** Set while recordings go here. */ destination: VoiceDestination?, onChoose: () -> Unit) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val graph = LocalGraph.current
    val chosen = destination != null
    val status by produceState<Result<JsonObject?>?>(null, machine.id, machine.ready) { value = if (machine.ready) attempt { machine.connection.get("/api/voice/status").obj() } else null }
    val local = status?.getOrNull()?.get("supported").bool() == true
    val cloud = machine.config.can("cloudVoiceTranscription")
    val line = when {
        !machine.ready -> stringResource(R.string.settings_link_offline)
        status == null -> stringResource(R.string.settings_checking)
        !local && !cloud -> status?.getOrNull()?.get("reason").str() ?: stringResource(R.string.settings_voice_none)
        else -> machine.connection.baseUrl.bareAddress()
    }
    // Who gets the sound, and whether it works without a network, stands with the choice itself.
    val place = destination?.let { voicePlace(it, machine.label, resources) }
    ChoiceRow(machine.label, chosen, listOfNotNull(line, place).joinToString("\n"), enabled = machine.ready && (local || cloud)) {
        if (chosen) return@ChoiceRow
        if (!local) navigator.sheet { close -> CloudSheet(machine, null, { next -> graph.scope.launch(Dispatchers.IO) { graph.voice.choose(next) } }, close) }
        else navigator.confirm(resources.getString(R.string.settings_voice_send_title, machine.label), resources.getString(R.string.settings_voice_send, machine.connection.baseUrl.bareAddress()), resources.getString(R.string.settings_voice_send_action), danger = false) { onChoose() }
    }
}

private class SpeechModel(val json: JsonObject) {
    val id = json["id"].str().orEmpty()
    val name = json["name"].str() ?: id
    val size = json["size"].long() ?: (json["size"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0
    val state = json["state"].str()
    val active = json["active"].bool() == true
    val recommended = json["recommended"].bool() == true
    val languages = json["languages"].arr().orEmpty().mapNotNull { it.str() }
    val running: Boolean get() = state == "downloading" || state == "verifying"
    val share: Float get() = if (size > 0) ((json["downloaded"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat() / size else 0f

    /** The tested language closest to the phone's own, with its grade and error rate. */
    fun grade(language: String): Triple<String, String, Double>? {
        val tested = json["benchmark"].obj()?.get("accuracy").obj() ?: return null
        val code = if (language in tested) language else languages.firstOrNull { it in tested } ?: return null
        val score = tested[code].obj() ?: return null
        return Triple(code, score["grade"].str().orEmpty(), (score["errorPercent"] as? JsonPrimitive)?.doubleOrNull ?: return null)
    }

    val seconds: Double?
        get() = json["benchmark"].obj()?.get("secondsPer30s").let { (it as? JsonPrimitive)?.doubleOrNull ?: (it.obj()?.get("accelerated") as? JsonPrimitive)?.doubleOrNull }
}

private class Models(val list: List<SpeechModel>?, val failed: Boolean, val busy: String?, val problem: String?, val run: (String, SpeechModel) -> Unit, val reload: () -> Unit) {
    val downloading: SpeechModel? get() = list?.find { it.running || it.id == busy }
}

@Composable
private fun rememberModels(machine: Machine): Models {
    val work = rememberCoroutineScope()
    val resources = LocalResources.current
    val graph = LocalGraph.current
    var reads by remember { mutableIntStateOf(0) }
    var answer by remember(machine.id) { mutableStateOf<Result<List<SpeechModel>>?>(null) }
    var busy by remember(machine.id) { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val running = busy != null || answer?.getOrNull()?.any { it.running } == true
    LaunchedEffect(machine.id, machine.ready, reads, running) {
        if (!machine.ready) return@LaunchedEffect
        do {
            val read = attempt { machine.connection.get("/api/voice/models", mapOf("benchmarks" to "1")).obj()?.get("models").arr().orEmpty().mapNotNull { it.obj()?.let(::SpeechModel) }.once("speech models") { it.id } }
            if (read.isSuccess || answer == null) answer = read
            delay(1_000)
        } while (running)
    }
    return Models(answer?.getOrNull(), answer?.isFailure == true, busy, problem, { action, model ->
        problem = null
        if (action == "download") busy = model.id
        // The download goes on when this page is closed.
        graph.scope.launch {
            val done = attempt { machine.connection.postSlowly("/api/voice/models/$action", change("modelId", JsonPrimitive(model.id))) }
            work.launch {
                done.onFailure { problem = it.speechMessage(resources.getString(R.string.settings_model_failed)) }
                if (action == "download") busy = null
                reads++
            }
        }
    }) { if (answer?.isFailure == true) answer = null; reads++ }
}

@Composable
private fun LocalSpeech(machine: Machine, models: Models, chosen: Boolean, onList: () -> Unit, onChoose: () -> Unit) {
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember(machine.id) { mutableStateOf<JsonObject?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(machine.id, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                attempt { machine.connection.get("/api/voice/status").obj() }.onSuccess { status = it }
                delay(1_000)
            }
        }
    }
    if (status?.get("supported").bool() == false) {
        ValueRow(stringResource(R.string.settings_model_local), status?.get("reason").str() ?: stringResource(R.string.settings_voice_none), enabled = false)
        return
    }
    val pending = models.downloading
    val active = models.list?.find { it.active && it.state == "installed" }?.name ?: status?.takeIf { it["state"].str() != "missing-model" }?.get("model").str()
    val writes = machine.may(Scope.SettingsWrite)
    val language = Locale.getDefault().language
    val advised = models.list?.filter { it.state == "downloadable" }?.let { some -> some.find { it.recommended && language in it.languages } ?: some.find { language in it.languages } ?: some.find { it.recommended } }
    LinkRow(
        active ?: stringResource(R.string.settings_model_local),
        detail = when {
            pending != null -> if (pending.state == "verifying") stringResource(R.string.settings_model_checking, pending.name) else stringResource(R.string.settings_model_loading, pending.name, percent(pending.share.toDouble()))
            active != null -> stringResource(if (chosen) R.string.settings_model_ready else R.string.settings_model_there)
            status == null -> stringResource(R.string.settings_checking)
            else -> stringResource(if (writes) R.string.settings_model_missing else R.string.settings_model_missing_ask)
        },
    ) {
        if (!chosen) onChoose()
        if (chosen || active == null) onList()
    }
    if (chosen && active == null && pending == null && advised != null && writes) {
        ValueRow(stringResource(R.string.settings_model_get, advised.name), Formatter.formatShortFileSize(LocalContext.current, advised.size)) { models.run("download", advised) }
    }
    val loaded = status?.get("modelLoadState").str()
    if (chosen && loaded != null && writes) {
        ValueRow(
            stringResource(R.string.settings_model_unload), stringResource(when (loaded) { "busy" -> R.string.settings_model_busy; "unloaded" -> R.string.settings_model_unloaded; else -> R.string.settings_model_unload_detail }),
            enabled = loaded == "loaded" && pending == null,
        ) { problem = null; work.launch { attempt { machine.connection.post("/api/voice/models/unload", JsonObject(emptyMap())) }.onFailure { problem = it.speechMessage(resources.getString(R.string.settings_model_failed)) } } }
    }
    Problem(problem ?: models.problem)
}

@Composable
private fun ModelSheet(machine: Machine, models: Models) = SettingSheet(stringResource(R.string.settings_models)) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val context = LocalContext.current
    val writes = machine.may(Scope.SettingsWrite)
    val language = Locale.getDefault().language
    var query by remember { mutableStateOf("") }
    val all = models.list
    when {
        all == null && models.failed -> ValueRow(stringResource(R.string.settings_models_unread), onClick = models.reload)
        all == null -> LoadingRows(4)
        all.isEmpty() -> ValueRow(stringResource(R.string.settings_models_none))
        else -> {
            TextBox(query, { query = it }, stringResource(R.string.settings_models_find), Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), leading = Icons.Search)
            val found = all.filter { model -> has(query, model.name) || model.languages.any { it.equals(query.trim(), true) || has(query, Locale.forLanguageTag(it).displayLanguage) } }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                if (!writes) item { Note(stringResource(R.string.settings_read_only)) }
                if (found.isEmpty()) item { ValueRow(stringResource(R.string.settings_no_results)) }
                items(found.size, key = { found[it].id }) { index ->
                    val model = found[index]
                    val running = model.running || model.id == models.busy
                    val grade = model.grade(language)
                    val facts = listOfNotNull(
                        grade?.let { (code, letter, error) -> stringResource(R.string.settings_model_grade, Locale.forLanguageTag(code).displayLanguage, letter, percent(error / 100, 1)) },
                        model.seconds?.let { stringResource(R.string.settings_model_speed, number(it)) },
                        if (model.languages.size > 1) resources.getQuantityString(R.plurals.settings_model_languages, model.languages.size, model.languages.size) else null,
                        Formatter.formatShortFileSize(context, model.size),
                    ).joinToString("  ·  ")
                    val line = when {
                        model.state == "verifying" -> stringResource(R.string.settings_verifying)
                        running -> stringResource(R.string.settings_model_cancel, percent(model.share.toDouble()))
                        else -> listOfNotNull(model.json["description"].str()?.ifEmpty { null }, facts).joinToString("\n")
                    }
                    Column {
                        ChoiceRow(model.name, model.active && model.state == "installed", line, enabled = writes && (running || models.downloading == null)) {
                            when {
                                running -> models.run("cancel", model)
                                model.state == "installed" -> if (!model.active) models.run("select", model)
                                else -> navigator.confirm(
                                    resources.getString(R.string.settings_model_get, model.name), resources.getString(R.string.settings_model_get_detail, machine.label, Formatter.formatShortFileSize(context, model.size)),
                                    resources.getString(R.string.settings_download), danger = false,
                                ) { models.run("download", model) }
                            }
                        }
                        if (running) DownloadLine(if (model.state == "verifying") 1f else model.share)
                    }
                }
            }
        }
    }
    Problem(models.problem)
}

@Composable
internal fun DownloadLine(share: Float) {
    val track = Vita.colors.line
    val ink = Vita.colors.ink
    Spacer(
        Modifier.fillMaxWidth().padding(horizontal = RowEdge, vertical = 4.dp).height(4.dp).drawBehind {
            drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
            drawRoundRect(ink, size = Size(size.width * share.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(size.height / 2))
        },
    )
}

/** Hands recordings to a company through the computer's own key, once the user has read who gets them. */
@Composable
private fun CloudSheet(machine: Machine, now: VoiceDestination?, onChoose: (VoiceDestination) -> Unit, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    var reads by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(now?.provider) }
    var chosen by remember { mutableStateOf(now) }
    val keys = rememberSpeechKeys(machine, reads)
    SettingSheet(stringResource(R.string.settings_cloud_provider)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_cloud_detail, machine.label), Vita.type.small, Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp), color = Vita.colors.muted)
            Rows { DictationCompanies.forEach { provider ->
                val known = keys == null || provider in keys
                val saved = keys?.get(provider).bool() == true
                val company = speechCompany(provider)
                fun use() = navigator.confirm(resources.getString(R.string.settings_cloud_use_title, company), resources.getString(R.string.settings_cloud_use, machine.label, company), resources.getString(R.string.settings_cloud_use_action), danger = false) {
                    val next = VoiceDestination(machine.id, provider, if (provider == "openrouter") FirstRouterModel else null)
                    chosen = next
                    onChoose(next)
                }
                ChoiceRow(
                    company, chosen?.provider == provider,
                    stringResource(if (keys == null) R.string.settings_checking else if (!known) R.string.settings_cloud_old else if (saved) R.string.settings_key_there else R.string.settings_key_missing), enabled = known && keys != null,
                ) { if (saved && chosen?.provider != provider) use() else editing = if (editing == provider) null else provider }
                Reveal(editing == provider && keys != null && known) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(stringResource(R.string.settings_for_everyone, machine.label), Vita.type.small, Modifier.padding(horizontal = 8.dp).padding(bottom = 10.dp), color = Vita.colors.muted)
                        SpeechKeyForm(machine, provider, saved) { reads++ }
                        if (provider == "openrouter" && chosen?.provider == provider) RouterModel(machine, chosen?.model ?: FirstRouterModel) { model ->
                            // Another model at the same company needs no new consent.
                            val next = chosen!!.copy(model = model)
                            chosen = next
                            onChoose(next)
                        }
                    }
                }
            } }
        }
        dev.mako.vita.code.ui.Button(stringResource(R.string.settings_done), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp), onClick = close)
    }
}

@Composable
private fun RouterModel(machine: Machine, chosen: String, onPick: (String) -> Unit) {
    val navigator = LocalNavigator.current
    val title = stringResource(R.string.settings_model)
    var reads by remember { mutableIntStateOf(0) }
    val answer by produceState<Result<List<Choice<String>>>?>(null, machine.id, reads) {
        value = null
        value = attempt { machine.connection.get("/api/voice/cloud/openrouter/models").obj()?.get("models").arr().orEmpty().mapNotNull { it.obj() }.map { Choice(it["id"].str().orEmpty(), it["name"].str().orEmpty(), it["id"].str()) } }
    }
    val models = answer?.getOrNull()
    if (answer?.isFailure == true) {
        ValueRow(stringResource(R.string.settings_models_unread)) { reads++ }
        return
    }
    LinkRow(title, models?.find { it.value == chosen }?.title ?: chosen, enabled = models != null) { navigator.sheet { close -> SearchPicker(title, models.orEmpty(), chosen) { onPick(it); close() } } }
    if (models != null && models.none { it.value == chosen }) Problem(stringResource(R.string.settings_model_unlisted, chosen))
}

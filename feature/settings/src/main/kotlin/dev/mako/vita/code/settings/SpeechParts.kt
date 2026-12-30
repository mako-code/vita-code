package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.ui.kit.ValueRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.secretStores
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Companies that turn speech into text or text into speech, by the names servers use. */
fun speechCompany(provider: String): String = when (provider) {
    "openai" -> "OpenAI"
    "xai" -> "xAI"
    "openrouter" -> "OpenRouter"
    "elevenlabs" -> "ElevenLabs"
    else -> provider
}

/** Downloads can take many minutes, and the answer comes at the end. */
internal suspend fun EnvironmentConnection.postSlowly(path: String, body: JsonObject): JsonElement =
    post(path, body.toString().toRequestBody("application/json".toMediaType()), timeoutMs = 60 * 60_000L)

/** What went wrong, or [fallback] when the computer gave no reason. */
internal fun Throwable.speechMessage(fallback: String): String = (this as? HttpStatusException)?.takeIf { it.saysWhy }?.message ?: fallback

/** Which companies have a key on the computer. Null until known. */
@Composable
internal fun rememberSpeechKeys(machine: Machine?, reads: Int): JsonObject? {
    var keys by remember(machine?.id) { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(machine?.id, machine?.ready, reads) { if (machine?.ready == true) attempt { machine.connection.get("/api/voice/cloud/keys").obj() }.onSuccess { keys = it } }
    return keys
}

/**
 * Saves, replaces or removes a company's key on a computer. The key can also be a reference to a
 * password manager set up there. It is never shown again.
 */
@Composable
internal fun SpeechKeyForm(machine: Machine, provider: String, saved: Boolean, onChanged: () -> Unit) {
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    val company = speechCompany(provider)
    val host = machine.connection
    val stores = if (machine.may(Scope.ProvidersManage)) machine.config.secretStores(machine.id) else emptyList()
    var store by remember(host, provider) { mutableStateOf<SecretStore?>(null) }
    val selected = store
    var typed by remember(host, provider, selected) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // While the connection is away the form stays, or a sign-in in the browser would have nothing to come back to.
    if (!machine.may(Scope.SettingsWrite)) {
        if (!saved) Text(stringResource(R.string.settings_key_ask), Vita.type.small, Modifier.padding(horizontal = 8.dp), color = Vita.colors.muted)
        return
    }
    fun save(key: JsonElement) {
        busy = true
        problem = null
        work.launch {
            attempt {
                host.request { api, credential ->
                    val granted = host.scopes.value.orEmpty()
                    check(host.saved.label == machine.label && Scope.SettingsWrite.wire in granted)
                    if (key !== JsonNull && selected != null) {
                        check(Scope.ProvidersManage.wire in granted && selected in host.config.value.secretStores(host.id))
                    }
                    api.post("/api/voice/cloud/$provider/key", credential, change("key", key))
                }
            }.onSuccess { typed = ""; onChanged() }.onFailure {
                val failed = resources.getString(R.string.settings_key_failed)
                problem = if (selected == null) it.speechMessage(failed) else failed
            }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (provider == "openrouter") OpenRouterSignIn(machine, onChanged)
        KeySource(stores, selected, !busy) {
            problem = null
            store = it
        }
        val label = stringResource(if (selected != null) R.string.settings_key_reference else if (saved) R.string.settings_key_replace else R.string.settings_key, company)
        if (selected == null) SecretBox(typed, label, true) { if (!busy) { typed = it; problem = null } }
        else {
            TextBox(typed, { if (!busy) { typed = it; problem = null } }, label)
            if (selected in stores) {
                if (typed.isNotBlank() && !selected.accepts(typed)) Problem(stringResource(R.string.settings_key_path))
                CheckReference(machine, selected, typed, !busy && machine.ready)
            }
        }
        val valid = if (selected == null) typed.isNotBlank() else selected in stores && selected.accepts(typed)
        Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth(), enabled = !busy && machine.ready && valid) {
            // A key is one run of plain characters. A link or a sentence was pasted by mistake.
            if (selected == null && !Regex("^(?![A-Za-z][A-Za-z\\d+.-]*://)[!-~]{1,4096}$").matches(typed.trim())) problem = resources.getString(R.string.settings_key_invalid)
            else if (selected == null) save(JsonPrimitive(typed.trim()))
            else if (selected.accepts(typed)) save(selected.reference(typed))
        }
        if (saved) AskRow(
            stringResource(R.string.settings_key_remove), stringResource(R.string.settings_key_remove_title, company), stringResource(R.string.settings_machine_remove_action),
            detail = stringResource(R.string.settings_key_remove_detail, machine.label), enabled = !busy && machine.ready,
        ) { save(JsonNull) }
        Problem(problem)
    }
}

/** OpenRouter can make a key for the computer itself. It returns there, or shows a code to bring back. */
@Composable
private fun OpenRouterSignIn(machine: Machine, onSignedIn: () -> Unit) {
    val links = LocalUriHandler.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<String?>(null) }
    var pasting by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val state = waiting ?: return@LifecycleEventEffect
        if (pasting) return@LifecycleEventEffect
        work.launch {
            when (attempt { machine.connection.post("/api/voice/cloud/openrouter/sign-in/status", change("state", JsonPrimitive(state))).obj()?.get("status").str() }.getOrNull()) {
                null, "pending" -> Unit
                "signed-in" -> { waiting = null; onSignedIn() }
                "rejected" -> { waiting = null; problem = resources.getString(R.string.settings_router_rejected) }
                "unavailable" -> { waiting = null; problem = resources.getString(R.string.settings_router_unreachable) }
                else -> { waiting = null; problem = resources.getString(R.string.settings_router_expired) }
            }
        }
    }
    val state = waiting
    if (state != null && pasting) {
        TextBox(code, { code = it }, stringResource(R.string.settings_router_code))
        Button(stringResource(R.string.settings_continue_step), Modifier.fillMaxWidth(), enabled = !busy && machine.ready && code.isNotBlank()) {
            busy = true
            problem = null
            work.launch {
                attempt { machine.connection.post("/api/voice/cloud/openrouter/sign-in/code", buildJsonObject { put("state", state); put("code", code.trim()) }) }
                    .onSuccess { waiting = null; code = ""; onSignedIn() }.onFailure { problem = it.speechMessage(resources.getString(R.string.settings_router_rejected)) }
                busy = false
            }
        }
    } else {
        Button(stringResource(if (state != null) R.string.settings_router_again else R.string.settings_router_sign_in), Modifier.fillMaxWidth(), Tone.Quiet, !busy && machine.ready) {
            busy = true
            problem = null
            work.launch {
                // OpenRouter only sends people back to a secure address. Otherwise it shows a code.
                val base = machine.connection.baseUrl.trimEnd('/')
                val back = "$base/api/voice/cloud/openrouter/callback".takeIf { base.startsWith("https://") || base.startsWith("http://localhost:") }
                attempt { machine.connection.post("/api/voice/cloud/openrouter/sign-in", change("callbackUrl", back?.let(::JsonPrimitive) ?: JsonNull)).obj() }.onSuccess { started ->
                    val page = started?.get("authorizationUrl").str()?.takeIf { it.startsWith("https://") }
                    if (page == null || runCatching { links.openUri(page) }.isFailure) problem = resources.getString(R.string.settings_router_unreachable)
                    else {
                        waiting = started?.get("state").str()
                        pasting = back == null
                    }
                }.onFailure { problem = resources.getString(R.string.settings_router_unreachable) }
                busy = false
            }
        }
    }
    Problem(problem)
}

/** A long list to pick one from, with a search field. [note] stands below it. */
@Composable
internal fun SearchPicker(title: String, choices: List<Choice<String>>, chosen: String?, note: String? = null, onPick: (String) -> Unit) = SettingSheet(title) {
    var query by remember { mutableStateOf("") }
    val unique = remember(choices) { choices.once("picker choices") { it.value } }
    if (unique.size > 11) TextBox(query, { query = it }, stringResource(R.string.settings_find), Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), leading = Icons.Search)
    val found = remember(query, unique) { unique.filter { has(query, "${it.title} ${it.value} ${it.detail.orEmpty()}") } }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false)) {
        items(found.size, key = { found[it].value }) { index -> ChoiceRow(found[index].title, found[index].value == chosen, found[index].detail) { onPick(found[index].value) } }
        if (found.isEmpty()) item { ValueRow(stringResource(R.string.settings_no_results)) }
        if (note != null && query.isBlank()) item(key = "note") { Note(note) }
    }
}

package dev.mako.vita.code.thread

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** When this phone signed a tool in, by the machine's clock. A notice from after that asks again. */
private val signedInAt = mutableStateMapOf<String, Long>()

private fun ThreadHost.signInKey(server: String) = "$environmentId/$threadId/$server"

enum class McpNoticeState { SignIn, SignedIn, TurnedOff, Plain }

private fun JsonObject.names(key: String): List<String> = this[key].arr().orEmpty().mapNotNull { it.str() }

/** Tools the machine hands to every agent have a switch of their own in its settings. */
internal fun isMachineServer(settings: JsonObject, server: String): Boolean = settings["mcpServers"].obj()?.containsKey(server) == true ||
    settings["projectSettingsOverrides"].obj()?.values.orEmpty().any { it.obj()?.get("mcpServers").obj()?.get(server).obj()?.get("transport") != null }

internal fun isServerOff(settings: JsonObject, server: String): Boolean = server in settings.names("disabledAgentMcpServers") && !isMachineServer(settings, server)

/** Where a notice about a tool that needs a sign-in stands now. */
@Composable
fun rememberMcpNotice(host: ThreadHost, item: TurnItem): McpNoticeState {
    val config by host.connection.config.collectAsStateWithLifecycle()
    val scopes by host.connection.scopes.collectAsStateWithLifecycle()
    val server = item.mcpSignIn?.server ?: return McpNoticeState.Plain
    val signedIn = (signedInAt[host.signInKey(server)] ?: Long.MIN_VALUE) >= item.updatedAt
    return remember(config, scopes, signedIn, item) {
        when {
            signedIn -> McpNoticeState.SignedIn
            isServerOff(config.settings(), server) -> McpNoticeState.TurnedOff
            item.providerThreadId != null && host.may(Scope.ProvidersManage) -> McpNoticeState.SignIn
            else -> McpNoticeState.Plain
        }
    }
}

/** The notice as a row of the conversation. */
@Composable
fun McpNotice(host: ThreadHost, item: TurnItem, modifier: Modifier = Modifier) {
    val state = rememberMcpNotice(host, item)
    val server = item.mcpSignIn?.server.orEmpty()
    val opens = state == McpNoticeState.SignIn
    Row(
        modifier.fillMaxWidth().then(if (opens) Modifier.touchRow(label = say(R.string.thread_sign_in_to, server), inset = 12.dp) { host.openMcpSignIn(server) } else Modifier)
            .heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(item.message ?: say(R.string.thread_needs_you_to_sign_in, server), Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 3)
        when (state) {
            McpNoticeState.SignIn -> Text(say(R.string.thread_sign_in), Vita.type.label)
            McpNoticeState.SignedIn -> Text(say(R.string.thread_signed_in), Vita.type.small, color = Vita.colors.faint)
            McpNoticeState.TurnedOff -> Text(say(R.string.thread_turned_off), Vita.type.small, color = Vita.colors.faint)
            McpNoticeState.Plain -> Unit
        }
    }
}

private suspend fun EnvironmentConnection.changeSettings(patch: Pair<String, JsonElement>): JsonElement =
    call("server.updateSettings", buildJsonObject { put("patch", JsonObject(mapOf(patch))) })

/** Signs an agent's tool in: approve in the browser, then bring back the address it ended on. */
fun ThreadHost.openMcpSignIn(server: String) {
    val conversation = (states.value.items.asSequence() + states.value.rows.asSequence().map { it.item }).filter { it.mcpSignIn?.server == server && it.providerThreadId != null }.maxByOrNull { it.updatedAt }?.providerThreadId
        ?: return navigator.toast(say(R.string.thread_the_agent_that_asked_for_is, server))
    navigator.sheet { close -> SignInSheet(this, server, conversation, close) }
}

@Composable
private fun SignInSheet(host: ThreadHost, server: String, providerThreadId: String, close: () -> Unit) {
    val view = LocalView.current
    val work = rememberCoroutineScope()
    val config by host.connection.config.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf<String?>(null) }
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // This belongs to the sheet, so an answer that comes after it closed opens nothing.
    fun attempt(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        work.launch {
            try {
                block()
            } catch (_: IOException) {
                problem = say(R.string.thread_isnt_connected, host.machine)
            } catch (error: RpcException) {
                problem = error.error.obj()?.get("detail").str() ?: error.message ?: say(R.string.thread_the_sign_in_couldnt_continue_try)
            } finally {
                busy = false
            }
        }
    }
    fun done(at: String?) {
        signedInAt[host.signInKey(server)] = at?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
        Haptics.commit(view)
        close()
    }
    fun about(more: Map<String, String> = emptyMap()) = buildJsonObject {
        put("threadId", host.threadId)
        put("providerThreadId", providerThreadId)
        put("server", server)
        more.forEach { (key, value) -> put(key, value) }
    }
    fun open() = attempt {
        val known = page
        val url = known ?: run {
            val answer = host.connection.call("provider.mcpSignIn.start", about()).obj()
            answer?.get("authorizationUrl").str() ?: return@attempt done(answer?.get("signedInAt").str())
        }
        page = url
        val uri = url.toUri()
        try {
            if (uri.scheme != "https" && uri.scheme != "http") throw ActivityNotFoundException()
            host.graph.context.openLink(uri.toString())
        } catch (_: ActivityNotFoundException) {
            problem = say(R.string.thread_this_phone_has_no_browser_that)
        }
    }
    fun finish() = attempt { done(host.connection.call("provider.mcpSignIn.complete", about(mapOf("callbackUrl" to address.trim()))).obj()?.get("signedInAt").str()) }

    Panel(say(R.string.thread_sign_in_to, server)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Note(say(R.string.thread_approve_access_in_your_browser_it))
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val opened = page != null
                Button(if (opened) say(R.string.thread_open_sign_in_page_again) else if (busy) say(R.string.thread_opening) else say(R.string.thread_open_sign_in_page), Modifier.fillMaxWidth(), if (opened) Tone.Quiet else Tone.Primary, enabled = !busy) { open() }
                if (opened) {
                    TextBox(
                        address, { address = it }, say(R.string.thread_address_of_the_page_your_browser),
                        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    )
                    Button(if (busy) say(R.string.thread_finishing) else say(R.string.thread_finish_sign_in), Modifier.fillMaxWidth(), enabled = !busy && address.isNotBlank()) { finish() }
                }
                problem?.let { Text(it, Vita.type.small, Modifier.padding(horizontal = 12.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = Vita.colors.rose) }
                val settings = config?.settings()
                if (settings != null && host.may(Scope.SettingsWrite)) {
                    fun write(key: String) = attempt {
                        host.connection.changeSettings(key to JsonArray((settings.names(key) - server + server).map(::JsonPrimitive)))
                        close()
                    }
                    // Some agents split a setting's name at every dot, so a dotted name can't be turned off there.
                    if (!isMachineServer(settings, server) && '.' !in server) Button(say(R.string.thread_turn_off), Modifier.fillMaxWidth(), Tone.Quiet, enabled = !busy) { write("disabledAgentMcpServers") }
                    else if (server !in settings.names("dismissedMcpSignIns")) Button(say(R.string.thread_dont_ask_again), Modifier.fillMaxWidth(), Tone.Quiet, enabled = !busy) { write("dismissedMcpSignIns") }
                }
            }
        }
    }
}

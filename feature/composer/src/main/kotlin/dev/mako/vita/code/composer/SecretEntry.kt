package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.UploadRefusedException
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.SecretUse
import dev.mako.vita.protocol.secretStores
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Window-only state. A reference can never become a literal key by changing the source. */
internal class SecretEntry {
    val values = mutableStateMapOf<String, String>()
    var store by mutableStateOf<SecretStore?>(null)
        private set
    var path by mutableStateOf("")

    fun select(next: SecretStore?) {
        if (next != store) {
            clear()
            store = next
        }
    }

    fun clear() {
        values.clear()
        store = null
        path = ""
    }
}

@Composable
internal fun secretSources(connection: EnvironmentConnection, use: SecretUse, entry: SecretEntry, single: Boolean = true): List<SecretStore> {
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val config by connection.config.collectAsStateWithLifecycle()
    val descriptor by connection.descriptor.collectAsStateWithLifecycle()
    val old = use == SecretUse.Paste && descriptor?.has("pastedSecretReferences") == true
    val enabled = single && Scope.ProvidersManage.wire in scopes.orEmpty()
    val sources = remember(connection, config, use, old, enabled) {
        if (!enabled) emptyList() else config.secretStores(connection.id, use, old)
    }
    val chosen = entry.store
    if (chosen != null && chosen !in sources) LaunchedEffect(chosen) { if (entry.store == chosen) entry.clear() }
    return sources
}

@Composable
internal fun ReferenceInput(store: SecretStore, entry: SecretEntry, busy: Boolean) {
    SecretInput(entry.path, { if (!busy) entry.path = it }, stringResource(R.string.composer_reference), "op://vault/item/field", secret = false)
    if (entry.path.isNotBlank() && !store.accepts(entry.path)) {
        Text(stringResource(R.string.composer_key_path), Vita.type.small, Modifier.padding(horizontal = RequestInset.current), color = Vita.colors.rose)
    }
}

@Composable
internal fun SecretPicker(sources: List<SecretStore>, entry: SecretEntry, answering: Answering) {
    if (sources.isEmpty()) return
    val names = listOf(stringResource(R.string.composer_value)) + sources.map { it.label }
    Segments(names, sources.indexOf(entry.store) + 1, scrolls = true) { index ->
        if (answering.busy == null) {
            answering.problem = null
            entry.select(sources.getOrNull(index - 1))
        }
    }
}

/** The manager may include a path or a command-line diagnostic in its error. */
internal suspend fun EnvironmentConnection.sendSecret(
    owner: ChatAccess?, use: SecretUse, source: SecretStore?, payload: JsonObject,
): JsonElement = try {
    callSecret(owner, use, source, payload)
} catch (error: RpcException) {
    if (source == null) throw error
    throw UploadRefusedException(Language.resources.getString(R.string.composer_key_lookup_failed))
}

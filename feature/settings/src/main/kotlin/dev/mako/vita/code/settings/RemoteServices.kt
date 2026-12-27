package dev.mako.vita.code.settings

import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.secretStores
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Both kinds of service live on a computer. No request from the phone is made to a configured URL. */
internal enum class ServiceGroup(val field: String, val url: String, val secret: String, val title: Int, val add: Int) {
    Limits("usageLimitSources", "url", "managementKey", R.string.service_limits, R.string.service_add_limits),
    Writing("textGenerators", "baseUrl", "apiKey", R.string.service_writing, R.string.service_add_writing),
}

internal enum class ServiceKind(val group: ServiceGroup, val wire: String, val title: Int) {
    Quota(ServiceGroup.Limits, "http", R.string.service_http),
    Hub(ServiceGroup.Limits, "cliproxy", R.string.service_hub),
    OpenAi(ServiceGroup.Writing, "openaiCompatible", R.string.service_compatible),
    Anthropic(ServiceGroup.Writing, "anthropic", R.string.service_anthropic),
}

private const val Redacted = "••••••"
private val providerId = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
private val unsafeSlug = Regex("[^a-z0-9.-]+")
private val invalidCharacters = Regex("[\\s\\\\\\p{Cntrl}]")

private fun String.endpoint(group: ServiceGroup): HttpUrl? {
    if (isEmpty() || contains(invalidCharacters) || '#' in this ||
        !(startsWith("https://", true) || startsWith("http://", true)) || substringAfter("://").startsWith('/') ||
        '@' in substringAfter("://").substringBefore('/').substringBefore('?')
    ) return null
    if (group == ServiceGroup.Writing && (length > 2048 || '?' in this)) return null
    return toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
}

private fun String.hostLabel(): String? = toHttpUrlOrNull()?.let { url ->
    val address = if (':' in url.host) "[${url.host}]" else url.host
    if (url.port == HttpUrl.defaultPort(url.scheme)) address else "$address:${url.port}"
}

internal class RemoteService(val id: String, val kind: ServiceKind, val stored: JsonObject) {
    val group = kind.group
    val enabled: Boolean get() = stored["enabled"].bool() ?: true
    val address = stored[group.url].str().orEmpty()
    val host = address.hostLabel()
    val label = stored["label"].str().orEmpty()
    val name = label.ifBlank { host ?: id }
    val savedKey = stored[group.secret]?.takeUnless { it === JsonNull || it.str() == "" }
    /** A legacy server returning a literal must never make that literal an editable field. */
    val usableKey = savedKey?.takeIf { it.str() == Redacted || it.obj()?.get("provider").str() != null }
    override fun toString() = "RemoteService($kind)"
}

internal fun JsonObject.services(group: ServiceGroup): List<RemoteService> = get(group.field).obj().orEmpty().mapNotNull { (id, value) ->
    val row = value.obj() ?: return@mapNotNull null
    val kind = ServiceKind.entries.find { it.group == group && it.wire == row["kind"].str() } ?: return@mapNotNull null
    RemoteService(id, kind, row)
}

internal fun Machine.offers(group: ServiceGroup) = ready && may(Scope.ProvidersManage) && settings[group.field].obj() != null

internal fun Machine.canEdit(group: ServiceGroup, id: String? = null) =
    offers(group) && may(Scope.SettingsWrite) && policy?.locked?.contains(group.field) != true &&
        (id == null || policy?.locks("${group.field}.$id") != true)

internal fun Machine.reserved(group: ServiceGroup): Set<String> {
    val ids = settings[group.field].obj().orEmpty().keys
    return if (group == ServiceGroup.Limits) ids else ids + takenIds() + instanceDrivers
}

internal fun ServiceKind.newId(address: String, reserved: Set<String>): String {
    val slug = address.trim().hostLabel()?.lowercase()?.replace(unsafeSlug, "-")?.trim('-').orEmpty().ifEmpty { "source" }
    val base = (if (group == ServiceGroup.Writing) "text-" + slug.replace('.', '-') else "$wire-$slug").take(56)
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in reserved }
}

internal data class ServiceDraft(
    val kind: ServiceKind,
    val name: String = "",
    val address: String = "",
    val previous: RemoteService? = null,
    val key: String = "",
    val store: SecretStore? = null,
    val forget: Boolean = false,
) {
    override fun toString() = "ServiceDraft($kind)"

    val group get() = kind.group
    val url get() = address.trim()
    val host get() = url.hostLabel().orEmpty()
    val moved get() = previous != null && previous.address != url
    val hasKey get() = previous?.savedKey != null
    val requiresKey get() = kind == ServiceKind.Hub
    val cleartext: Boolean get() = url.toHttpUrlOrNull()?.let { !it.isHttps && it.host !in setOf("localhost", "127.0.0.1", "::1") } == true

    private fun supplied(): JsonElement? {
        val text = key.trim().takeIf { it.isNotEmpty() } ?: return null
        return store?.reference(text) ?: JsonPrimitive(text)
    }

    /** Empty input retains the server's own marker or reference, only for the original URL. */
    fun problem(): Int? {
        if (group == ServiceGroup.Writing && ('?' in url || '#' in url || url.length > 2048)) return R.string.service_base
        if (url.endpoint(group) == null) return R.string.service_invalid
        if (key.trim() == Redacted || ('\r' in key || '\n' in key) ||
            (store != null && !store.id.matches(providerId)) || (store == null && key.trim().startsWith("op://"))
        ) return R.string.settings_key_invalid
        if (store != null && !store.accepts(key)) return R.string.settings_key_path
        val entered = supplied()
        if (entered != null) {
            if (moved && entered == previous?.savedKey) return R.string.service_changed
            return null
        }
        if (!forget && hasKey && (moved || previous?.usableKey == null)) return R.string.service_changed
        if (requiresKey && (forget || !hasKey)) return R.string.service_required
        return null
    }

    fun settings(): JsonObject {
        require(problem() == null)
        val fields = previous?.stored.orEmpty().toMutableMap()
        fields["kind"] = JsonPrimitive(kind.wire)
        fields[group.url] = JsonPrimitive(url)
        fields["enabled"] = JsonPrimitive(previous?.enabled ?: true)
        val kept = previous?.usableKey?.takeUnless { moved || forget }
        fields[group.secret] = supplied() ?: kept ?: JsonPrimitive("")
        if (name.isBlank()) fields.remove("label") else fields["label"] = JsonPrimitive(name.trim())
        return JsonObject(fields)
    }

    fun duplicate(settings: JsonObject) = settings.services(group).any { it.kind == kind && it.address == url && it.id != previous?.id }
}

internal fun ServiceGroup.patch(id: String, value: JsonObject?, editing: Boolean, guarded: Boolean): JsonObject {
    val entry = when {
        value == null -> JsonNull
        this == ServiceGroup.Writing && editing && guarded -> change("update", value)
        else -> value
    }
    return change(field, change(id, entry))
}

/** Confirm against current settings, including the selected secret provider. Do not recreate a removed entry. */
internal fun SettingsScope.forService(opened: Machine, group: ServiceGroup, id: String, draft: ServiceDraft?, previous: RemoteService?): Machine? {
    val target = live(opened) ?: return null
    if (!target.canEdit(group, id) || target.settings[group.field].obj()?.get(id) != previous?.stored) return null
    if (previous == null && id in target.reserved(group)) return null
    if (draft != null) {
        if (draft.duplicate(target.settings)) return null
        if (draft.store != null && draft.store !in target.config.secretStores(target.id)) return null
    }
    return target
}

internal suspend fun Machine.saveService(group: ServiceGroup, id: String, previous: RemoteService?, next: JsonObject?) {
    val patch = group.patch(id, next, previous != null, config.can("textGeneratorUpdates"))
    connection.call("server.updateSettings", change("patch", patch))
}

/** Just the names and IDs, never headers, request URLs, or server error details. */
internal suspend fun Machine.writingModels(id: String, draft: JsonObject? = null): List<Choice<String>> {
    val result = connection.call("server.listTextGeneratorModels", buildJsonObject {
        put("id", id)
        if (draft != null) put("config", draft)
        put("refresh", true)
    })
    return result.obj()?.get("models").arr().orEmpty().mapNotNull { entry ->
        val item = entry.obj() ?: return@mapNotNull null
        val slug = item["id"].str()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val name = item["name"].str()?.takeIf(String::isNotBlank) ?: slug
        Choice(slug, name, slug.takeIf { it != name })
    }.distinctBy { it.value }
}

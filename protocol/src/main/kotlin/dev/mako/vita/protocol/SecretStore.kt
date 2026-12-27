package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val providerSlug = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}")
private val accountName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,252}")
private val fieldName = Regex("[a-zA-Z0-9._-][a-zA-Z0-9 ._-]*")
private val query = Regex("[a-z-]+=[a-zA-Z0-9_-]+")

/** A single configured 1Password account, scoped to the computer that offered it. */
data class SecretStore(val computer: String, val id: String, val label: String, private val account: String) {
    override fun toString() = "SecretStore"

    fun accepts(value: String): Boolean {
        val path = value.trim()
        if (!providerSlug.matches(id) || !path.startsWith("op://") || path.length > 1024) return false
        if (value.any { it.isISOControl() }) return false
        if ('?' in path && !query.matches(path.substringAfter('?'))) return false
        val parts = path.substringBefore('?').drop(5).split('/', limit = 5)
        return parts.size in 3..4 && parts.all { fieldName.matches(it) && !it.endsWith(' ') }
    }

    /** The computer resolves the reference. The phone never receives the value at this path. */
    fun reference(path: String): JsonObject {
        require(accepts(path))
        return buildJsonObject { put("provider", id); put("reference", path.trim()) }
    }
}

/** These capabilities are independent. Being able to save a setting never enables sharing a reference in chat. */
enum class SecretUse { Settings, Request, Paste }

/** Ignore unknown drivers. Existing references to them are kept unchanged by the editor. */
fun ServerConfig?.secretStores(computer: String, use: SecretUse = SecretUse.Settings, oldPaste: Boolean = false): List<SecretStore> {
    if (this == null) return emptyList()
    val legacy = use == SecretUse.Paste && pastedSecretReferences == null && oldPaste
    val offered = when (use) {
        SecretUse.Settings -> secretReferences
        SecretUse.Request -> secretRequestReferences
        SecretUse.Paste -> pastedSecretReferences ?: legacy
    }
    if (!offered) return emptyList()
    return settings["secretProviders"].obj().orEmpty().mapNotNull { (id, value) ->
        val item = value.obj() ?: return@mapNotNull null
        if (!providerSlug.matches(id)) return@mapNotNull null
        val label = item["label"].str()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        if (legacy && "kind" !in item) return@mapNotNull SecretStore(computer, id, label, "")
        if (item["kind"].str() != "one_password") return@mapNotNull null
        val account = item["config"].obj()?.get("account").str() ?: return@mapNotNull null
        if (!accountName.matches(account)) return@mapNotNull null
        SecretStore(computer, id, label, account)
    }
}

package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.URI

const val AcpDriver = "acpRegistry"

private val agentId = Regex("[a-z0-9][a-z0-9._-]{0,127}")
private val builtIn = setOf("codex-acp", "claude-acp", "antigravity-acp")

private fun JsonObject.text(name: String, max: Int): String? =
    get(name).str()?.trim()?.takeIf { it.isNotEmpty() && it.length <= max }

private fun iconUrl(icon: String?): String? = icon?.takeIf {
    val url = runCatching { URI(it) }.getOrNull()
    url?.scheme.equals("https", true) && url?.host.equals("cdn.agentclientprotocol.com", true) &&
        url?.userInfo == null && (url?.port == -1 || url?.port == 443)
}

/** Registry entries describe software that runs on a computer. No command from a search result runs on Android. */
data class AcpAgent(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val authors: List<String>,
    val distribution: String,
    val integrity: String,
    val license: String?,
    val icon: String?,
) {
    fun prepare() = buildJsonObject { put("agentId", id) }

    fun prepared(result: JsonElement?): Boolean {
        val row = result.obj() ?: return false
        return row["prepared"] == JsonPrimitive(true) && row["agentId"].str() == id && row["version"].str() == version &&
            row["distribution"].str() == distribution
    }

    fun instance() = buildJsonObject {
        put("driver", AcpDriver)
        put("enabled", true)
        put("displayName", name)
        putJsonObject("config") {
            put("agentId", id)
            put("distribution", "auto")
            iconUrl(icon)?.let { put("registryIconUrl", it) }
        }
    }

    companion object {
        fun search(query: String) = buildJsonObject {
            val text = query.trim().take(120)
            put("query", text)
            if (text.isEmpty()) put("limit", 512)
        }

        fun read(data: JsonElement?): List<AcpAgent>? {
            val agents = data.obj()?.get("agents").arr() ?: return null
            return agents.take(512).mapNotNull { item ->
                val row = item.obj() ?: return@mapNotNull null
                val id = row["id"].str()?.takeIf { agentId.matches(it) && it !in builtIn } ?: return@mapNotNull null
                val distribution = row["distribution"].str()
                if (distribution != "binary" && distribution != "npx" && distribution != "uvx") return@mapNotNull null
                val integrity = row["integrity"].str()
                if (integrity != "sha256" && integrity != "registry") return@mapNotNull null
                AcpAgent(
                    id, row.text("name", 160) ?: return@mapNotNull null, row.text("version", 128) ?: return@mapNotNull null,
                    row["description"].str().orEmpty().take(1_024), row["authors"].arr().orEmpty().take(16).mapNotNull { it.str()?.take(256) },
                    distribution, integrity, row.text("license", 128), iconUrl(row.text("icon", 2_048)),
                )
            }.distinctBy { it.id }
        }
    }
}

/** Local commands are separate instances, even when they use a registry agent's name. */
fun JsonObject?.registryAgentId(): String? {
    if (this == null || this["driver"].str() != AcpDriver) return null
    val config = this["config"].obj() ?: return null
    if (config["source"].str() == "local") return null
    return config["agentId"].str()?.takeIf { agentId.matches(it) }
}

/** Never carry a raw sign-in address into a diagnostic or show a query containing a login code. */
data class AcpSignIn private constructor(val id: String, val url: String, val host: String, val message: String) {
    override fun toString() = "AcpSignIn(host=$host)"

    companion object {
        internal fun read(action: JsonObject?): AcpSignIn? {
            val id = action?.text("elicitationId", 256) ?: return null
            val url = action.text("url", 2_048) ?: return null
            val address = runCatching { URI(url) }.getOrNull() ?: return null
            if (!address.scheme.equals("https", true) || address.host.isNullOrBlank() || address.rawUserInfo != null) return null
            return AcpSignIn(id, url, address.host, action.text("message", 1_024).orEmpty())
        }
    }
}

data class AcpSession(
    val id: String,
    val title: String?,
    val folder: String,
    val updated: String?,
    val threadId: String?,
    val historyPending: Boolean,
) {
    val needsImport get() = threadId == null || historyPending

    companion object {
        internal fun read(item: JsonElement): AcpSession? {
            val row = item.obj() ?: return null
            val thread = row["importedThreadId"]
            // A malformed reference must never turn into permission to delete the original.
            if (thread !is JsonNull && thread.str().isNullOrBlank()) return null
            return AcpSession(
                row.text("sessionId", 1_024) ?: return null, row.text("title", 1_024),
                row["cwd"].str()?.takeIf { it.isNotBlank() && it.length <= 4_096 } ?: return null,
                row.text("updatedAt", 128), thread.str(), row["nativeHistoryPending"].bool() == true,
            )
        }
    }
}

/** A list belongs to exactly one account and project. Opaque cursors are not paths or page numbers. */
data class AcpSessions(
    val sessions: List<AcpSession> = emptyList(),
    val next: String? = null,
    val canImport: Boolean = false,
    val canDelete: Boolean = false,
    private val seen: Set<String> = emptySet(),
) {
    fun append(data: JsonElement?): AcpSessions? {
        val row = data.obj() ?: return null
        val page = row["sessions"].arr()?.takeIf { it.size <= 256 } ?: return null
        val cursor = (row["longNextCursor"].str() ?: row["nextCursor"].str())?.takeIf { it.isNotEmpty() }
        if (cursor != null && (cursor in seen || cursor.length > 65_536)) return null
        val combined = sessions.associateByTo(linkedMapOf()) { it.id }
        for (item in page) AcpSession.read(item)?.let { combined[it.id] = it }
        return AcpSessions(
            combined.values.toList(), cursor, row["canLoad"] == JsonPrimitive(true) || row["canResume"] == JsonPrimitive(true),
            row["canDelete"] == JsonPrimitive(true), if (cursor == null) seen else seen + cursor,
        )
    }

    fun listInput(instanceId: String, projectId: String) = buildJsonObject {
        put("instanceId", instanceId)
        put("projectId", projectId)
        next?.let { put("cursor", it) }
    }

    private fun capabilities(provider: ServerProvider) = provider.nativeSessions?.takeIf {
        provider.driver == AcpDriver && provider.enabled && it.list
    }

    fun mayImport(provider: ServerProvider) = canImport && capabilities(provider)?.let { it.load || it.resume } == true

    fun mayDelete(provider: ServerProvider, session: AcpSession) =
        canDelete && capabilities(provider)?.delete == true && session.threadId == null && !session.historyPending

    fun actionInput(provider: ServerProvider, projectId: String, session: AcpSession, delete: Boolean): JsonObject? {
        if (session !in sessions) return null
        if (delete) {
            if (!mayDelete(provider, session)) return null
        } else if (!session.needsImport || !mayImport(provider)) return null
        return buildJsonObject {
            put("instanceId", provider.instanceId)
            put("projectId", projectId)
            put("sessionId", session.id)
            if (!delete) {
                session.title?.let { put("title", it) }
                session.updated?.let { put("updatedAt", it) }
            }
        }
    }
}

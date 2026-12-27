package dev.mako.vita.code.data

import android.os.SystemClock
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Something a server can hand out as a file: an attachment, a workspace file, a project icon. */
data class AssetRef(val environmentId: String, val resource: JsonObject) {
    /** Match the computer's assets.createUrl permissions. An older host may not advertise its grants. */
    fun readable(scopes: Set<String>?): Boolean {
        if (scopes == null) return true
        val files = when (resource["_tag"].str()) {
            "workspace-file", "media-file", "draft-workspace-file" -> true
            "native-app-icon" -> resource["app"].obj()?.get("_tag").str() == "app-path"
            else -> false
        }
        return scopes.allow(if (files) Scope.FilesystemRead else Scope.OrchestrationRead)
    }

    /** A file of the machine keeps its name while its contents change. */
    internal val changes: Boolean get() = resource["_tag"].str() in setOf("workspace-file", "media-file", "draft-workspace-file")

    companion object {
        private fun ref(environmentId: String, tag: String, vararg fields: Pair<String, String?>) =
            AssetRef(environmentId, JsonObject(buildMap {
                put("_tag", JsonPrimitive(tag))
                fields.forEach { (name, value) -> if (value != null) put(name, JsonPrimitive(value)) }
            }))

        fun attachment(environmentId: String, id: String, inline: Boolean = true) =
            ref(environmentId, "attachment", "attachmentId" to id, "disposition" to if (inline) "inline" else "attachment")

        fun media(environmentId: String, threadId: String, path: String, download: Boolean = false) =
            ref(environmentId, "media-file", "threadId" to threadId, "path" to path, "disposition" to if (download) "attachment" else null)

        fun workspaceFile(environmentId: String, threadId: String, path: String) =
            ref(environmentId, "workspace-file", "threadId" to threadId, "path" to path)

        fun projectIcon(environmentId: String, cwd: String, path: String?) =
            ref(environmentId, "project-favicon", "cwd" to cwd, "path" to path)

        fun sourceControlMedia(environmentId: String, cwd: String, url: String, repository: String?) =
            ref(environmentId, "github-media", "cwd" to cwd, "url" to url, "repository" to repository)
    }
}

/** What a link to a project's icon ends in when the computer found none. */
private const val NoIcon = "project-favicon-missing"

private const val AskAgainMs = 10 * 60_000L

/** So long a link still stands for a file that can change and whose revision the computer does not name. */
private const val UnnamedForMs = 30_000L

/** A signed link that works for a while, with a key that only changes when the file does. */
data class AssetUrl(
    val url: String,
    val expiresAtMs: Long,
    val revision: String?,
    /** Of an image, in pixels. */
    val size: MediaSize? = null,
    /** Local to the pairing and chat. Never use the changing signature as a cache key. */
    val cacheTag: String = "",
    /**
     * Stands in for the [revision] of a file that can change when the computer names none, as it does for pictures
     * of a working copy. Another signing may be of other bytes, so what was loaded before is not taken for it.
     */
    val signing: String = "",
) {
    val cacheRevision: String get() = (revision ?: signing).let { if (cacheTag.isEmpty()) it else "$cacheTag/$it" }
}

class Assets internal constructor(private val environments: Environments) {
    // A login is an anonymous identity. Keeping the key never keeps the socket, credentials or connection alive.
    private data class Address(val ref: AssetRef, val life: MediaLifetime, val login: Any)

    private class Entry(val key: Address) {
        val signing = Mutex()
        @Volatile var signed: AssetUrl? = null
        @Volatile var signedAt = 0L
        @Volatile var missingAt: Long? = null

        /** The file may be another one by now, and nothing in the link would tell. */
        fun doubtful() = signed?.signing.orEmpty().isNotEmpty() && SystemClock.elapsedRealtime() - signedAt >= UnnamedForMs

        fun absent() = missingAt?.let { SystemClock.elapsedRealtime() - it < AskAgainMs } == true

        fun cached() = signed?.takeIf { it.expiresAtMs - System.currentTimeMillis() > 60_000 && missingAt == null }
    }

    internal companion object {
        // One limit for all computers, including missing images. A reply can update only its original
        // entry. Once a login goes away, a late reply cannot put the entry back into this map.
        private val recent = lately<Address, Entry>(1_000)

        fun forget(login: Any, threadId: String?) {
            synchronized(recent) {
                recent.keys.removeIf { it.login === login && (threadId == null || it.ref.resource["threadId"].str() == threadId) }
            }
        }
    }

    /** Release the process cache under memory pressure without cancelling work already in progress. */
    fun clear() = recent.clear()

    private fun address(ref: AssetRef): Address? {
        val computer = environments.find(ref.environmentId) ?: return null
        if (!ref.readable(computer.scopes.value)) return null
        val life = computer.lifetime(ref.resource["threadId"].str().orEmpty()) ?: return null
        return Address(ref, life, computer.assetLogin)
    }

    private fun entry(ref: AssetRef): Entry? = synchronized(recent) {
        val key = address(ref) ?: return null
        recent.getOrPut(key) { Entry(key) }
    }

    /**
     * The link of a picture that may not exist, or null. Many rows show the same one at the same time, so
     * the computer is asked once, and not again for a while after it had none.
     */
    suspend fun link(ref: AssetRef, rejected: AssetUrl? = null): AssetUrl? {
        val entry = entry(ref) ?: return null
        return entry.signing.withLock {
            if (entry.absent()) return@withLock null
            try {
                // Other rows may already have renewed this link while we waited.
                sign(entry, renew = rejected != null && rejected === entry.signed).takeUnless { it.url.substringBefore('?').endsWith("/$NoIcon") }
                    .also { if (it == null) entry.missingAt = SystemClock.elapsedRealtime() }
            } catch (_: RpcException) {
                entry.missingAt = SystemClock.elapsedRealtime()
                null
            } catch (_: IOException) {
                null
            }
        }
    }

    /** Its computer was asked a while ago and had none. */
    fun absent(ref: AssetRef): Boolean = address(ref)?.let { recent[it]?.absent() } == true

    fun cached(ref: AssetRef): AssetUrl? = address(ref)?.let { recent[it]?.cached() }

    /** [renew] signs a new link though the last one has time left: the file changed, or the link failed. */
    suspend fun url(ref: AssetRef, renew: Boolean = false): AssetUrl {
        val entry = entry(ref) ?: throw IOException(ConnectWords.current.requestGone())
        return entry.signing.withLock { sign(entry, renew) }
    }

    private suspend fun sign(entry: Entry, renew: Boolean): AssetUrl {
        val key = entry.key
        val ref = key.ref
        if (key != address(ref)) throw IOException(ConnectWords.current.requestGone())
        if (!renew && !entry.doubtful()) entry.cached()?.let { return it }
        val connection = environments.find(ref.environmentId) ?: throw IOException(ConnectWords.current.computerGone())
        val origin = connection.baseUrl
        if (key.login !== connection.assetLogin) throw IOException(ConnectWords.current.requestGone())
        val result = connection.call("assets.createUrl", buildJsonObject { put("resource", ref.resource) }).obj()
        if (key != address(ref)) throw IOException(ConnectWords.current.requestGone())
        val relative = result?.get("relativeUrl").str() ?: throw IOException(ConnectWords.current.serverProtocol())
        val revision = result?.get("fileRevision").str()
        return AssetUrl(
            url = origin.trimEnd('/') + relative,
            expiresAtMs = result?.get("expiresAt").long() ?: 0,
            revision = revision,
            size = result?.get("imageDimensions").obj()?.let { size ->
                MediaSize(size["width"].long()?.toInt() ?: return@let null, size["height"].long()?.toInt() ?: return@let null)
            },
            cacheTag = key.life.tag,
            signing = if (revision == null && ref.changes) UUID.randomUUID().toString() else "",
        ).also {
            entry.signedAt = SystemClock.elapsedRealtime()
            entry.signed = it
            entry.missingAt = null
        }
    }
}

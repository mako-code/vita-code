package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AssetUrl
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.imageKey
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Waits until the computer is there again. Something that was tried [without] it can go on at once when it is back
 * by now. Anything else waits for a new connection, so that what fails while it is there is not tried on and on.
 */
internal suspend fun EnvironmentConnection.returned(without: Boolean) {
    link.map { it == Link.Online }.distinctUntilChanged().drop(if (without) 0 else 1).first { it }
}

private const val WorthKeepingMs = 5 * 60_000L

internal fun assetKey(ref: AssetRef, url: AssetUrl?): String = imageKey(ref, url?.cacheRevision)

/** One file of the machine as something on screen uses it: its signed address, or why there is none. */
@Stable
internal class ThreadAsset(private val ref: AssetRef?, first: AssetUrl?) {
    var url by mutableStateOf(first)
        internal set

    /** Said to the user, or null while there is nothing wrong. */
    var problem by mutableStateOf<String?>(null)
        internal set
    var unavailable by mutableStateOf(false)
        internal set
    // A disconnected or unauthorized reader must wait for the connection or access to change.
    val canRetry: Boolean get() = unavailable && problem == null
    internal var round by mutableIntStateOf(0)
    internal var answered = 0
    private var renewed = false

    val key: String? get() = ref?.let { assetKey(it, url) }

    /** The address did not work. It is signed again once, and after that the file counts as unavailable. One on the web can't be signed. */
    fun failed() {
        // Remove the failed request before re-signing. A host may return the same URL
        // and revision, which otherwise leaves the old failed painter in place.
        url = null
        if (renewed || ref == null) {
            unavailable = true
        } else {
            renewed = true
            round++
        }
    }

    fun loaded() {
        renewed = false
    }

    fun retry() {
        url = null
        renewed = false
        unavailable = false
        problem = null
        round++
    }
}

/** Keeps the address of [ref] good for as long as this is on screen. */
@Composable
internal fun rememberThreadAsset(host: ThreadHost, ref: AssetRef?): ThreadAsset {
    if (ref == null) return remember(host) { ThreadAsset(null, null) }
    val parts = host.mediaParts
    val link by host.connection.link.collectAsStateWithLifecycle()
    val scopes by host.connection.scopes.collectAsStateWithLifecycle()
    val changes by parts.workspace.collectAsStateWithLifecycle()
    val online = link == Link.Online
    val tag = ref.resource["_tag"].str()
    val barred = !ref.readable(scopes)
    // Forget the old model immediately. A frame waiting for a launched effect can still show cached pixels.
    val asset = remember(host, ref, barred) { ThreadAsset(ref, if (barred) null else host.graph.assets.cached(ref)) }
    val workspace = changes.takeIf { tag == "media-file" }
    val round = asset.round
    LaunchedEffect(asset, online, barred, workspace, round) {
        if (barred) {
            asset.unavailable = true
            asset.problem = say(if (Scope.OrchestrationRead.wire !in scopes.orEmpty()) R.string.thread_read_access else R.string.thread_this_phone_cant_read_files_on, host.machine)
            return@LaunchedEffect
        }
        if (!online) {
            if (asset.url == null) {
                asset.unavailable = true
                asset.problem = say(R.string.thread_it_loads_once_is_connected, host.machine)
            }
            return@LaunchedEffect
        }
        val asked = round > asset.answered
        val changed = ref in parts.askedUnder && parts.askedUnder[ref] != workspace
        val session = host.connection.mediaSession.value
        try {
            val next = host.graph.assets.url(ref, renew = asked || changed)
            parts.askedUnder[ref] = workspace
            asset.answered = round
            val shown = asset.url
            // A new signature for the same file would only load the same bytes again.
            val same = shown?.revision != null && shown.cacheRevision == next.cacheRevision && shown.expiresAtMs - System.currentTimeMillis() > WorthKeepingMs
            if (asked || !same) asset.url = next
            asset.unavailable = false
            asset.problem = null
        } catch (_: RpcException) {
            asset.answered = round
            asset.url = null
            asset.unavailable = true
            asset.problem = null
        } catch (_: IOException) {
            // Keep a visible picture. A transient failure while online can be retried in place.
            if (asset.url == null) {
                asset.unavailable = true
                asset.problem = null
                // A failed call can beat the offline signal. The user can retry in
                // place, or a fresh socket can try once even if the label stayed Online.
                host.connection.mediaSession.first { it !== session }
                asset.retry()
            }
        }
    }
    return asset
}

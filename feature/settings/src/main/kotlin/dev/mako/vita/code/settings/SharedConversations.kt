package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.may
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.put

/**
 * A computer that lists its guest links also closes one by its own id. Older ones ignore that id and would close
 * whatever link the conversation has by then, so nothing is offered for them here.
 */
internal const val ListsGuestLinks = "guestShareList"

/** A conversation with a guest link that still works. */
@Immutable
internal data class SharedConversation(
    val threadId: String,
    val shareId: String,
    val title: String,
    /** Null until somebody has used the link. */
    val guest: String?,
    /** By this phone's clock. Null where the computer does not say. */
    val endsAt: Long?,
)

/** Reads the answer, from a computer whose clock is [ahead] of this phone's. An entry that cannot be read fails all of it, because a link that is open must not go missing. */
internal fun readShares(answer: JsonElement, ahead: Long): List<SharedConversation> =
    checkNotNull(answer.obj()?.get("shares").arr()) { "The answer held no list" }.map { entry ->
        val share = checkNotNull(entry.obj()) { "The answer held no share" }
        SharedConversation(
            threadId = checkNotNull(share["threadId"].str()) { "A share has no conversation" },
            shareId = checkNotNull(share["shareId"].str()) { "A share has no id" },
            title = share["title"].str().orEmpty(),
            guest = share["guestName"].str()?.takeIf { it.isNotBlank() },
            endsAt = share["expiresAt"].str()?.let { runCatching { Instant.parse(it).toEpochMilli() - ahead }.getOrNull() },
        )
    }

internal enum class StopOutcome { Stopped, Changed, Unconfirmed, Busy }

/** The guest links of one computer. All of it runs on the main thread. */
@Stable
internal class SharedMonitor(private val connection: EnvironmentConnection) {
    /** Null until read, and again when a read failed. */
    var list by mutableStateOf<List<SharedConversation>?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var reading by mutableStateOf(false)
        private set

    /** The ids of links that are being closed. */
    var stopping by mutableStateOf(emptySet<String>())
        private set

    /** One that may still be open although somebody wanted it closed. */
    var unconfirmed by mutableStateOf<SharedConversation?>(null)
        private set
    private var turn = 0

    /** Only the read that began last is shown. One from before a link was closed would bring it back. */
    suspend fun read(): Result<List<SharedConversation>> {
        val mine = ++turn
        reading = true
        try {
            val result = attempt { readShares(connection.call("guestShare.list"), connection.serverNow() - System.currentTimeMillis()) }
            if (mine == turn) {
                list = result.getOrNull()
                failed = result.isFailure
                val open = result.getOrNull()
                if (open != null && open.none { it.shareId == unconfirmed?.shareId }) unconfirmed = null
            }
            return result
        } finally {
            if (mine == turn) reading = false
        }
    }

    /** Closes [link] and no other. The computer leaves a newer link of the same conversation alone, and nothing is ever sent twice. */
    suspend fun stop(link: SharedConversation, allowed: () -> Boolean): StopOutcome {
        if (link.shareId in stopping) return StopOutcome.Busy
        if (!allowed() || list.orEmpty().none { it.threadId == link.threadId && it.shareId == link.shareId }) return StopOutcome.Changed
        stopping += link.shareId
        unconfirmed = null
        try {
            val sent = attempt {
                connection.dispatch("thread.guest-share.close") {
                    put("threadId", link.threadId)
                    put("shareId", link.shareId)
                }
            }
            // The answer can be lost after the link was closed, so the list has the last word.
            val open = read().getOrNull()
            val gone = if (open == null) sent.isSuccess else open.none { it.shareId == link.shareId }
            if (gone) list = list?.filterNot { it.shareId == link.shareId } else unconfirmed = link
            return if (gone) StopOutcome.Stopped else StopOutcome.Unconfirmed
        } finally {
            stopping -= link.shareId
        }
    }

    /** Takes links off the list as they end. Computers do not tell of it. */
    suspend fun expire() {
        while (true) {
            val next = list?.mapNotNull { it.endsAt }?.minOrNull() ?: return
            val left = next - System.currentTimeMillis()
            if (left > 0) delay(left)
            val now = System.currentTimeMillis()
            list = list?.filterNot { it.endsAt != null && it.endsAt <= now }
        }
    }
}

/** Whether the guest links of a computer can be read, and why not. */
internal enum class SharedState { Checking, Offline, Outdated, Unchecked, Denied, Readable }

internal fun Machine.sharedState(check: PermissionCheck): SharedState = when {
    pending -> SharedState.Checking
    !ready -> SharedState.Offline
    !config.can(ListsGuestLinks) -> SharedState.Outdated
    check == PermissionCheck.Failed -> SharedState.Unchecked
    check == PermissionCheck.Checking || granted == null -> SharedState.Checking
    !may(Scope.OrchestrationRead) -> SharedState.Denied
    else -> SharedState.Readable
}

internal class SharedHost(val machine: Machine, val state: SharedState, val monitor: SharedMonitor)

/** Reads the guest links of [targets] whenever the page comes into sight or a computer comes back. */
@Composable
internal fun rememberShared(targets: List<SharingTarget>): List<SharedHost> {
    val owner = LocalLifecycleOwner.current
    val visible = LocalTabShown.current && LocalOnTop.current
    return targets.map { target ->
        val machine = target.machine
        key(machine.connection) {
            val monitor = remember { SharedMonitor(machine.connection) }
            val state = machine.sharedState(target.check)
            if (visible && state == SharedState.Readable) {
                LaunchedEffect(owner, monitor) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { monitor.read() } }
                LaunchedEffect(owner, monitor, monitor.list) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { monitor.expire() } }
            }
            SharedHost(machine, state, monitor)
        }
    }
}

/** Every open guest link on [hosts], and which computers could not be asked. With [several] each row names its computer. */
internal fun LazyListScope.sharedConversations(hosts: List<SharedHost>, several: Boolean) {
    // Those whose permissions could not be checked have a retry of their own on this page.
    val shown = hosts.filter { it.state != SharedState.Unchecked }
    if (shown.isEmpty()) return
    item(key = "shared", contentType = "section") { SharedPart(shown, several, Modifier.animateItem()) }
}

@Composable
private fun SharedPart(hosts: List<SharedHost>, several: Boolean, modifier: Modifier) {
    val work = rememberCoroutineScope()
    val stop = rememberStopSharing()
    val readable = hosts.filter { it.state == SharedState.Readable }
    // The newest link first. Older computers don't say when theirs end, and those go last.
    val links = readable.flatMap { host -> host.monitor.list.orEmpty().map { host to it } }.sortedByDescending { it.second.endsAt ?: 0 }
    val failed = readable.filter { it.monitor.failed }
    val waiting = hosts.any { it.state == SharedState.Checking } || readable.any { it.monitor.list == null && !it.monitor.failed }
    // "None" is only said of computers that have answered.
    val none = links.isEmpty() && !waiting && failed.isEmpty() && readable.isNotEmpty()
    val gaps = listOf(
        SharedState.Offline to R.string.shared_offline,
        SharedState.Outdated to R.string.shared_outdated,
        SharedState.Denied to R.string.shared_denied,
    ).mapNotNull { (state, words) -> hosts.filter { it.state == state }.takeIf { it.isNotEmpty() }?.let { stringResource(words, it.map(SharedHost::machine).names()) } }
    Section(stringResource(R.string.shared_title), modifier = modifier) {
        links.forEach { (host, link) -> key(host.machine.id, link.threadId) { SharedRow(host, link, several) { stop(host, link) } } }
        if (waiting) LoadingRows(1)
        if (none) Explain(stringResource(R.string.shared_none), near = false)
        failed.forEach { host ->
            val busy = host.monitor.reading
            key(host.machine.id) {
                ValueRow(host.machine.label, stringResource(if (busy) R.string.settings_checking else R.string.settings_pair_retry), enabled = !busy, note = stringResource(R.string.shared_unread)) {
                    work.launch { host.monitor.read() }
                }
            }
        }
        if (gaps.isNotEmpty()) Explain(gaps.joinToString("\n"), near = false)
        hosts.forEach { host ->
            key(host.machine.id) { Problem(host.monitor.unconfirmed?.let { stringResource(R.string.shared_unconfirmed, it.name(), host.machine.label) }) }
        }
    }
}

@Composable
private fun SharedConversation.name(): String = title.ifBlank { stringResource(R.string.shared_untitled) }

@Composable
private fun SharedRow(host: SharedHost, link: SharedConversation, several: Boolean, onStop: () -> Unit) {
    val navigator = LocalNavigator.current
    val machine = host.machine
    val name = link.name()
    val busy = link.shareId in host.monitor.stopping
    val guest = if (link.guest == null) stringResource(R.string.shared_unused) else stringResource(R.string.shared_guest, link.guest)
    val end = link.endsAt?.let { stringResource(R.string.settings_sharing_expires, accessTime(it)) }
    val note = listOfNotNull(machine.label.takeIf { several }, guest, end).joinToString(" · ")
    OpenRow(name, if (busy) stringResource(R.string.shared_stopping) else null, enabled = !busy, note = note) {
        navigator.sheet { close ->
            val stop = stringResource(R.string.shared_stop)
            val question = stringResource(R.string.shared_stop_ask)
            val message = stringResource(R.string.shared_stop_detail, name, machine.label)
            val mayStop = machine.may(Scope.OrchestrationOperate)
            SheetBody(name, scrolls = true) {
                Text(guest, Vita.type.body)
                AccessDetail(machine.label)
                if (end != null) AccessDetail(end)
                if (!mayStop) AccessDetail(stringResource(R.string.shared_read_only))
                Button(stringResource(R.string.shared_open), Modifier.fillMaxWidth().padding(top = 16.dp), Tone.Quiet) {
                    close()
                    navigator.open(Route.Thread(machine.id, link.threadId, link.title))
                }
                if (mayStop) Button(stop, Modifier.fillMaxWidth().padding(top = 10.dp), Tone.Danger) {
                    close()
                    navigator.confirm(question, message, stop, onConfirm = onStop)
                }
            }
        }
    }
}

private fun EnvironmentConnection.mayStopSharing(): Boolean = link.value == Link.Online && permissionCheck.value == PermissionCheck.Idle &&
    config.value.can(ListsGuestLinks) && may(Scope.OrchestrationOperate)

/** It goes on when the page is left, because the guest should lose access either way. */
@Composable
private fun rememberStopSharing(): (SharedHost, SharedConversation) -> Unit {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    return { host, link ->
        val connection = host.machine.connection
        graph.scope.launch(Dispatchers.Main) {
            // The computer can have been removed, or paired anew, while the question stood there.
            when (host.monitor.stop(link) { graph.environments.find(connection.id) === connection && connection.mayStopSharing() }) {
                StopOutcome.Stopped -> navigator.toast(resources.getString(R.string.shared_stopped))
                StopOutcome.Changed -> {
                    navigator.toast(resources.getString(R.string.shared_changed))
                    if (connection.link.value == Link.Online) host.monitor.read()
                }
                StopOutcome.Unconfirmed -> navigator.toast(resources.getString(R.string.shared_unconfirmed, link.title.ifBlank { resources.getString(R.string.shared_untitled) }, host.machine.label))
                StopOutcome.Busy -> Unit
            }
        }
    }
}

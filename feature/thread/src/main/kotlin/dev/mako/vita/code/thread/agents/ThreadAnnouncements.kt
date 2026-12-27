package dev.mako.vita.code.thread

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.protocol.ActivityInput
import dev.mako.vita.protocol.StatusAnnouncer
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.isProviderSubagent
import dev.mako.vita.protocol.isWorking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn

/** What a listener should know about, or null while this phone is still catching up. */
internal fun activityOf(state: ThreadState, shell: ThreadShell?): ActivityInput? {
    if (!state.live || shell?.isProviderSubagent == true) return null
    val open = state.requests.filter { it.status == "pending" && it.kind != "auth_refresh" && it.kind != "dynamic_tool_call" }
    val listed = shell?.pendingRuntimeRequest?.takeIf { it.kind != "auth_refresh" }
    val active = state.activeRun
    // A queued message that was taken back before it started says nothing about how the turn went.
    val run = active ?: state.runs.filter { it.status != "queued" && !(it.status == "cancelled" && it.startedAt == null) }.maxByOrNull { it.ordinal }
    return ActivityInput(
        approvalId = open.firstOrNull { it.kind != "user_input" }?.id, inputId = open.firstOrNull { it.kind == "user_input" }?.id,
        listedRequestId = listed?.id, listedInput = listed?.kind == "user_input" || shell?.pendingBackgroundTasks.orEmpty().any { it.needsUserAction },
        working = active != null || shell?.isWorking == true, runId = run?.id, runStatus = run?.status,
    )
}

/** Services can start or stop while the conversation is still open. */
@Composable
private fun listening(): Boolean {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java) ?: return false
    var enabled by remember(manager) { mutableStateOf(manager.isEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.AccessibilityStateChangeListener { enabled = it }
        manager.addAccessibilityStateChangeListener(listener)
        enabled = manager.isEnabled
        onDispose { manager.removeAccessibilityStateChangeListener(listener) }
    }
    return enabled
}

/** Tells a screen reader when the open thread starts working, needs the user or is done. It draws nothing. */
@Composable
fun ThreadAnnouncements(host: ThreadHost) {
    if (!LocalOnTop.current || !listening()) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A cancelled effect can outlive its page. Only capture the two streams it reads.
    val states = host.states
    val shells = host.parts.shell
    var words by remember(host) { mutableStateOf("") }
    LaunchedEffect(host, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Coming back starts from silence, so nothing that happened meanwhile is replayed.
            val voice = StatusAnnouncer()
            combine(states, shells, ::activityOf).filterNotNull().distinctUntilChanged().flowOn(Dispatchers.Default).collect { input ->
                val next = voice.next(input) ?: return@collect
                // The same words twice would not count as a change.
                words = if (words == next) "$next " else next
            }
        }
    }
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = words })
}

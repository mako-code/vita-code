package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.agoInWords
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.delay

/**
 * A change that was asked for here and that its host has not confirmed. [target] names what it changes and the
 * computer it goes through. One that failed stays with its reason until it is dismissed or something else is tried.
 */
@Stable
internal class PendingAct(val label: String, val target: String, val at: Long = System.currentTimeMillis()) {
    enum class Stage { Waiting, Sent, Failed }

    var stage by mutableStateOf(Stage.Waiting)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var cancelled = false
        private set

    /** False when it was cancelled before its turn came. */
    fun send(): Boolean {
        if (!cancelled) stage = Stage.Sent
        return !cancelled
    }

    fun fail(reason: String) {
        failure = reason
        stage = Stage.Failed
    }

    /** Only what has not left the phone can be kept from happening. What the host has done is undone by an action of its own. */
    fun cancel(): Boolean {
        if (stage != Stage.Waiting) return false
        cancelled = true
        return true
    }
}

/** A new attempt takes the place of what failed before it. */
internal fun MutableList<PendingAct>.begin(act: PendingAct): PendingAct {
    removeAll { it.stage == PendingAct.Stage.Failed }
    add(act)
    return act
}

/** Most answers come at once, and a line that flashes by tells nobody anything. */
private const val Worth = 1_000L

@Composable
internal fun PendingActs(acts: MutableList<PendingAct>) = Column {
    for (act in acts.toList()) key(act) {
        var due by remember { mutableStateOf(System.currentTimeMillis() - act.at >= Worth) }
        LaunchedEffect(act) { delay(Worth); due = true }
        if (due || act.stage == PendingAct.Stage.Failed) PendingRow(act) { acts.remove(act) }
    }
}

@Composable
private fun PendingRow(act: PendingAct, onGone: () -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
    val now = rememberMinute()
    val failed = act.stage == PendingAct.Stage.Failed
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Text(act.label, Vita.type.label)
        Text(act.target, Vita.type.small, color = Vita.colors.muted)
        Text(
            when (act.stage) {
                PendingAct.Stage.Waiting -> say(R.string.review_pending_waiting, agoInWords(act.at, now))
                PendingAct.Stage.Sent -> say(R.string.review_pending_sent, agoInWords(act.at, now))
                PendingAct.Stage.Failed -> say(R.string.review_pending_failed, agoInWords(act.at, now), act.failure.orEmpty())
            },
            Vita.type.small, color = if (failed) Vita.colors.rose else Vita.colors.muted,
        )
    }
    when (act.stage) {
        PendingAct.Stage.Waiting -> QuietAction(say(R.string.review_pending_drop), Modifier.graphicsLayer { translationX = -12.dp.toPx() }) { if (act.cancel()) onGone() }
        PendingAct.Stage.Failed -> QuietAction(say(R.string.review_dismiss), Modifier.graphicsLayer { translationX = -12.dp.toPx() }, Vita.colors.muted, onClick = onGone)
        PendingAct.Stage.Sent -> Unit
    }
}

/** The time, for ages that are said in minutes. */
@Composable
internal fun rememberMinute(): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    return now
}

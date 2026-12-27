package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.NowState
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.ShortReply
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.TurnRecaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val ThreadHost.key get() = ThreadKey(environmentId, threadId)

/** The summary of an older turn, and none before there is one. One that is written while its row is on screen waits for the next look, so no text moves. */
@Composable
internal fun rememberRecap(host: ThreadHost, runId: String): String? {
    val smart = host.graph.smart
    val known = smart.recap(host.key, runId)
    var settled by remember(runId) { mutableStateOf(false) }
    var shown by remember(runId) { mutableStateOf(known) }
    if (!settled && shown == null) shown = known
    LaunchedEffect(runId) {
        delay(400)
        settled = true
        // Rows that only fly by cost nothing.
        delay(800)
        if (shown != null) return@LaunchedEffect
        withContext(Dispatchers.Default) {
            val state = host.states.value
            val turns = TurnRecaps.turns(state)
            val turn = turns.find { it.runId == runId } ?: return@withContext
            if (turn !== turns.last() && (turn.reply?.length ?: 0) > ShortReply) smart.wantRecap(host.key, runId, state)
        }
    }
    return shown
}

/** What came of a turn, below the line of its folded work. Only where turns never fold: a row of its own says it otherwise, and an open turn has its answer right there. */
@Composable
internal fun RecapWords(host: ThreadHost, fold: FeedEntry.Fold) {
    rememberRecap(host, fold.runId)?.let { RecapText(it) }
}

@Composable
internal fun RecapText(words: String) = Text(words, Vita.type.small, Modifier.fillMaxWidth().padding(start = 26.dp, bottom = 12.dp), color = Vita.colors.muted, maxLines = 4)

/** How long somebody has to be away from a thread, and how much there has to be in it, before the app offers to tell. */
private const val AwayMs = 3 * 3_600_000L
private const val LongThread = 40

internal fun missedMuch(shell: ThreadShell, now: Long): Boolean {
    val seen = shell.lastVisitedAt ?: return false
    return now - seen >= AwayMs && (shell.latestRunCompletedAt ?: 0) > seen && shell.itemCount >= LongThread
}

/** Lets the empty message box offer once to say what happened in a long thread since the user was here. */
@Composable
internal fun TellMissed(host: ThreadHost, now: NowState) {
    // Being here counts as a visit at once, so this is decided from how the thread was found.
    var missed by rememberSaveable(host.threadId) { mutableStateOf(host.shell?.let { missedMuch(it, host.connection.serverNow()) } == true) }
    LaunchedEffect(now) {
        now.missed = missed
        snapshotFlow { now.missed }.collect { missed = it }
    }
}

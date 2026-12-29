package dev.mako.vita.code.watch

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.vita
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Only the first sendable entry in each chat can request a wake. Never jump a hold,
 * an unfinished write or work that needs the app in front. */
internal fun List<Outgoing>.sendableHeads(enabled: Set<String>?): Sequence<Outgoing> = asSequence()
    .filter { it.refusal == null && (enabled == null || it.environmentId in enabled) }
    .distinctBy { it.environmentId to it.threadId }
    .filterNot { it.blocked }

internal fun List<Outgoing>.wakeComputers(enabled: Set<String>): Set<String> = sendableHeads(enabled)
    .filter { it.backgroundMessage }.map { it.environmentId }.toSet()

/** Every text a wake could deliver: the eligible heads and what waits behind them in the same chats. */
internal fun List<Outgoing>.wakeTexts(enabled: Set<String>): Set<String> {
    val chats = sendableHeads(enabled).filter { it.backgroundMessage }.map { it.environmentId to it.threadId }.toSet()
    return filter { it.refusal == null && !it.blocked && it.backgroundMessage && (it.environmentId to it.threadId) in chats }
        .mapTo(HashSet()) { it.id }
}

/** [grants] counts the times a new text asked for attempts of its own. */
internal data class Wake(val visible: Boolean, val needed: Boolean, val grants: Int)

/** A reply from the shade needs its own attempts even if an older text has used up all of its. Texts that
 * leave the queue grant nothing to those that stay. */
internal class WakeBudget {
    private var known = emptySet<String>()
    private var grants = 0

    fun next(visible: Boolean, texts: Set<String>): Wake {
        if (!visible && texts.any { it !in known }) grants++
        known = texts
        return Wake(visible, texts.isNotEmpty(), grants)
    }
}

/** Grants the normal sender a short window to reconnect. No chat identifiers or message
 * bodies go into WorkManager, and only the outbox can issue a command. */
class OutboxWork(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext.vita
        val graph = app.graph
        val finished = withTimeoutOrNull(15_000) {
            graph.outbox.awaitLoaded()
            graph.environments.whole.first { it }
            val waiting = app.watch.wakeComputers
            val targets = waiting.first()
            graph.environments.whileListeningTo(targets) {
                targets.forEach { id ->
                    graph.environments.find(id)?.takeIf { it.saved.enabled }?.hurry()
                }
                waiting.first { it.isEmpty() }
            }
            true
        } == true
        return if (!finished && runAttemptCount + 1 < Attempts) Result.retry() else Result.success()
    }

    companion object {
        internal const val Name = "queued-messages"
        internal const val Attempts = 6

        internal fun request() = OneTimeWorkRequestBuilder<OutboxWork>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            // This is a user-initiated send. A normal job can be batched for a long time
            // after Wi-Fi comes back. Only the first attempt requests expedited execution.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        /** [fresh] starts the attempts over for a new text. Otherwise work that waits keeps its place and its count. */
        internal fun schedule(context: Context, needed: Boolean, fresh: Boolean = false) {
            val manager = WorkManager.getInstance(context)
            if (needed) manager.enqueueUniqueWork(Name, if (fresh) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request())
            else manager.cancelUniqueWork(Name)
        }
    }
}

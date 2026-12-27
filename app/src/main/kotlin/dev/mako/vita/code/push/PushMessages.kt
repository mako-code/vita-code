package dev.mako.vita.code.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.mako.vita.code.vita
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking

/** What Firebase hands over. A message has one word in it, and everything else is asked for elsewhere. */
class PushMessages : FirebaseMessagingService() {
    /**
     * Firebase can also carry finished notifications, which its library shows without asking the app. Ours never do, so
     * words that come this way are somebody else's and are taken out before the library sees them.
     */
    override fun handleIntent(intent: Intent) {
        intent.extras?.keySet()?.filter { it.startsWith("gcm.n.") || it.startsWith("gcm.notification.") }?.forEach(intent::removeExtra)
        super.handleIntent(intent)
    }

    // Called on a thread of its own, which may be held until the word is written down.
    override fun onMessageReceived(message: RemoteMessage) {
        val word = message.data["look"] ?: return
        runBlocking { vita.push.heard(word, message.sentTime.takeIf { it > 0 } ?: System.currentTimeMillis()) }
    }

    /** The phone was away for so long that messages were thrown away. */
    override fun onDeletedMessages() = runBlocking { vita.push.heard(null, System.currentTimeMillis()) }

    override fun onRegistered(installationId: String) = vita.push.registered(installationId)
}

/** Looks what is new. Android gives work that follows a message the network and the time, also while the phone sleeps. */
class LookWork(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext.vita
        // After a look the phone is awake and the network is up, so asking the computers to go on costs least.
        if (app.push.look { app.watch.finishTelling() }) app.push.tend()
        return Result.success()
    }

    companion object {
        /** One look at a time. A push that comes during one gets its own afterwards, which ends at once if nothing is left. */
        fun start(context: Context, wait: Long = 0) {
            // One that waits is no part of that row, or the next push would have to wait behind it.
            if (wait > 0) WorkManager.getInstance(context).enqueueUniqueWork(
                "push-look-later", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<LaterWork>().setInitialDelay(wait, TimeUnit.MILLISECONDS).build(),
            ) else WorkManager.getInstance(context).enqueueUniqueWork(
                "push-look", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<LookWork>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build(),
            )
        }
    }
}

/** Starts a look that had to wait. */
class LaterWork(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = Result.success().also { LookWork.start(applicationContext) }
}

/** Gives this phone's name at Google up as soon as there is a network, and tries again until Google has let it go. */
class GiveUpWork(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext.vita
        app.push.tend()
        return if (app.push.book.value.givingUp == 0L) Result.success() else Result.retry()
    }

    companion object {
        /** One that waits already stays, or its pauses would never grow. */
        fun start(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                Name, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<GiveUpWork>().setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build(),
            )
        }

        internal const val Name = "push-give-up"
    }
}

/** The alarm that keeps the computers telling while the phone sleeps. */
class RenewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        context.vita.launchQuietly(pending::finish) { context.vita.push.tend() }
    }
}

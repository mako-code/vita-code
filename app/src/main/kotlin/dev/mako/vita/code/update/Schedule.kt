package dev.mako.vita.code.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.settings.R as Words
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.vita
import java.util.concurrent.TimeUnit

private const val Daily = "vita.check"
private const val Transfer = "vita.download"
private const val Automatic = "vita.wifi"
private const val Notice = 4107
internal const val SixHours = 6 * 60 * 60_000L

internal const val Retry = 15 * 60_000L
internal const val Fortnight = 14 * 86_400_000L

internal fun nextCheck(now: Long, last: Long, limited: Long, retry: Long = 0): Long =
    maxOf(if (last > 0 && now - last in 0 until SixHours) last + SixHours - now else 0L,
        (limited - now).coerceIn(0, 86_400_000), (retry - now).coerceIn(0, SixHours))

internal fun Context.schedule(mode: UpdateMode) {
    val manager = WorkManager.getInstance(this)
    if (mode == UpdateMode.Off) manager.cancelUniqueWork(Daily)
    else manager.enqueueUniquePeriodicWork(Daily, ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(1, TimeUnit.DAYS).build())
    if (mode != UpdateMode.Wifi) manager.cancelAllWorkByTag(Automatic)
    if (mode != UpdateMode.Notify) clearNotice()
}

internal fun Context.transfer(release: Release, automatic: Boolean) {
    val constraints = Constraints.Builder()
    if (automatic) constraints.setRequiredNetworkRequest(
        NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), NetworkType.UNMETERED)
    else constraints.setRequiredNetworkType(NetworkType.CONNECTED)
    val request = OneTimeWorkRequestBuilder<UpdateWorker>()
        .setInputData(workDataOf("digest" to release.digest, "automatic" to automatic))
        .apply { if (automatic) addTag(Automatic) }
        .setConstraints(constraints.build()).build()
    val manager = WorkManager.getInstance(this)
    if (!automatic) manager.cancelAllWorkByTag(Automatic)
    val name = if (automatic) Automatic else Transfer
    // Asking by hand means now, not when the pause after a failed try is over. The partial file stays.
    val policy = if (automatic) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
    manager.enqueueUniqueWork("$name.${release.digest}", policy, request)
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val updates = applicationContext.vita.updates ?: return Result.success()
        val digest = inputData.getString("digest")
        if (digest == null) updates.look()
        else if (!updates.fetch(digest, inputData.getBoolean("automatic", false)) && runAttemptCount < 5) return Result.retry()
        return Result.success()
    }
}

internal fun Context.clearNotice() = getSystemService(NotificationManager::class.java).cancel(Notice)

internal fun Context.notifyUpdate(release: Release): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled() || android.os.Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
    val words = Language.resources
    val channel = "updates"
    manager.createNotificationChannel(NotificationChannel(channel, words.getString(Words.string.vita_updates), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    val open = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData("vitacode://settings/updates".toUri())
    manager.notify(Notice, Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notice)
        .setContentTitle(words.getString(Words.string.vita_available)).setContentText("Vita Code ${release.version}")
        .setContentIntent(PendingIntent.getActivity(this, Notice, open, PendingIntent.FLAG_IMMUTABLE))
        .setOnlyAlertOnce(true).setAutoCancel(true).build())
    return true
}

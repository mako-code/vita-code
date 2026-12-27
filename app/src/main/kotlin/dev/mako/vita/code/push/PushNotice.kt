package dev.mako.vita.code.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R
import dev.mako.vita.code.connect.AlertChannel
import dev.mako.vita.code.data.Language

/** Says that a computer has news which this phone could not ask for, such as one it only reaches at home, and why. */
class PushNotice(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    /** With [silent] it only stands there, as during quiet hours. */
    @SuppressLint("MissingPermission")
    fun show(environmentId: String, label: String, why: String?, silent: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val text = Language.resources
        manager.notify(
            environmentId, Id,
            NotificationCompat.Builder(context, AlertChannel).setSmallIcon(R.drawable.ic_notice)
                .setContentTitle(text.getString(R.string.push_news_from, label))
                .setContentText(text.getString(R.string.push_out_of_reach))
                .setStyle(why?.let { NotificationCompat.BigTextStyle().bigText("${text.getString(R.string.push_out_of_reach)}\n$it") })
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setGroup("push/$environmentId").setAutoCancel(true).setSilent(silent)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(NotificationCompat.Builder(context, AlertChannel).setSmallIcon(R.drawable.ic_notice).setContentTitle("Vita Code").setContentText(text.getString(R.string.app_news)).build())
                .build(),
        )
    }

    fun clear(environmentId: String) = manager.cancel(environmentId, Id)

    private companion object {
        const val Id = 3
    }
}

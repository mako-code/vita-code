package dev.mako.vita.code.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.mako.vita.code.vita

/** Redraws the usage widget when something in it stops being true, also with the app closed. */
class WidgetExpiry : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        context.vita.launchQuietly({ pending.finish() }) {
            context.vita.widgets.expire()
        }
    }

    companion object {
        /** Not exact on purpose: a minute more or less is fine and lets the phone sleep. */
        fun at(context: Context, time: Long) {
            val intent = PendingIntent.getBroadcast(context, 0, Intent(context, WidgetExpiry::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, time + 1_000, intent)
        }
    }
}

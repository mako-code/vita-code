package dev.mako.vita.code.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R

/** No draft text or project name ever appears on the launcher. */
class IdeaWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val intent = Intent(context, MainActivity::class.java).setAction(Action)
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        manager.updateAppWidget(ids, RemoteViews(context.packageName, R.layout.widget_idea).apply {
            setOnClickPendingIntent(R.id.idea_capture, open)
        })
    }

    companion object {
        const val Action = "dev.mako.vita.code.CAPTURE_IDEA"
    }
}

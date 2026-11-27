package com.example.bleremote.surfaces

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import com.example.bleremote.R
import com.example.bleremote.control.SessionStore
import com.example.bleremote.control.Targets
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.Prefs

/** Home-screen widget: status, favourite and STOP. */
class RemoteWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        manager.updateAppWidget(appWidgetIds, views(context))
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RemoteWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context))
        }

        private fun views(context: Context): RemoteViews {
            val prefs = Prefs(context)
            val phase = SessionStore.phase
            val status = StatusFormatter.headline(phase, prefs.modeNames, prefs.discreetNotifications)
            val favourite = if (prefs.discreetNotifications) {
                context.getString(R.string.widget_start)
            } else {
                Targets.label(context, prefs.favourite)
            }
            return RemoteViews(context.packageName, R.layout.widget_remote).apply {
                setTextViewText(R.id.widget_status, status)
                setTextViewText(R.id.widget_favourite, favourite)
                setOnClickPendingIntent(R.id.widget_favourite, pending(context, 10, ActionActivity.ACTION_FAVOURITE))
                setOnClickPendingIntent(R.id.widget_stop, pending(context, 11, ActionActivity.ACTION_STOP))
            }
        }

        private fun pending(context: Context, requestCode: Int, action: String): PendingIntent =
            PendingIntent.getActivity(
                context,
                requestCode,
                ActionActivity.intent(context, action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

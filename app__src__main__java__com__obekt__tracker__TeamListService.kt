package com.obekt.tracker

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import org.json.JSONArray

/** Прокручиваемый список людей на смене внутри виджета. */
class TeamListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Factory(applicationContext, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))

    private class Factory(val ctx: Context, val id: Int) : RemoteViewsFactory {
        var items = JSONArray()

        override fun onCreate() {}

        override fun onDataSetChanged() {
            items = try {
                JSONArray(ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).getString("last", "[]") ?: "[]")
            } catch (e: Throwable) { JSONArray() }
        }

        override fun onDestroy() {}

        override fun getCount(): Int = items.length()

        override fun getViewAt(pos: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_row)
            try {
                val o = items.getJSONObject(pos)
                val now = System.currentTimeMillis()
                val out = o.optLong("out", 0L)
                val dark = TeamWidget.isDark(ctx, id)
                val main = if (dark) 0xFFFFFFFF.toInt() else 0xFF111827.toInt()
                val soft = if (dark) 0xFF9AA6BD.toInt() else 0xFF5B6678.toInt()
                v.setInt(R.id.row_root, "setBackgroundResource", if (dark) R.drawable.row_dark else R.drawable.row_light)
                v.setTextViewText(R.id.row_name, o.getString("name"))
                v.setTextColor(R.id.row_name, main)
                v.setTextViewText(R.id.row_site, o.getString("site"))
                v.setTextColor(R.id.row_site, soft)
                v.setTextViewText(R.id.row_time, TeamWidget.dur(now - o.getLong("start")))
                v.setTextColor(R.id.row_time, main)
                v.setTextColor(R.id.row_dot, if (out > 0) 0xFFF5A524.toInt() else 0xFF2EBD6B.toInt())
                if (out > 0) {
                    v.setViewVisibility(R.id.row_warn, android.view.View.VISIBLE)
                    v.setTextViewText(R.id.row_warn, "вне объекта " + TeamWidget.dur(now - out))
                } else v.setViewVisibility(R.id.row_warn, android.view.View.GONE)
                v.setOnClickFillInIntent(R.id.row_root, Intent())
            } catch (e: Throwable) {}
            return v
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
    }
}

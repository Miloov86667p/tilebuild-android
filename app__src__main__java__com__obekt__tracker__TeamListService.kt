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
            return try {
                val w = W.size(ctx, AppWidgetManager.getInstance(ctx), id).first
                TeamWidget.person(ctx, W.look(ctx, id), items.getJSONObject(pos), w - 28, items.length() <= 6)
                    .also { it.setOnClickFillInIntent(R.id.l_row, Intent()) }
            } catch (e: Throwable) { RemoteViews(ctx.packageName, R.layout.widget_light_row) }
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
    }
}

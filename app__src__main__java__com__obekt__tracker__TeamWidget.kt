package com.obekt.tracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Виджет рабочего стола: кто сейчас на смене, сколько времени и на каком объекте.
 * Обновляется сам раз в ~5 минут в фоне, по нажатию на заголовок обновляется сразу.
 */
class TeamWidget : AppWidgetProvider() {

    companion object {
        const val REF = "https://tilebuild.web.app/"
        const val ACT_REFRESH = "com.obekt.tracker.WIDGET_REFRESH"
        const val EVERY = 5 * 60 * 1000L
        val ROWS = intArrayOf(R.id.r1, R.id.r2, R.id.r3, R.id.r4, R.id.r5, R.id.r6, R.id.r7, R.id.r8)
        val DOTS = intArrayOf(R.id.d1, R.id.d2, R.id.d3, R.id.d4, R.id.d5, R.id.d6, R.id.d7, R.id.d8)
        val NAMES = intArrayOf(R.id.n1, R.id.n2, R.id.n3, R.id.n4, R.id.n5, R.id.n6, R.id.n7, R.id.n8)
        val SITES = intArrayOf(R.id.s1, R.id.s2, R.id.s3, R.id.s4, R.id.s5, R.id.s6, R.id.s7, R.id.s8)
        val WARNS = intArrayOf(R.id.w1, R.id.w2, R.id.w3, R.id.w4, R.id.w5, R.id.w6, R.id.w7, R.id.w8)
        val TIMES = intArrayOf(R.id.t1, R.id.t2, R.id.t3, R.id.t4, R.id.t5, R.id.t6, R.id.t7, R.id.t8)

        private fun pi(ctx: Context, code: Int, i: Intent, mutable: Boolean = false): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 23 && !mutable) PendingIntent.FLAG_IMMUTABLE else 0)
            )

        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, TeamWidget::class.java))

        fun arm(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val i = Intent(ctx, TeamWidget::class.java).setAction(ACT_REFRESH)
            am.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + EVERY, EVERY, pi(ctx, 1, i))
        }

        fun disarm(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(pi(ctx, 1, Intent(ctx, TeamWidget::class.java).setAction(ACT_REFRESH)))
        }

        /** Сохранить доступ (вызывает сайт внутри приложения после входа). */
        fun saveAuth(ctx: Context, json: String) {
            ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).edit().putString("auth", json).apply()
            if (ids(ctx).isNotEmpty()) refreshAsync(ctx, null)
        }

        fun clearAuth(ctx: Context) {
            ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).edit().clear().apply()
            if (ids(ctx).isNotEmpty()) refreshAsync(ctx, null)
        }

        fun refreshAsync(ctx: Context, done: (() -> Unit)?) {
            val app = ctx.applicationContext
            thread {
                try { update(app) } catch (e: Throwable) { fail(app, "Нет связи") }
                done?.invoke()
            }
        }

        // ---------- сеть ----------

        private class Auth(val apiKey: String, val project: String, val refresh: String)

        private fun readAuth(ctx: Context): Auth? {
            val s = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).getString("auth", null) ?: return null
            return try {
                val j = JSONObject(s)
                Auth(j.getString("apiKey"), j.getString("projectId"), j.getString("refresh"))
            } catch (e: Throwable) { null }
        }

        private fun http(method: String, url: String, tk: String?, body: String?, form: Boolean = false): Pair<Int, String> {
            val h = URL(url).openConnection() as HttpURLConnection
            h.requestMethod = method
            h.connectTimeout = 15000
            h.readTimeout = 20000
            h.setRequestProperty("Referer", REF)
            if (tk != null) h.setRequestProperty("Authorization", "Bearer $tk")
            if (body != null) {
                h.doOutput = true
                h.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json")
                h.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = h.responseCode
            val s = try { (if (code in 200..299) h.inputStream else h.errorStream)?.bufferedReader()?.readText() ?: "" } catch (e: Throwable) { "" }
            return Pair(code, s)
        }

        private fun token(a: Auth): String? {
            val r = http(
                "POST", "https://securetoken.googleapis.com/v1/token?key=" + a.apiKey, null,
                "grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(a.refresh, "UTF-8"), true
            )
            if (r.first != 200) return null
            return JSONObject(r.second).optString("id_token").ifEmpty { null }
        }

        private fun fs(a: Auth, p: String) = "https://firestore.googleapis.com/v1/projects/" + a.project + "/databases/(default)/documents" + p

        private fun num(f: JSONObject?, k: String): Long {
            val v = f?.optJSONObject(k) ?: return 0L
            if (v.has("integerValue")) return v.optString("integerValue").toLongOrNull() ?: 0L
            if (v.has("doubleValue")) return v.optDouble("doubleValue").toLong()
            return 0L
        }

        private fun str(f: JSONObject?, k: String): String = f?.optJSONObject(k)?.optString("stringValue") ?: ""

        private class Row(val name: String, val site: String, val start: Long, val outSince: Long)

        private fun load(a: Auth): List<Row>? {
            val tk = token(a) ?: return null
            val now = System.currentTimeMillis()

            // Открытые смены: за последние 24 ч, без отметки окончания
            val q = JSONObject().put(
                "structuredQuery", JSONObject()
                    .put("from", JSONArray().put(JSONObject().put("collectionId", "checkins")))
                    .put("where", JSONObject().put("fieldFilter", JSONObject()
                        .put("field", JSONObject().put("fieldPath", "ts"))
                        .put("op", "GREATER_THAN_OR_EQUAL")
                        .put("value", JSONObject().put("integerValue", (now - 24L * 3600000L).toString()))))
                    .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "ts")).put("direction", "ASCENDING")))
                    .put("limit", 300)
            )
            val r = http("POST", fs(a, ":runQuery"), tk, q.toString())
            if (r.first != 200) return null
            val open = ArrayList<JSONObject>()
            val arr = JSONArray(r.second)
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i).optJSONObject("document") ?: continue
                val f = d.optJSONObject("fields") ?: continue
                if (f.has("outAt")) continue
                open.add(f)
            }

            // Имена
            val names = HashMap<String, String>()
            try {
                val pr = http("GET", fs(a, "/profiles?pageSize=300&mask.fieldPaths=first&mask.fieldPaths=last"), tk, null)
                if (pr.first == 200) {
                    val docs = JSONObject(pr.second).optJSONArray("documents")
                    if (docs != null) for (i in 0 until docs.length()) {
                        val d = docs.getJSONObject(i)
                        val id = d.getString("name").substringAfterLast('/')
                        val f = d.optJSONObject("fields")
                        val n = (str(f, "first") + " " + str(f, "last")).trim()
                        if (n.isNotEmpty()) names[id] = n
                    }
                }
            } catch (e: Throwable) {}

            // Кто вышел за пределы объекта
            val outs = HashMap<String, Long>()
            try {
                val lr = http("GET", fs(a, "/loc?pageSize=300"), tk, null)
                if (lr.first == 200) {
                    val docs = JSONObject(lr.second).optJSONArray("documents")
                    if (docs != null) for (i in 0 until docs.length()) {
                        val d = docs.getJSONObject(i)
                        val id = d.getString("name").substringAfterLast('/')
                        val o = num(d.optJSONObject("fields"), "out")
                        if (o > 0) outs[id] = o
                    }
                }
            } catch (e: Throwable) {}

            return open.map {
                val uid = str(it, "uid")
                Row(names[uid] ?: "Сотрудник", str(it, "siteName"), num(it, "ts"), outs[uid] ?: 0L)
            }.sortedBy { it.start }
        }

        fun dur(ms: Long): String {
            val m = (ms / 60000L).coerceAtLeast(0L)
            return if (m >= 60) (m / 60).toString() + " ч " + (m % 60).toString().padStart(2, '0') + " м" else "$m м"
        }

        private fun hhmm(ctx: Context, t: Long): String =
            android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(t))

        // ---------- отображение ----------

        private fun base(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_tb)
            val open = PendingIntent.getActivity(
                ctx, 2, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            )
            v.setOnClickPendingIntent(R.id.body, open)
            v.setOnClickPendingIntent(R.id.refresh, pi(ctx, 3, Intent(ctx, TeamWidget::class.java).setAction(ACT_REFRESH).putExtra("manual", true)))
            return v
        }

        private fun push(ctx: Context, v: RemoteViews) {
            val m = AppWidgetManager.getInstance(ctx)
            for (id in ids(ctx)) {
                val c = RemoteViews(v)
                style(ctx, c, id)
                m.updateAppWidget(id, c)
            }
        }

        /** Тема и прозрачность отдельно для каждого виджета (настраиваются в WidgetConfig). */
        fun style(ctx: Context, c: RemoteViews, id: Int) {
            val sp = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE)
            val th = sp.getString("th_$id", "dark") ?: "dark"
            val op = sp.getInt("op_$id", 90).coerceIn(0, 100)
            val night = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            val dark = th == "dark" || (th == "auto" && night)
            c.setImageViewResource(R.id.bg, if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light)
            c.setInt(R.id.bg, "setImageAlpha", op * 255 / 100)
            val main = if (dark) 0xFFFFFFFF.toInt() else 0xFF111827.toInt()
            val soft = if (dark) 0xFF9AA6BD.toInt() else 0xFF5B6678.toInt()
            c.setTextColor(R.id.title, main)
            c.setTextColor(R.id.refresh, main)
            c.setTextColor(R.id.sub, soft)
            c.setTextColor(R.id.more, soft)
            c.setTextColor(R.id.empty, if (dark) 0xFFC5CEDF.toInt() else 0xFF3B4658.toInt())
            val rowBg = if (dark) R.drawable.row_dark else R.drawable.row_light
            c.setInt(R.id.refresh, "setBackgroundResource", rowBg)
            for (i in ROWS.indices) {
                c.setInt(ROWS[i], "setBackgroundResource", rowBg)
                c.setTextColor(NAMES[i], main)
                c.setTextColor(TIMES[i], main)
                c.setTextColor(SITES[i], soft)
            }
        }

        fun redraw(ctx: Context) {
            val sp = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE)
            val last = sp.getString("last", null)
            val v = base(ctx)
            if (last != null) draw(ctx, v, last, sp.getLong("lastTs", 0L)) else v.setTextViewText(R.id.title, "TileBuild")
            push(ctx, v)
        }

        private fun fail(ctx: Context, msg: String) {
            val v = base(ctx)
            v.setTextViewText(R.id.sub, msg)
            val old = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).getString("last", null)
            if (old == null) {
                v.setTextViewText(R.id.title, "TileBuild")
                v.setViewVisibility(R.id.empty, View.VISIBLE)
                v.setTextViewText(R.id.empty, "Откройте приложение TileBuild один раз и войдите в аккаунт, и виджет подключится.")
                for (r in ROWS) v.setViewVisibility(r, View.GONE)
                v.setViewVisibility(R.id.more, View.GONE)
            } else {
                draw(ctx, v, old, null)
                v.setTextViewText(R.id.sub, msg + " · данные на " + hhmm(ctx, ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).getLong("lastTs", 0L)))
            }
            push(ctx, v)
        }

        private fun draw(ctx: Context, v: RemoteViews, json: String, upd: Long?) {
            val now = System.currentTimeMillis()
            val a = JSONArray(json)
            val n = a.length()
            v.setTextViewText(R.id.title, if (n == 0) "Сейчас никто не на смене" else "На смене: $n")
            v.setViewVisibility(R.id.empty, if (n == 0) View.VISIBLE else View.GONE)
            v.setTextViewText(R.id.empty, "✓  Все смены закрыты")
            if (upd != null) v.setTextViewText(R.id.sub, "обновлено " + hhmm(ctx, upd))
            for (i in ROWS.indices) {
                if (i < n && !(i == ROWS.size - 1 && n > ROWS.size)) {
                    val o = a.getJSONObject(i)
                    val out = o.optLong("out", 0L)
                    v.setViewVisibility(ROWS[i], View.VISIBLE)
                    v.setTextViewText(NAMES[i], o.getString("name"))
                    v.setTextViewText(SITES[i], o.getString("site"))
                    v.setTextViewText(TIMES[i], dur(now - o.getLong("start")))
                    v.setTextColor(DOTS[i], if (out > 0) 0xFFF5A524.toInt() else 0xFF2EBD6B.toInt())
                    if (out > 0) {
                        v.setViewVisibility(WARNS[i], View.VISIBLE)
                        v.setTextViewText(WARNS[i], "вне объекта " + dur(now - out))
                    } else v.setViewVisibility(WARNS[i], View.GONE)
                } else v.setViewVisibility(ROWS[i], View.GONE)
            }
            if (n > ROWS.size) {
                v.setViewVisibility(R.id.more, View.VISIBLE)
                v.setTextViewText(R.id.more, "и ещё " + (n - (ROWS.size - 1)))
            } else v.setViewVisibility(R.id.more, View.GONE)
        }

        fun update(ctx: Context) {
            try { Updater.maybeCheck(ctx) } catch (e: Throwable) {}
            val a = readAuth(ctx)
            if (a == null) { fail(ctx, ""); return }
            val rows = load(a)
            if (rows == null) { fail(ctx, "Не удалось обновить"); return }
            val arr = JSONArray()
            for (r in rows) arr.put(JSONObject().put("name", r.name).put("site", r.site).put("start", r.start).put("out", r.outSince))
            val now = System.currentTimeMillis()
            ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).edit().putString("last", arr.toString()).putLong("lastTs", now).apply()
            val v = base(ctx)
            draw(ctx, v, arr.toString(), now)
            push(ctx, v)
        }
    }

    override fun onEnabled(ctx: Context) { arm(ctx) }

    override fun onDisabled(ctx: Context) { disarm(ctx) }

    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) {
        arm(ctx)
        // Сразу показываем последние данные, потом обновляем из сети
        val v = base(ctx)
        val sp = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE)
        val last = sp.getString("last", null)
        if (last != null) { draw(ctx, v, last, sp.getLong("lastTs", 0L)) } else { v.setTextViewText(R.id.title, "TileBuild"); v.setTextViewText(R.id.sub, "загрузка…") }
        for (id in ids) { val c = RemoteViews(v); style(ctx, c, id); m.updateAppWidget(id, c) }
        val pend = goAsync()
        refreshAsync(ctx) { pend.finish() }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACT_REFRESH) {
            val pend = goAsync()
            refreshAsync(ctx) { pend.finish() }
            return
        }
        super.onReceive(ctx, intent)
    }
}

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
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + EVERY, EVERY, pi(ctx, 1, i))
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
                try { update(app) } catch (e: Throwable) { try { redraw(app, W.t(app, "Нет связи", "Немає зв’язку")) } catch (x: Throwable) {} }
                done?.invoke()
            }
        }

        // ---------- сеть ----------

        private class Auth(val apiKey: String, val project: String, val refresh: String, val base: String)

        private fun readAuth(ctx: Context): Auth? {
            val s = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).getString("auth", null) ?: return null
            return try {
                val j = JSONObject(s)
                Auth(j.getString("apiKey"), j.getString("projectId"), j.getString("refresh"), j.optString("base").trimEnd('/'))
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

        private fun fs(a: Auth, p: String) = "https://firestore.googleapis.com/v1/projects/" + a.project + "/databases/(default)/documents" + (if (a.base.isEmpty()) "" else "/" + a.base) + p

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

            // Открытые смены: 20 часов, дольше (до 4 суток) — если подтверждено, что человек ещё работает
            val q = JSONObject().put(
                "structuredQuery", JSONObject()
                    .put("from", JSONArray().put(JSONObject().put("collectionId", "checkins")))
                    .put("where", JSONObject().put("fieldFilter", JSONObject()
                        .put("field", JSONObject().put("fieldPath", "ts"))
                        .put("op", "GREATER_THAN_OR_EQUAL")
                        .put("value", JSONObject().put("integerValue", (now - 96L * 3600000L).toString()))))
                    .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "ts")).put("direction", "ASCENDING")))
                    .put("limit", 1000)
            )
            val r = http("POST", fs(a, ":runQuery"), tk, q.toString())
            if (r.first != 200) return null
            val open = ArrayList<JSONObject>()
            val arr = JSONArray(r.second)
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i).optJSONObject("document") ?: continue
                val f = d.optJSONObject("fields") ?: continue
                if (f.has("outAt")) continue
                if (now - maxOf(num(f, "ts"), num(f, "cont")) > 20L * 3600000L) continue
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

        fun dur(ctx: Context, ms: Long): String {
            val m = (ms / 60000L).coerceAtLeast(0L)
            val hh = W.t(ctx, " ч ", " год "); val mm = W.t(ctx, " м", " хв")
            return if (m >= 60) (m / 60).toString() + hh + (m % 60).toString().padStart(2, '0') + mm else m.toString() + W.t(ctx, " мин", " хв")
        }

        private fun hhmm(ctx: Context, t: Long): String =
            android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(t))

        // ---------- отображение ----------

        private fun sp(ctx: Context) = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE)
        private fun last(ctx: Context): JSONArray? = try { sp(ctx).getString("last", null)?.let { JSONArray(it) } } catch (e: Throwable) { null }

        /** Человек на смене: значок, объект и начало, сколько отработал, полоса за сегодня. */
        fun person(ctx: Context, k: W.Look, o: JSONObject, wDp: Int, withBar: Boolean): RemoteViews {
            val now = System.currentTimeMillis()
            val start = o.getLong("start"); val out = o.optLong("out", 0L)
            val nowM = W.mins(now).toFloat(); val zero = now - (nowM * 60000L).toLong() - now % 60000L
            fun m(t: Long) = if (t < zero) 0f else W.mins(t).toFloat()
            val from = (if (start < zero) java.text.SimpleDateFormat("dd.MM ", java.util.Locale.US).format(java.util.Date(start)) else "") + hhmm(ctx, start)
            val sub = if (out > 0) W.t(ctx, "Вне объекта ", "Поза об’єктом ") + dur(ctx, now - out) + " · " + o.getString("site")
                else o.getString("site") + W.t(ctx, " · с ", " · з ") + from
            val bar: ((W.Look) -> android.graphics.Bitmap)? = if (!withBar) null else { q -> W.bar(ctx, q, wDp, q.off,
                listOf(W.Seg(m(start), nowM, W.AMBER)) + (if (out > 0) listOf(W.Seg(m(out), nowM, W.RED)) else emptyList()), nowM.toInt()) }
            return W.row(ctx, k, R.drawable.ic_person, if (out > 0) 2 else 1, o.getString("name"), sub, dur(ctx, now - start), bar)
        }

        /** Вид целиком. inline — строки прямо внутри (для предпросмотра), иначе прокручиваемый список. */
        fun render(ctx: Context, k: W.Look, wDp: Int, rows: JSONArray?, ts: Long, msg: String?, inline: Boolean = false): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_tb)
            W.back(ctx, v, k)
            val n = rows?.length() ?: 0
            val upd = if (rows == null) "" else if (msg.isNullOrEmpty()) W.t(ctx, "обновлено ", "оновлено ") + hhmm(ctx, ts)
                else msg + W.t(ctx, " · данные на ", " · дані на ") + hhmm(ctx, ts)
            W.tint(v, R.id.refresh, k) { it.soft }
            v.removeAllViews(R.id.box)
            v.setViewVisibility(R.id.head, if (n == 0) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.list, if (n == 0 || inline) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.box, if (n == 0 || inline) View.VISIBLE else View.GONE)
            if (n > 0) {
                v.setTextViewText(R.id.title, W.t(ctx, "На смене: ", "На зміні: ") + n); W.color(v, R.id.title, k) { it.main }
                v.setTextViewText(R.id.sub, upd); W.color(v, R.id.sub, k) { it.soft }
                if (inline) for (i in 0 until n) v.addView(R.id.box, person(ctx, k, rows!!.getJSONObject(i), wDp - 28, true))
            } else if (rows == null) {
                val r = W.row(ctx, k, R.drawable.ic_person, 0, "TileBuild", if (!msg.isNullOrEmpty()) msg else W.t(ctx, "Откройте приложение и войдите в аккаунт", "Відкрийте застосунок і увійдіть в акаунт"))
                r.setInt(R.id.l_sub, "setMaxLines", 2); v.addView(R.id.box, r)
            } else v.addView(R.id.box, W.row(ctx, k, R.drawable.ic_person, 0, W.t(ctx, "Никто не на смене", "Нікого немає на зміні"), upd))
            return v
        }

        private fun show(ctx: Context, m: AppWidgetManager, all: IntArray, msg: String?) {
            val rows = last(ctx); val ts = sp(ctx).getLong("lastTs", 0L)
            val fl = PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), fl or PendingIntent.FLAG_IMMUTABLE)
            for (id in all) {
                val v = render(ctx, W.look(ctx, id), W.size(ctx, m, id).first, rows, ts, msg)
                v.setOnClickPendingIntent(R.id.body, open)
                v.setOnClickPendingIntent(R.id.refresh, pi(ctx, 3, Intent(ctx, TeamWidget::class.java).setAction(ACT_REFRESH).putExtra("manual", true)))
                val si = Intent(ctx, TeamListService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                si.data = android.net.Uri.parse("tbw://list/$id")
                v.setRemoteAdapter(R.id.list, si)
                v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(ctx, 4, Intent(ctx, MainActivity::class.java),
                    fl or (if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)))
                m.updateAppWidget(id, v)
            }
            if (all.isNotEmpty()) m.notifyAppWidgetViewDataChanged(all, R.id.list)
        }

        fun redraw(ctx: Context, msg: String? = null) { show(ctx, AppWidgetManager.getInstance(ctx), ids(ctx), msg) }

        fun update(ctx: Context) {
            try { Updater.maybeCheck(ctx) } catch (e: Throwable) {}
            val a = readAuth(ctx)
            if (a == null) { redraw(ctx); return }
            val rows = load(a)
            if (rows == null) { redraw(ctx, W.t(ctx, "Не удалось обновить", "Не вдалося оновити")); return }
            val arr = JSONArray()
            for (r in rows) arr.put(JSONObject().put("name", r.name).put("site", r.site).put("start", r.start).put("out", r.outSince))
            sp(ctx).edit().putString("last", arr.toString()).putLong("lastTs", System.currentTimeMillis()).apply()
            redraw(ctx)
        }
    }

    override fun onEnabled(ctx: Context) { arm(ctx); WidgetWorker.schedule(ctx) }

    override fun onDisabled(ctx: Context) { disarm(ctx); WidgetWorker.cancel(ctx) }

    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) {
        arm(ctx)
        WidgetWorker.schedule(ctx)
        // Сразу показываем последние данные, потом обновляем из сети
        try { show(ctx, m, ids, if (last(ctx) == null) W.t(ctx, "Загружаю…", "Завантажую…") else null) } catch (e: Throwable) {}
        val pend = goAsync()
        refreshAsync(ctx) { pend.finish() }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { W.forget(ctx, ids) }

    override fun onAppWidgetOptionsChanged(ctx: Context, m: AppWidgetManager, id: Int, o: android.os.Bundle) {
        try { show(ctx, m, intArrayOf(id), null) } catch (e: Throwable) {}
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

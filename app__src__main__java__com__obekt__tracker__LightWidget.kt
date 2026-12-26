package com.obekt.tracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/** Виджет «График света»: есть ли свет по графику, до скольких, и полоса на сегодня. Адреса берутся из приложения. */
class LightWidget : AppWidgetProvider() {

    companion object {
        const val ACT = "com.obekt.tracker.LIGHT_REFRESH"
        private const val EVERY = 10 * 60 * 1000L
        private val KYIV: TimeZone get() = TimeZone.getTimeZone("Europe/Kiev")

        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, LightWidget::class.java))

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("tbl", Context.MODE_PRIVATE)
        private fun imm() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private fun tick(ctx: Context, code: Int) =
            PendingIntent.getBroadcast(ctx, code, Intent(ctx, LightWidget::class.java).setAction(ACT), imm())

        fun arm(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + EVERY, EVERY, tick(ctx, 21))
        }

        fun refreshAsync(ctx: Context, done: (() -> Unit)?) {
            val app = ctx.applicationContext
            thread {
                try { load(app) } catch (e: Throwable) { prefs(app).edit().putString("msg", if (prefs(app).getString("doc", null) == null) W.t(app, "Нет связи", "Немає зв’язку") else null).apply() }
                try { draw(app) } catch (e: Throwable) {}
                done?.invoke()
            }
        }

        // ---------- сеть ----------

        private fun http(method: String, url: String, tk: String?, body: String?): Pair<Int, String> {
            val h = URL(url).openConnection() as HttpURLConnection
            h.requestMethod = method; h.connectTimeout = 15000; h.readTimeout = 20000
            h.setRequestProperty("Referer", TeamWidget.REF)
            if (tk != null) h.setRequestProperty("Authorization", "Bearer $tk")
            if (body != null) {
                h.doOutput = true
                h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                h.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = h.responseCode
            val s = (if (code in 200..299) h.inputStream else h.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return Pair(code, s)
        }

        /** Значение Firestore REST в обычный JSON. */
        private fun dec(v: JSONObject): Any? {
            val k = v.keys().let { if (it.hasNext()) it.next() else return null }
            return when (k) {
                "mapValue" -> fields(v.getJSONObject(k).optJSONObject("fields"))
                "arrayValue" -> JSONArray().also { a ->
                    val s = v.getJSONObject(k).optJSONArray("values")
                    if (s != null) for (i in 0 until s.length()) a.put(dec(s.getJSONObject(i)))
                }
                "nullValue" -> null
                else -> v.get(k)
            }
        }

        private fun fields(f: JSONObject?): JSONObject {
            val o = JSONObject()
            f?.keys()?.forEach { o.put(it, dec(f.getJSONObject(it))) }
            return o
        }

        private fun load(ctx: Context) {
            val ed = prefs(ctx).edit()
            val s = ctx.getSharedPreferences("tbw", Context.MODE_PRIVATE).getString("auth", null)
            if (s == null) { ed.remove("doc").putString("msg", W.t(ctx, "Откройте TileBuild и войдите в аккаунт", "Відкрийте TileBuild і увійдіть в акаунт")).apply(); return }
            val a = JSONObject(s)
            val t = http("POST", "https://securetoken.googleapis.com/v1/token?key=" + a.getString("apiKey"), null,
                "grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(a.getString("refresh"), "UTF-8"))
            if (t.first != 200) throw Exception("token")
            val j = JSONObject(t.second)
            val r = http("GET", "https://firestore.googleapis.com/v1/projects/" + a.getString("projectId") +
                "/databases/(default)/documents/" + a.optString("base") + "light/" + j.getString("user_id"), j.getString("id_token"), null)
            when (r.first) {
                200 -> ed.putString("doc", fields(JSONObject(r.second).optJSONObject("fields")).toString()).putLong("ts", System.currentTimeMillis()).remove("msg").apply()
                403 -> ed.remove("doc").putString("msg", W.t(ctx, "График света виден только владельцу", "Графік світла бачить лише власник")).apply()
                404 -> ed.remove("doc").putString("msg", W.t(ctx, "Добавьте адрес в приложении", "Додайте адресу в застосунку")).apply()
                else -> throw Exception("http " + r.first)
            }
        }

        // ---------- отображение ----------

        private fun day(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).also { it.timeZone = KYIV }.format(Date(t))
        private fun hm(i: Int) = String.format(Locale.US, "%02d:%s", (i / 2) % 24, if (i % 2 == 1) "30" else "00")

        private class St(val title: String, val sub: String, val color: Int)

        private fun state(ctx: Context, d: JSONObject?, name: String): St {
            fun t(ru: String, uk: String) = W.t(ctx, ru, uk)
            val now = System.currentTimeMillis()
            if (d == null || d.optString("g").isEmpty()) return St(t("Нет графика", "Немає графіка"), name, 0)
            if (d.optBoolean("em")) return St(t("Экстренные отключения", "Екстрені відключення"), name + t(" · график не действует", " · графік не діє"), 2)
            val days = d.optJSONObject("days")
            val s = (days?.optString(day(now)).orEmpty().ifEmpty { "x".repeat(48) }) + days?.optString(day(now + 86400000L)).orEmpty()
            val i = W.mins(now, KYIV) / 30
            val c = s[i]
            var e = i; while (e < s.length && s[e] == c) e++
            val known = e < s.length && s[e] != 'x'
            val till = if (known) " до " + hm(e) else ""
            var next = name
            if (known && (c == '1' || c == '0')) {
                val n = s[e]; var z = e; while (z < s.length && s[z] == n) z++
                val z1 = if (z < s.length && s[z] != 'x') " до " + hm(z) else ""
                next += t(" · потом ", " · потім ") + (if (n == '0') t("нет", "немає") else if (n == '1') t("есть", "є") else t("возможно отключение", "можливе відключення")) + z1
            }
            return when (c) {
                '0' -> St(t("Света нет", "Світла немає") + till, next, 0)
                '1' -> St(t("Свет есть", "Світло є") + till, next, 1)
                '2' -> St(t("Возможно отключение", "Можливе відключення") + till, name, 1)
                else -> St(t("Графика на сегодня нет", "Графіка на сьогодні немає"), name, 0)
            }
        }

        private fun bar(ctx: Context, s: String, k: W.Look, wDp: Int, now: Int): Bitmap =
            W.bar(ctx, k, wDp, k.none, ArrayList<W.Seg>().also { l ->
                var i = 0
                while (i < 48) {
                    var e = i; while (e < 48 && s[e] == s[i]) e++
                    if (s[i] != 'x') l.add(W.Seg(i * 30f, e * 30f, when (s[i]) { '1' -> W.AMBER; '0' -> k.off; else -> k.maybe }))
                    i = e
                }
            }, now)

        /** Завтрашние отключения словами: «Завтра нет света 08:00–12:00, 16:00–20:00». */
        private fun tomorrow(ctx: Context, s: String): String {
            val a = ArrayList<String>(); var i = 0
            while (i < 48) { if (s[i] == '0') { var e = i; while (e < 48 && s[e] == '0') e++; a.add(hm(i) + "–" + (if (e == 48) "24:00" else hm(e))); i = e } else i++ }
            return if (a.isEmpty()) W.t(ctx, "Завтра без отключений", "Завтра без відключень") else W.t(ctx, "Завтра нет ", "Завтра немає ") + a.joinToString(", ")
        }

        fun nameOf(a: JSONObject): String =
            a.optString("name").ifEmpty { listOf(a.optJSONObject("street")?.optString("n").orEmpty(), a.optJSONObject("house")?.optString("n").orEmpty()).filter { it.isNotEmpty() }.joinToString(", ") }

        fun doc(ctx: Context): JSONObject? = try { prefs(ctx).getString("doc", null)?.let { JSONObject(it) } } catch (e: Throwable) { null }

        fun draw(ctx: Context) { val m = AppWidgetManager.getInstance(ctx); for (id in ids(ctx)) m.updateAppWidget(id, view(ctx, m, id)) }

        private fun view(ctx: Context, m: AppWidgetManager, id: Int): RemoteViews {
            val (w, h) = W.size(ctx, m, id)
            val v = render(ctx, W.look(ctx, id), w, h, doc(ctx), prefs(ctx).getString("msg", null))
            v.setOnClickPendingIntent(R.id.l_root, PendingIntent.getActivity(ctx, 22, Intent(ctx, MainActivity::class.java), imm()))
            return v
        }

        fun render(ctx: Context, k: W.Look, wd: Int, hd: Int, doc: JSONObject?, msg: String?): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_light)
            W.back(ctx, v, k)
            v.removeAllViews(R.id.l_rows)
            val all = doc?.optJSONArray("list"); val data = doc?.optJSONObject("d")
            val every = if (all == null) emptyList() else (0 until all.length()).map { all.getJSONObject(it) }
            val list = every.filter { it.optString("id") !in k.hide }.ifEmpty { every }
            if (list.isEmpty()) {
                val add = W.t(ctx, "Добавьте адрес в приложении", "Додайте адресу в застосунку")
                v.addView(R.id.l_rows, W.row(ctx, k, R.drawable.ic_bolt, 0, W.t(ctx, "График света", "Графік світла"), msg ?: (if (doc == null) W.t(ctx, "Загружаю…", "Завантажую…") else add)))
                return v
            }
            val now = System.currentTimeMillis(); val room = hd - 16
            val show = list.take((room / 84).coerceIn(1, 4))
            fun days(a: JSONObject, t: Long): String? {
                val d = data?.optJSONObject(a.optString("id"))
                if (d == null || d.optBoolean("em")) return null
                val s = d.optJSONObject("days")?.optString(day(t)).orEmpty()
                return if (s.length == 48) s else null
            }
            val tm = show.map { days(it, now + 86400000L)?.takeIf { s -> s.any { c -> c != 'x' } } }
            val next = k.next && room >= show.size * 84 + tm.count { it != null } * 58
            show.forEachIndexed { i, a ->
                val st = state(ctx, data?.optJSONObject(a.optString("id")), nameOf(a))
                val r = W.row(ctx, k, R.drawable.ic_bolt, st.color, st.title, st.sub, null, days(a, now)?.let { s -> { q: W.Look -> bar(ctx, s, q, wd - 28, W.mins(now, KYIV)) } })
                val z = tm[i]
                if (next && z != null) {
                    r.setViewVisibility(R.id.l_next, android.view.View.VISIBLE); r.setTextViewText(R.id.l_next, tomorrow(ctx, z)); W.color(r, R.id.l_next, k) { it.soft }
                    r.setViewVisibility(R.id.l_bar2, android.view.View.VISIBLE); W.pic(r, R.id.l_bar2, k) { q -> bar(ctx, z, q, wd - 28, -1) }
                }
                v.addView(R.id.l_rows, r)
            }
            return v
        }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { W.forget(ctx, ids) }

    override fun onEnabled(ctx: Context) { arm(ctx) }

    override fun onDisabled(ctx: Context) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(tick(ctx, 21))
    }

    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) {
        arm(ctx)
        try { draw(ctx) } catch (e: Throwable) {}
        val p = goAsync(); refreshAsync(ctx) { p.finish() }
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, m: AppWidgetManager, id: Int, o: Bundle) {
        try { m.updateAppWidget(id, view(ctx, m, id)) } catch (e: Throwable) {}
    }

    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == ACT) { val p = goAsync(); refreshAsync(ctx) { p.finish() }; return }
        super.onReceive(ctx, i)
    }
}

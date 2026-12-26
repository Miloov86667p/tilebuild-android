package com.obekt.tracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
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
                try { load(app) } catch (e: Throwable) { prefs(app).edit().putString("msg", if (prefs(app).getString("doc", null) == null) "Нет связи" else null).apply() }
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
            if (s == null) { ed.remove("doc").putString("msg", "Откройте TileBuild и войдите в аккаунт").apply(); return }
            val a = JSONObject(s)
            val t = http("POST", "https://securetoken.googleapis.com/v1/token?key=" + a.getString("apiKey"), null,
                "grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(a.getString("refresh"), "UTF-8"))
            if (t.first != 200) throw Exception("token")
            val j = JSONObject(t.second)
            val r = http("GET", "https://firestore.googleapis.com/v1/projects/" + a.getString("projectId") +
                "/databases/(default)/documents/light/" + j.getString("user_id"), j.getString("id_token"), null)
            when (r.first) {
                200 -> ed.putString("doc", fields(JSONObject(r.second).optJSONObject("fields")).toString()).putLong("ts", System.currentTimeMillis()).remove("msg").apply()
                403 -> ed.remove("doc").putString("msg", "График света виден только владельцу").apply()
                404 -> ed.remove("doc").putString("msg", "Добавьте адрес в приложении").apply()
                else -> throw Exception("http " + r.first)
            }
        }

        // ---------- отображение ----------

        private fun day(t: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).also { it.timeZone = KYIV }.format(Date(t))
        private fun mins(t: Long): Int { val c = Calendar.getInstance(KYIV); c.timeInMillis = t; return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) }
        private fun hm(i: Int) = String.format(Locale.US, "%02d:%s", (i / 2) % 24, if (i % 2 == 1) "30" else "00")

        private class St(val title: String, val sub: String, val color: Int)

        private fun state(d: JSONObject?, name: String): St {
            val now = System.currentTimeMillis()
            if (d == null || d.optString("g").isEmpty()) return St("Нет графика", name, 0)
            if (d.optBoolean("em")) return St("Экстренные отключения", "$name · график не действует", 2)
            val days = d.optJSONObject("days")
            val s = (days?.optString(day(now)).orEmpty().ifEmpty { "x".repeat(48) }) + days?.optString(day(now + 86400000L)).orEmpty()
            val i = mins(now) / 30
            val c = s[i]
            var e = i; while (e < s.length && s[e] == c) e++
            val known = e < s.length && s[e] != 'x'
            val till = if (known) " до " + hm(e) else ""
            var next = name
            if (known && (c == '1' || c == '0')) {
                val n = s[e]; var z = e; while (z < s.length && s[z] == n) z++
                val z1 = if (z < s.length && s[z] != 'x') " до " + hm(z) else ""
                next += " · потом " + (if (n == '0') "нет" else if (n == '1') "есть" else "возможно отключение") + z1
            }
            return when (c) {
                '0' -> St("Света нет$till", next, 0)
                '1' -> St("Свет есть$till", next, 1)
                '2' -> St("Возможно отключение$till", name, 1)
                else -> St("Графика на сегодня нет", name, 0)
            }
        }

        private fun bar(ctx: Context, s: String, dark: Boolean, wDp: Int): Bitmap {
            val k = ctx.resources.displayMetrics.density.coerceAtMost(3f)
            val w = (wDp * k).toInt().coerceIn(200, 1200); val h = (34 * k).toInt()
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val top = 3 * k; val bot = 17 * k
            c.save()
            c.clipPath(Path().apply { addRoundRect(RectF(0f, top, w.toFloat(), bot), 5 * k, 5 * k, Path.Direction.CW) })
            val off = if (dark) 0xFF4A4B50.toInt() else 0xFFC6C2BB.toInt()
            for (i in 0 until 48) {
                val x0 = w * i / 48f; val x1 = w * (i + 1) / 48f
                p.color = when (s[i]) { '1' -> 0xFFF5B62E.toInt(); '0' -> off; '2' -> 0xFFA88037.toInt(); else -> if (dark) 0xFF26272B.toInt() else 0xFFE7E3DC.toInt() }
                c.drawRect(x0, top, x1 + 0.7f, bot, p)
            }
            c.restore()
            val x = w * mins(System.currentTimeMillis()) / 1440f
            p.color = if (dark) 0xFF151518.toInt() else 0xFFFFFFFF.toInt()
            c.drawRoundRect(RectF(x - 3.2f * k, 0f, x + 3.2f * k, 20 * k), 3 * k, 3 * k, p)
            p.color = if (dark) 0xFFFFFFFF.toInt() else 0xFF1A1714.toInt()
            c.drawRoundRect(RectF(x - 1.4f * k, 0.8f * k, x + 1.4f * k, 19.2f * k), 1.4f * k, 1.4f * k, p)
            p.color = if (dark) 0xFF9A9BA3.toInt() else 0xFF6F6A62.toInt(); p.textSize = 10.5f * k
            for (t in 0..24 step 6) {
                p.textAlign = if (t == 0) Paint.Align.LEFT else if (t == 24) Paint.Align.RIGHT else Paint.Align.CENTER
                c.drawText(t.toString(), w * t / 24f, 31 * k, p)
            }
            return b
        }

        fun draw(ctx: Context) { val m = AppWidgetManager.getInstance(ctx); for (id in ids(ctx)) m.updateAppWidget(id, view(ctx, m, id)) }

        private fun view(ctx: Context, m: AppWidgetManager, id: Int): RemoteViews {
            val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val main = if (dark) 0xFFFFFFFF.toInt() else 0xFF1A1714.toInt()
            val soft = if (dark) 0xFFA3A4AC.toInt() else 0xFF6F6A62.toInt()
            val o: Bundle = m.getAppWidgetOptions(id)
            val port = ctx.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
            val wd = o.getInt(if (port) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300).coerceAtLeast(110)
            val hd = o.getInt(if (port) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            val v = RemoteViews(ctx.packageName, R.layout.widget_light)
            v.setInt(R.id.l_root, "setBackgroundResource", if (dark) R.drawable.light_bg_dark else R.drawable.light_bg_light)
            v.setOnClickPendingIntent(R.id.l_root, PendingIntent.getActivity(ctx, 22, Intent(ctx, MainActivity::class.java), imm()))
            v.removeAllViews(R.id.l_rows)
            val sp = prefs(ctx); val doc = sp.getString("doc", null)?.let { JSONObject(it) }
            val list = doc?.optJSONArray("list"); val data = doc?.optJSONObject("d")
            fun row(st: St, s: String?) {
                val r = RemoteViews(ctx.packageName, R.layout.widget_light_row)
                r.setTextViewText(R.id.l_title, st.title); r.setTextColor(R.id.l_title, main)
                r.setTextViewText(R.id.l_sub, st.sub); r.setTextColor(R.id.l_sub, soft)
                r.setInt(R.id.l_icon, "setBackgroundResource", if (st.color == 1) R.drawable.light_on else if (st.color == 2) R.drawable.light_bad else R.drawable.light_off)
                r.setInt(R.id.l_icon, "setColorFilter", if (st.color == 1) 0xFF231800.toInt() else 0xFFFFFFFF.toInt())
                if (s != null) { r.setImageViewBitmap(R.id.l_bar, bar(ctx, s, dark, wd - 28)); r.setViewVisibility(R.id.l_bar, android.view.View.VISIBLE) }
                else r.setViewVisibility(R.id.l_bar, android.view.View.GONE)
                v.addView(R.id.l_rows, r)
            }
            if (list == null || list.length() == 0) {
                row(St("График света", sp.getString("msg", null) ?: (if (doc == null) "Загружаю…" else "Добавьте адрес в приложении"), 0), null)
                return v
            }
            val n = ((hd - 16) / 84).coerceIn(1, 4)
            for (i in 0 until minOf(n, list.length())) {
                val a = list.getJSONObject(i); val d = data?.optJSONObject(a.optString("id"))
                val name = a.optString("name").ifEmpty { listOf(a.optJSONObject("street")?.optString("n").orEmpty(), a.optJSONObject("house")?.optString("n").orEmpty()).filter { it.isNotEmpty() }.joinToString(", ") }
                val s = d?.optJSONObject("days")?.optString(day(System.currentTimeMillis())).orEmpty()
                row(state(d, name), if (s.length == 48 && d?.optBoolean("em") != true) s else null)
            }
            return v
        }
    }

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

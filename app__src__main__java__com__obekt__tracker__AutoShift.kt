package com.obekt.tracker

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * Автоматическая смена. Телефон сам следит, рядом ли объект: эта проверка остаётся в телефоне,
 * место никуда не отправляется, пока смена не началась. Человек пробыл на объекте 3 минуты —
 * смена начинается сама («auto») или телефон предлагает начать её кнопкой («ask»).
 */
object AutoShift {
    const val CH = "tb_auto"
    const val NID = 91
    private const val KEY = "auto"
    private const val REF = "https://tilebuild.web.app/"
    const val DWELL = 180000
    const val PAUSE = 30 * 60000L          // после завершения смены на объекте не начинаем её снова сразу

    fun prefs(c: Context) = c.getSharedPreferences("tb", Context.MODE_PRIVATE)
    fun cfg(c: Context): JSONObject? = try { prefs(c).getString(KEY, null)?.let { JSONObject(it) }?.takeIf { it.optString("mode") in listOf("auto", "ask") } } catch (e: Throwable) { null }

    fun has(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun canBackground(c: Context) = has(c, Manifest.permission.ACCESS_FINE_LOCATION) && (Build.VERSION.SDK_INT < 29 || has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    fun save(c: Context, json: String) {
        val j = JSONObject(json)
        val e = prefs(c).edit()
        if (j.optString("mode").isEmpty()) e.remove(KEY) else e.putString(KEY, json)
        e.apply()
        apply(c)
    }

    private fun intent(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 7, Intent(c, GeoReceiver::class.java).setAction("tb.geo"),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))

    /** Заново расставить границы объектов: после смены списка, перезагрузки телефона и обновления приложения */
    @SuppressLint("MissingPermission")
    fun apply(c: Context) {
        val g = try { LocationServices.getGeofencingClient(c) } catch (e: Throwable) { return }
        val j = cfg(c)
        if (j == null || !canBackground(c)) { try { g.removeGeofences(intent(c)) } catch (e: Throwable) {}; return }
        val l = fences(j)
        if (l.isEmpty()) { try { g.removeGeofences(intent(c)) } catch (e: Throwable) {}; return }
        val r = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_DWELL).addGeofences(l).build()
        try { g.removeGeofences(intent(c)).addOnCompleteListener { try { g.addGeofences(r, intent(c)) } catch (e: Throwable) {} } } catch (e: Throwable) {}
    }

    fun fences(j: JSONObject): List<Geofence> {
        val a = j.optJSONArray("sites") ?: JSONArray()
        return (0 until minOf(a.length(), 95)).mapNotNull { i ->
            val s = a.getJSONObject(i); val id = s.optString("id")
            if (id.isEmpty() || !s.has("a")) null
            else Geofence.Builder().setRequestId(id).setCircularRegion(s.getDouble("a"), s.getDouble("o"), s.optDouble("r", 150.0).coerceIn(100.0, 5000.0).toFloat())
                .setExpirationDuration(Geofence.NEVER_EXPIRE).setTransitionTypes(Geofence.GEOFENCE_TRANSITION_DWELL).setLoiteringDelay(DWELL).setNotificationResponsiveness(60000).build()
        }
    }

    fun site(j: JSONObject, id: String): JSONObject? {
        val a = j.optJSONArray("sites") ?: return null
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("id") == id) return a.getJSONObject(i)
        return null
    }

    // ---------- сеть ----------
    private fun http(m: String, u: String, tk: String?, body: String?, form: Boolean = false): Pair<Int, String> {
        val h = URL(u).openConnection() as HttpURLConnection
        h.requestMethod = m; h.connectTimeout = 15000; h.readTimeout = 15000
        h.setRequestProperty("Referer", REF)
        if (tk != null) h.setRequestProperty("Authorization", "Bearer $tk")
        if (body != null) {
            h.doOutput = true
            h.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json")
            h.outputStream.use { it.write(body.toByteArray()) }
        }
        val c = h.responseCode
        return Pair(c, try { (if (c in 200..299) h.inputStream else h.errorStream)?.bufferedReader()?.readText() ?: "" } catch (e: Throwable) { "" })
    }

    private fun token(j: JSONObject): String? {
        val r = http("POST", "https://securetoken.googleapis.com/v1/token?key=" + j.getString("apiKey"), null, "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(j.getString("refresh"), "UTF-8"), true)
        return if (r.first == 200) JSONObject(r.second).optString("id_token").ifEmpty { null } else null
    }

    private fun root(j: JSONObject) = "https://firestore.googleapis.com/v1/projects/" + j.getString("projectId") + "/databases/(default)/documents"

    /** Можно ли начинать: ответ сервера на «смены за последние 20 часов». true — открытых смен нет и на этом объекте человек только что не закончил */
    fun free(rows: JSONArray, uid: String, siteId: String, now: Long): Boolean {
        for (i in 0 until rows.length()) {
            val f = rows.getJSONObject(i).optJSONObject("document")?.optJSONObject("fields") ?: continue
            if (f.optJSONObject("uid")?.optString("stringValue") != uid) continue
            val out = num(f.optJSONObject("outAt"))
            if (out == 0L) return false
            if (f.optJSONObject("siteId")?.optString("stringValue") == siteId && now - out < PAUSE) return false
        }
        return true
    }

    private fun num(o: JSONObject?): Long = if (o == null) 0L else if (o.has("integerValue")) o.optString("integerValue").toLongOrNull() ?: 0L else o.optDouble("doubleValue", 0.0).toLong()

    fun query(uid: String, now: Long): String = JSONObject().put("structuredQuery", JSONObject()
        .put("from", JSONArray().put(JSONObject().put("collectionId", "checkins")))
        .put("select", JSONObject().put("fields", JSONArray().put(JSONObject().put("fieldPath", "uid")).put(JSONObject().put("fieldPath", "outAt")).put(JSONObject().put("fieldPath", "siteId"))))
        .put("where", JSONObject().put("fieldFilter", JSONObject().put("field", JSONObject().put("fieldPath", "ts")).put("op", "GREATER_THAN").put("value", JSONObject().put("integerValue", (now - 20 * 3600000L).toString()))))).toString()

    fun doc(uid: String, s: JSONObject, la: Double, lo: Double, dist: Int, now: Long): String {
        fun t(v: String) = JSONObject().put("stringValue", v)
        fun n(v: Long) = JSONObject().put("integerValue", v.toString())
        fun d(v: Double) = JSONObject().put("doubleValue", v)
        return JSONObject().put("fields", JSONObject().put("uid", t(uid)).put("siteId", t(s.getString("id"))).put("siteName", t(s.optString("n"))).put("lat", d(la)).put("lng", d(lo)).put("dist", n(dist.toLong())).put("ts", n(now)).put("auto", n(1))).toString()
    }

    /** Человек на объекте. Возвращает: started, asked, busy (смена уже идёт), off, net */
    fun arrived(c: Context, siteId: String, loc: Location?, force: Boolean): String {
        val j = cfg(c) ?: return "off"; val s = site(j, siteId) ?: return "off"
        val now = System.currentTimeMillis(); val uid = j.getString("uid"); val uk = j.optString("lang") == "uk"
        val base = j.optString("base").trimEnd('/')
        val tk = token(j) ?: return "net"
        val q = http("POST", root(j) + (if (base.isEmpty()) "" else "/$base") + ":runQuery", tk, query(uid, now))
        if (q.first != 200) return "net"
        if (!free(JSONArray(q.second), uid, siteId, now)) return "busy"
        if (j.optString("mode") == "ask" && !force) {
            note(c, if (uk) "Ви на об’єкті «" + s.optString("n") + "»" else "Вы на объекте «" + s.optString("n") + "»", if (uk) "Почати зміну?" else "Начать смену?", siteId, if (uk) "Почати зміну" else "Начать смену")
            return "asked"
        }
        val la = loc?.latitude ?: s.getDouble("a"); val lo = loc?.longitude ?: s.getDouble("o")
        val r = FloatArray(1); Location.distanceBetween(la, lo, s.getDouble("a"), s.getDouble("o"), r)
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(20)
        val w = http("POST", root(j) + "/" + (if (base.isEmpty()) "" else "$base/") + "checkins?documentId=$id", tk, doc(uid, s, la, lo, r[0].toInt(), now))
        if (w.first != 200) return "net"
        val tm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(now))
        note(c, (if (uk) "Зміна почалася о " else "Смена началась в ") + tm, s.optString("n"), null, null)
        try {
            TrackService.start(c, JSONObject().put("uid", uid).put("base", j.optString("base")).put("apiKey", j.getString("apiKey")).put("projectId", j.getString("projectId")).put("refresh", j.getString("refresh"))
                .put("cid", id).put("siteId", siteId).put("start", now).put("interval", 300000).put("lat", s.getDouble("a")).put("lng", s.getDouble("o")).put("r", s.optDouble("r", 150.0)).toString())
        } catch (e: Throwable) {}
        MainActivity.inst?.js("window.__auto&&__auto()")
        return "started"
    }

    fun note(c: Context, title: String, text: String, siteId: String?, btn: String?) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, W.t(c, "Автоматическая смена", "Автоматична зміна"), NotificationManager.IMPORTANCE_HIGH))
        val im = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH) else Notification.Builder(c)).setSmallIcon(R.drawable.ic_launcher).setContentTitle(title).setContentText(text).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, 8, Intent(c, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or im))
        if (siteId != null && btn != null) {
            val p = PendingIntent.getBroadcast(c, 9, Intent(c, GeoReceiver::class.java).setAction("tb.go").putExtra("site", siteId), PendingIntent.FLAG_UPDATE_CURRENT or im)
            @Suppress("DEPRECATION") b.addAction(Notification.Action.Builder(R.drawable.ic_launcher, btn, p).build())
        }
        try { nm.notify(NID, b.build()) } catch (e: Throwable) {}
    }
}

/** Телефон сообщил: человек на объекте; или он нажал «Начать смену» в уведомлении; или телефон перезагрузился */
class GeoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        when (i.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> { AutoShift.apply(app); return }
            "tb.go" -> { val s = i.getStringExtra("site") ?: return; (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(AutoShift.NID); run(app, s, null, true); return }
        }
        val e = GeofencingEvent.fromIntent(i) ?: return
        if (e.hasError()) { AutoShift.apply(app); return }
        if (e.geofenceTransition != Geofence.GEOFENCE_TRANSITION_DWELL) return
        // рядом несколько объектов: берём ближайший
        val l = e.triggeringLocation; val j = AutoShift.cfg(app) ?: return; val r = FloatArray(1)
        val id = (e.triggeringGeofences ?: return).map { it.requestId }.minByOrNull { k ->
            val s = AutoShift.site(j, k)
            if (s == null || l == null) Float.MAX_VALUE else { Location.distanceBetween(l.latitude, l.longitude, s.getDouble("a"), s.getDouble("o"), r); r[0] }
        } ?: return
        run(app, id, l, false)
    }

    private fun run(app: Context, site: String, l: Location?, force: Boolean) {
        val p = goAsync()
        thread {
            try {
                var k = 0
                while (k < 3) { val r = try { AutoShift.arrived(app, site, l, force) } catch (e: Throwable) { "net" }; if (r != "net") break; k++; if (k < 3) Thread.sleep(2500) }
            } finally { p.finish() }
        }
    }
}

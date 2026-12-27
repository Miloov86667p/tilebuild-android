package com.obekt.tracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Фоновая передача места на смене. Работает, пока смена открыта, даже если приложение свернуто или закрыто.
 * Раз в несколько минут записывает положение в базу (коллекция loc), а при завершении смены удаляет его.
 */
class TrackService : Service() {

    companion object {
        const val CH = "tb_track"
        const val REF = "https://tilebuild.web.app/"

        fun start(ctx: Context, cfg: String) {
            ctx.getSharedPreferences("tb", Context.MODE_PRIVATE).edit().putString("track", cfg).apply()
            val i = Intent(ctx, TrackService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            try {
                ctx.startService(Intent(ctx, TrackService::class.java).setAction("stop"))
            } catch (e: Throwable) {
                ctx.getSharedPreferences("tb", Context.MODE_PRIVATE).edit().remove("track").apply()
                ctx.stopService(Intent(ctx, TrackService::class.java))
            }
        }
    }

    private var cfg: JSONObject? = null
    private var lm: LocationManager? = null
    private var tok: String? = null
    private var tokExp = 0L
    private var lastSent = 0L

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) { handle(l) }
        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            startFg()
            cleanup()
            return START_NOT_STICKY
        }
        val s = getSharedPreferences("tb", Context.MODE_PRIVATE).getString("track", null)
        if (s == null) {
            startFg()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        try { cfg = JSONObject(s) } catch (e: Throwable) { stopSelf(); return START_NOT_STICKY }
        startFg()
        begin()
        return START_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, W.t(this, "Смена идёт", "Зміна триває"), NotificationManager.IMPORTANCE_LOW))
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(W.t(this, "TileBuild: смена идёт", "TileBuild: зміна триває"))
            .setContentText(W.t(this, "Место передаётся руководителю до завершения смены", "Місце передається керівнику до завершення зміни"))
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(77, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(77, n)
        } catch (e: Throwable) {
            stopSelf()
        }
    }

    private fun stopForegroundCompat() {
        try { stopForeground(true) } catch (e: Throwable) {}
    }

    private fun interval(): Long = (cfg?.optLong("interval", 300000L) ?: 300000L).coerceIn(60000L, 1800000L)

    private fun begin() {
        val m = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm = m
        try {
            m.removeUpdates(listener)
            var best: Location? = null
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (m.isProviderEnabled(p)) {
                    m.requestLocationUpdates(p, interval(), 0f, listener, Looper.getMainLooper())
                    val l = m.getLastKnownLocation(p)
                    if (l != null && (best == null || l.time > best.time)) best = l
                }
            }
            if (best != null && System.currentTimeMillis() - best.time < 120000) handle(best)
        } catch (e: SecurityException) {
            cleanup(false)
        } catch (e: Throwable) {}
    }

    private fun handle(l: Location) {
        val now = System.currentTimeMillis()
        if (now - lastSent < interval() * 6 / 10) return
        lastSent = now
        thread { try { send(l) } catch (e: Throwable) {} }
    }

    private fun docUrl(path: String): String {
        val c = cfg!!
        return "https://firestore.googleapis.com/v1/projects/" + c.getString("projectId") +
            "/databases/(default)/documents/" + c.optString("base") + path
    }

    private fun token(): String? {
        val now = System.currentTimeMillis()
        val t = tok
        if (t != null && now < tokExp) return t
        val c = cfg ?: return null
        val u = URL("https://securetoken.googleapis.com/v1/token?key=" + c.getString("apiKey"))
        val h = u.openConnection() as HttpURLConnection
        h.requestMethod = "POST"
        h.connectTimeout = 15000
        h.readTimeout = 15000
        h.doOutput = true
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        h.setRequestProperty("Referer", REF)
        val body = "grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(c.getString("refresh"), "UTF-8")
        h.outputStream.use { it.write(body.toByteArray()) }
        if (h.responseCode != 200) return null
        val j = JSONObject(h.inputStream.bufferedReader().readText())
        tok = j.getString("id_token")
        tokExp = now + (j.optString("expires_in", "3600").toLongOrNull() ?: 3600L) * 1000L - 120000L
        return tok
    }

    private fun call(method: String, url: String, tk: String, body: String?): Pair<Int, String> {
        fun run(m: String, override: String?): Pair<Int, String> {
            val h = URL(url).openConnection() as HttpURLConnection
            h.requestMethod = m
            h.connectTimeout = 15000
            h.readTimeout = 15000
            h.setRequestProperty("Authorization", "Bearer $tk")
            h.setRequestProperty("Referer", REF)
            if (override != null) h.setRequestProperty("X-HTTP-Method-Override", override)
            if (body != null) {
                h.doOutput = true
                h.setRequestProperty("Content-Type", "application/json")
                h.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = h.responseCode
            val s = try { (if (code in 200..299) h.inputStream else h.errorStream)?.bufferedReader()?.readText() ?: "" } catch (e: Throwable) { "" }
            return Pair(code, s)
        }
        return try { run(method, null) } catch (e: java.net.ProtocolException) { run("POST", method) }
    }

    private fun send(l: Location) {
        val c = cfg ?: return
        val tk = token() ?: return
        val uid = c.getString("uid")
        val cid = c.getString("cid")
        val now = System.currentTimeMillis()

        // Смена закрыта (в том числе с другого телефона) или прошло больше 20 часов: останавливаемся
        val chk = call("GET", docUrl("checkins/$cid"), tk, null)
        if (chk.first == 404 || (chk.first == 200 && chk.second.contains("\"outAt\"")) || now - c.optLong("start", now) > 20L * 3600000L) {
            cleanup()
            return
        }

        val res = FloatArray(1)
        Location.distanceBetween(l.latitude, l.longitude, c.optDouble("lat"), c.optDouble("lng"), res)
        val acc = if (l.hasAccuracy()) l.accuracy.toInt() else 0
        val out = c.has("lat") && res[0] > c.optDouble("r", 100.0) + minOf(acc, 50)

        val sp = getSharedPreferences("tb", Context.MODE_PRIVATE)
        var outTs = 0L
        if (out) {
            outTs = if (sp.getString("outCid", "") == cid) sp.getLong("outTs", 0L) else 0L
            if (outTs == 0L) {
                outTs = now
                sp.edit().putString("outCid", cid).putLong("outTs", outTs).apply()
            }
        } else {
            sp.edit().remove("outCid").remove("outTs").apply()
        }

        val f = JSONObject()
            .put("lat", JSONObject().put("doubleValue", l.latitude))
            .put("lng", JSONObject().put("doubleValue", l.longitude))
            .put("acc", JSONObject().put("integerValue", acc.toString()))
            .put("ts", JSONObject().put("integerValue", now.toString()))
            .put("site", JSONObject().put("stringValue", c.optString("siteId")))
            .put("cid", JSONObject().put("stringValue", cid))
            .put("out", if (out) JSONObject().put("integerValue", outTs.toString()) else JSONObject().put("nullValue", JSONObject.NULL))
        call("PATCH", docUrl("loc/$uid"), tk, JSONObject().put("fields", f).toString())
    }

    private fun cleanup(deleteDoc: Boolean = true) {
        val c = cfg ?: try {
            JSONObject(getSharedPreferences("tb", Context.MODE_PRIVATE).getString("track", "") ?: "")
        } catch (e: Throwable) { null }
        if (cfg == null) cfg = c
        getSharedPreferences("tb", Context.MODE_PRIVATE).edit().remove("track").remove("outCid").remove("outTs").apply()
        try { lm?.removeUpdates(listener) } catch (e: Throwable) {}
        thread {
            try {
                if (deleteDoc && c != null && c.has("uid")) {
                    val tk = token()
                    if (tk != null) call("DELETE", docUrl("loc/" + c.getString("uid")), tk, null)
                }
            } catch (e: Throwable) {}
            stopForegroundCompat()
            stopSelf()
        }
    }

    override fun onDestroy() {
        try { lm?.removeUpdates(listener) } catch (e: Throwable) {}
        super.onDestroy()
    }
}

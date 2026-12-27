package com.obekt.tracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Самообновление приложения: проверяет последнюю сборку на GitHub раз в несколько часов,
 * скачивает и устанавливает поверх. На Android 12+ установка проходит без вопросов,
 * иначе приходит уведомление «Нажмите, чтобы обновить».
 */
object Updater {
    private const val API = "https://api.github.com/repos/Miloov86667p/tilebuild-android/releases/tags/latest"
    private const val EVERY = 3L * 3600000L
    private const val CH = "tb_update2"
    private const val QUIET = 7L * 86400000L
    const val OFFSET = 1000

    @Volatile private var busy = false
    @Volatile var byHand = false   // человек сам нажал «Обновить» в настройках

    fun manual(ctx: Context) { byHand = true; busy = false; MainActivity.updateState("start"); maybeCheck(ctx, true) }

    fun maybeCheck(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences("tbu", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (busy || (!force && now - sp.getLong("last", 0L) < EVERY)) return
        busy = true
        sp.edit().putLong("last", now).apply()
        thread {
            try { check(app) } catch (e: Throwable) { if (byHand) MainActivity.updateState("fail:" + (e.message ?: "нет связи")) } finally { busy = false }
        }
    }

    private fun get(url: String): HttpURLConnection {
        val h = URL(url).openConnection() as HttpURLConnection
        h.connectTimeout = 20000
        h.readTimeout = 60000
        h.instanceFollowRedirects = true
        h.setRequestProperty("User-Agent", "TileBuild-Updater")
        h.setRequestProperty("Accept", "application/vnd.github+json")
        return h
    }

    private fun check(ctx: Context) {
        val h = get(API)
        if (h.responseCode != 200) { if (byHand) MainActivity.updateState("fail:сервер обновлений ответил " + h.responseCode); return }
        val j = JSONObject(h.inputStream.bufferedReader().readText())
        val build = Regex("build\\s+(\\d+)").find(j.optString("name"))?.groupValues?.get(1)?.toIntOrNull() ?: return
        if (build + OFFSET <= BuildConfig.VERSION_CODE) { if (byHand) { byHand = false; MainActivity.updateState("none") }; return }
        val sp = ctx.getSharedPreferences("tbu", Context.MODE_PRIVATE)
        // про эту сборку уже напоминали — не качаем и не напоминаем снова неделю
        if (!byHand && sp.getInt("nb", 0) == build && System.currentTimeMillis() - sp.getLong("nt", 0L) < QUIET) return
        sp.edit().putInt("pb", build).apply()
        val assets = j.optJSONArray("assets") ?: return
        if (assets.length() == 0) return
        val url = assets.getJSONObject(0).getString("browser_download_url")

        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            if (byHand) {
                MainActivity.updateState("allow")
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            sp.edit().putInt("nb", build).putLong("nt", System.currentTimeMillis()).apply()
            notify(
                ctx, W.t(ctx, "Разрешите обновления TileBuild", "Дозвольте оновлення TileBuild"),
                W.t(ctx, "Нажмите и включите «Разрешить из этого источника», дальше приложение будет обновляться само", "Натисніть і ввімкніть «Дозволити з цього джерела», далі застосунок оновлюватиметься сам"),
                PendingIntent.getActivity(
                    ctx, 11, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)),
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
                )
            )
            return
        }

        val f = File(ctx.cacheDir, "update.apk")
        val d = get(url)
        if (d.responseCode != 200) return
        d.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        if (f.length() < 500000L) { f.delete(); return }
        install(ctx, f)
    }

    private fun install(ctx: Context, f: File) {
        val pi = ctx.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        val s = pi.openSession(id)
        s.openWrite("tb", 0, f.length()).use { o ->
            f.inputStream().use { it.copyTo(o) }
            s.fsync(o)
        }
        val i = Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        s.commit(PendingIntent.getBroadcast(ctx, id, i, flags).intentSender)
        s.close()
    }

    fun notify(ctx: Context, title: String, text: String, pi: PendingIntent) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, W.t(ctx, "Обновления", "Оновлення"), NotificationManager.IMPORTANCE_LOW))
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else Notification.Builder(ctx)
        nm.notify(78, b.setSmallIcon(R.drawable.ic_launcher).setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true).build())
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val c = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Updater.byHand) {
                Updater.byHand = false
                MainActivity.updateState("wait")
                try { ctx.startActivity(c); return } catch (e: Throwable) {}
            }
            val sp = ctx.getSharedPreferences("tbu", Context.MODE_PRIVATE)
            sp.edit().putInt("nb", sp.getInt("pb", 0)).putLong("nt", System.currentTimeMillis()).apply()
            Updater.notify(
                ctx, W.t(ctx, "Доступно обновление TileBuild", "Доступне оновлення TileBuild"), W.t(ctx, "Нажмите, чтобы установить", "Натисніть, щоб установити"),
                PendingIntent.getActivity(ctx, 12, c, PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))
            )
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            Updater.byHand = false
            MainActivity.updateState("fail:" + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ("код " + st)))
        }
    }
}

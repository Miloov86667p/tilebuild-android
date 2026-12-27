package com.obekt.tracker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

// Принимает push-уведомления, даже когда приложение закрыто
class PushService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        getSharedPreferences("tb", Context.MODE_PRIVATE).edit().putString("push", token).apply()
        MainActivity.sendTokenToPage(token)
    }

    override fun onMessageReceived(m: RemoteMessage) {
        val d = m.data
        val title = d["title"] ?: m.notification?.title ?: "TileBuild"
        val body = d["body"] ?: m.notification?.body ?: ""
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("tb", W.t(this, "Сообщения и задания", "Повідомлення й завдання"), NotificationManager.IMPORTANCE_HIGH))
        }
        val bd = d["kind"] == "bd"
        if (bd && Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("bday", W.t(this, "Дни рождения", "Дні народження"), NotificationManager.IMPORTANCE_HIGH).apply {
            enableLights(true); lightColor = PINK; enableVibration(true); vibrationPattern = longArrayOf(0, 120, 80, 120, 80, 400)
        })
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, if (bd) "bday" else "tb") else Notification.Builder(this)
        b.setSmallIcon(R.drawable.ic_launcher).setContentTitle(title).setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true).setContentIntent(open)
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
        if (bd) {
            // Праздничный вид; кнопка «Очистить всё» его не убирает, пропадает по нажатию или в конце дня
            b.setColor(PINK).setLargeIcon(cake()).setOngoing(true).setCategory(Notification.CATEGORY_REMINDER)
            if (Build.VERSION.SDK_INT >= 26) {
                val c = java.util.Calendar.getInstance(); val now = c.timeInMillis
                c.set(java.util.Calendar.HOUR_OF_DAY, 23); c.set(java.util.Calendar.MINUTE, 59)
                b.setTimeoutAfter(maxOf(60000L, c.timeInMillis - now))
            }
        }
        val id = (d["tag"] ?: title).hashCode()
        nm.notify(id, b.build())
    }

    private fun cake(): Bitmap {
        val n = 192; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = PINK; c.drawCircle(n / 2f, n / 2f, n / 2f, p)
        p.textSize = 116f; p.textAlign = Paint.Align.CENTER
        c.drawText("\uD83C\uDF82", n / 2f, n / 2f - (p.ascent() + p.descent()) / 2, p)
        return b
    }

    companion object { private const val PINK = 0xFFDB2777.toInt() }
}

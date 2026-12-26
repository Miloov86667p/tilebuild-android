package com.obekt.tracker

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import java.util.Calendar
import java.util.TimeZone

/** Общий вид всех виджетов TileBuild: тема, прозрачность, строка со значком и полоса на сутки. */
object W {
    const val AMBER = 0xFFF5B62E.toInt()
    const val RED = 0xFFE5553D.toInt()
    const val OP = 94

    /** auto — отдаём оба цвета сразу, и телефон сам меняет их вместе со своей темой (Android 12 и новее). */
    class Look(val th: String, val op: Int, val hide: Set<String>, val next: Boolean, val dark: Boolean, val auto: Boolean = false) {
        fun as_(d: Boolean) = Look(th, op, hide, next, d)
        val main get() = if (dark) 0xFFFFFFFF.toInt() else 0xFF1A1714.toInt()
        val soft get() = if (dark) 0xFFA3A4AC.toInt() else 0xFF6F6A62.toInt()
        val off get() = if (dark) 0xFF4A4B50.toInt() else 0xFFC6C2BB.toInt()
        val none get() = if (dark) 0xFF26272B.toInt() else 0xFFE7E3DC.toInt()
        val maybe get() = 0xFFA88037.toInt()
    }

    fun prefs(ctx: Context) = ctx.getSharedPreferences("tbstyle", Context.MODE_PRIVATE)

    fun night(ctx: Context) = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun look(ctx: Context, th: String, op: Int, hide: Set<String> = emptySet(), next: Boolean = true) =
        Look(th, op.coerceIn(0, 100), hide, next, th == "dark" || (th == "auto" && night(ctx)), th == "auto" && Build.VERSION.SDK_INT >= 31)

    fun look(ctx: Context, id: Int): Look {
        val p = prefs(ctx)
        return look(ctx, p.getString("th_$id", null) ?: "auto", p.getInt("op_$id", OP), p.getStringSet("hide_$id", null) ?: emptySet(), p.getBoolean("next_$id", true))
    }

    fun forget(ctx: Context, ids: IntArray) {
        val e = prefs(ctx).edit()
        for (i in ids) e.remove("th_$i").remove("op_$i").remove("hide_$i").remove("next_$i")
        e.apply()
    }

    // ---------- язык: как в программе, иначе как в телефоне ----------

    fun uk(ctx: Context): Boolean {
        val l = prefs(ctx).getString("lang", "") ?: ""
        if (l.isNotEmpty()) return l == "uk"
        val c = ctx.resources.configuration
        for (i in 0 until c.locales.size()) { val s = c.locales[i].language; if (s == "uk") return true; if (s == "ru") return false }
        return false
    }

    fun t(ctx: Context, ru: String, uk: String) = if (uk(ctx)) uk else ru

    // ---------- размеры ----------

    fun size(ctx: Context, m: AppWidgetManager, id: Int): Pair<Int, Int> {
        val o = m.getAppWidgetOptions(id)
        val port = ctx.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        return Pair(
            o.getInt(if (port) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300).coerceAtLeast(110),
            o.getInt(if (port) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
        )
    }

    // ---------- части ----------

    private fun int(v: RemoteViews, id: Int, k: Look, m: String, f: (Look) -> Int) {
        if (k.auto && Build.VERSION.SDK_INT >= 31) v.setColorInt(id, m, f(k.as_(false)), f(k.as_(true))) else v.setInt(id, m, f(k))
    }
    fun color(v: RemoteViews, id: Int, k: Look, f: (Look) -> Int) = int(v, id, k, "setTextColor", f)
    fun tint(v: RemoteViews, id: Int, k: Look, f: (Look) -> Int) = int(v, id, k, "setColorFilter", f)
    fun pic(v: RemoteViews, id: Int, k: Look, f: (Look) -> Bitmap) {
        if (k.auto && Build.VERSION.SDK_INT >= 31) v.setIcon(id, "setImageIcon", Icon.createWithBitmap(f(k.as_(false))), Icon.createWithBitmap(f(k.as_(true))))
        else v.setImageViewBitmap(id, f(k))
    }

    fun back(ctx: Context, v: RemoteViews, k: Look) {
        if (k.auto && Build.VERSION.SDK_INT >= 31) v.setIcon(R.id.w_bg, "setImageIcon", Icon.createWithResource(ctx, R.drawable.light_bg_light), Icon.createWithResource(ctx, R.drawable.light_bg_dark))
        else v.setImageViewResource(R.id.w_bg, if (k.dark) R.drawable.light_bg_dark else R.drawable.light_bg_light)
        v.setInt(R.id.w_bg, "setImageAlpha", k.op * 255 / 100)
    }

    /** Строка: значок, заголовок, пояснение, справа время. kind: 1 — жёлтый, 2 — красный, 0 — серый. */
    fun row(ctx: Context, k: Look, icon: Int, kind: Int, title: String, sub: String, end: String? = null, bar: ((Look) -> Bitmap)? = null): RemoteViews {
        val r = RemoteViews(ctx.packageName, R.layout.widget_light_row)
        r.setTextViewText(R.id.l_title, title); color(r, R.id.l_title, k) { it.main }
        r.setTextViewText(R.id.l_sub, sub); color(r, R.id.l_sub, k) { it.soft }
        r.setImageViewResource(R.id.l_icon, icon)
        r.setInt(R.id.l_icon, "setBackgroundResource", if (kind == 1) R.drawable.light_on else if (kind == 2) R.drawable.light_bad else R.drawable.light_off)
        r.setInt(R.id.l_icon, "setColorFilter", if (kind == 1) 0xFF231800.toInt() else 0xFFFFFFFF.toInt())
        r.setViewVisibility(R.id.l_end, if (end == null) View.GONE else View.VISIBLE)
        if (end != null) { r.setTextViewText(R.id.l_end, end); color(r, R.id.l_end, k) { it.main } }
        r.setViewVisibility(R.id.l_bar, if (bar == null) View.GONE else View.VISIBLE)
        if (bar != null) pic(r, R.id.l_bar, k, bar)
        r.setViewVisibility(R.id.l_next, View.GONE); r.setViewVisibility(R.id.l_bar2, View.GONE)
        return r
    }

    class Seg(val from: Float, val to: Float, val color: Int)

    /** Полоса на сутки; now — минута дня или -1, если отметка «сейчас» не нужна. */
    fun bar(ctx: Context, k: Look, wDp: Int, base: Int, segs: List<Seg>, now: Int): Bitmap {
        val q = ctx.resources.displayMetrics.density.coerceIn(1f, 3f)
        val w = (wDp * q).toInt().coerceIn(200, 1200); val h = (34 * q).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val top = 3 * q; val bot = 17 * q
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(0f, top, w.toFloat(), bot), 5 * q, 5 * q, Path.Direction.CW) })
        p.color = base; c.drawRect(0f, top, w.toFloat(), bot, p)
        for (s in segs) { p.color = s.color; c.drawRect(w * s.from / 1440f, top, w * s.to / 1440f + 0.7f, bot, p) }
        c.restore()
        if (now >= 0) {
            val x = (w * now / 1440f).coerceIn(3.2f * q, w - 3.2f * q)
            p.color = if (k.dark) 0xFF151518.toInt() else 0xFFFFFFFF.toInt()
            c.drawRoundRect(RectF(x - 3.2f * q, 0f, x + 3.2f * q, 20 * q), 3 * q, 3 * q, p)
            p.color = k.main
            c.drawRoundRect(RectF(x - 1.4f * q, 0.8f * q, x + 1.4f * q, 19.2f * q), 1.4f * q, 1.4f * q, p)
        }
        p.color = k.soft; p.textSize = 10.5f * q
        for (t in 0..24 step 6) {
            p.textAlign = if (t == 0) Paint.Align.LEFT else if (t == 24) Paint.Align.RIGHT else Paint.Align.CENTER
            c.drawText(t.toString(), w * t / 24f, 31 * q, p)
        }
        return b
    }

    fun mins(t: Long, z: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(z); c.timeInMillis = t
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }
}

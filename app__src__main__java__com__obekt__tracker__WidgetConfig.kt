package com.obekt.tracker

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Настройки виджетов: тема, непрозрачность, а для графика света ещё адреса и завтрашний день. Сверху настоящий вид на ваших обоях. */
class WidgetConfig : Activity() {

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val cls = try { AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className } catch (e: Throwable) { null }
        build(id, cls == LightWidget::class.java.name)
    }

    fun build(id: Int, light: Boolean) {
        fun t(ru: String, uk: String) = W.t(this, ru, uk)
        val cur = W.look(this, id)
        var th = cur.th; var op = cur.op; var next = cur.next; var all = true
        val hide = cur.hide.toMutableSet()
        val doc = LightWidget.doc(this)
        val adr = doc?.optJSONArray("list")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
        hide.retainAll(adr.map { it.optString("id") }.toSet())

        val d = resources.displayMetrics.density
        fun dp(x: Int) = (x * d).toInt()
        fun box(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * d }
        fun tv(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD)
        }
        val fill = ViewGroup.LayoutParams.MATCH_PARENT; val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val grey = Color.parseColor("#3A3B41"); val dim = Color.parseColor("#A3A4AC"); val ink = Color.parseColor("#231800")

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(48), dp(16), dp(24))
        root.addView(tv(t("Настройки виджета", "Налаштування віджета"), 22f, Color.WHITE, true).apply { setPadding(dp(4), 0, 0, dp(14)); setShadowLayer(8f, 0f, 1f, 0x99000000.toInt()) })

        val prev = FrameLayout(this)
        root.addView(prev, LinearLayout.LayoutParams(fill, dp(if (light) 300 else 224)))
        val wDp = (resources.displayMetrics.widthPixels / d).toInt() - 32

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(18), dp(16), dp(18), dp(18))
        panel.background = box(Color.argb(240, 21, 21, 24), 24)

        val paint = ArrayList<() -> Unit>()
        fun render() {
            for (f in paint) f()
            prev.removeAllViews()
            try {
                val k = W.look(this, th, op, hide, next)
                val v = if (light) LightWidget.render(this, k, wDp, 300, if (adr.isEmpty()) sampleLight() else doc, null)
                    else TeamWidget.render(this, k, wDp, sampleTeam(), System.currentTimeMillis(), null, true)
                prev.addView(v.apply(applicationContext, prev), FrameLayout.LayoutParams(fill, fill))
            } catch (e: Throwable) {}
        }

        /** Ряд кнопок: выбранная жёлтая. */
        fun chip(s: String, on: () -> Boolean, tap: () -> Unit) = tv(s, 14f).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(12), dp(8), dp(12)); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { tap(); render() }
            paint.add { background = box(if (on()) W.AMBER else grey, 14); setTextColor(if (on()) ink else Color.WHITE) }
        }
        fun head(s: String, top: Int) = tv(s, 16f, Color.WHITE, true).apply { setPadding(0, dp(top), 0, dp(10)) }

        /** Строка с переключателем. */
        fun toggle(s: String, sub: String, on: () -> Boolean, tap: () -> Unit) {
            val r = LinearLayout(this); r.gravity = Gravity.CENTER_VERTICAL; r.setPadding(0, dp(12), 0, 0)
            val tx = LinearLayout(this); tx.orientation = LinearLayout.VERTICAL
            tx.addView(tv(s, 16f)); tx.addView(tv(sub, 12f, dim))
            r.addView(tx, LinearLayout.LayoutParams(0, wrap, 1f))
            val track = FrameLayout(this); val knob = View(this)
            track.addView(knob, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL))
            r.addView(track, LinearLayout.LayoutParams(dp(50), dp(30)).apply { leftMargin = dp(12) })
            r.isClickable = true; r.minimumHeight = dp(48)
            r.setOnClickListener { tap(); render() }
            paint.add {
                track.background = box(if (on()) W.AMBER else grey, 15); knob.background = box(Color.WHITE, 11)
                (knob.layoutParams as FrameLayout.LayoutParams).leftMargin = dp(if (on()) 24 else 4); knob.requestLayout()
                r.contentDescription = s + ": " + (if (on()) t("включено", "увімкнено") else t("выключено", "вимкнено"))
            }
            panel.addView(r)
        }

        panel.addView(head(t("Тема", "Тема"), 0))
        val row = LinearLayout(this)
        listOf("auto" to t("Как в телефоне", "Як у телефоні"), "dark" to t("Тёмная", "Темна"), "light" to t("Светлая", "Світла")).forEachIndexed { i, p ->
            row.addView(chip(p.second, { th == p.first }) { th = p.first }, LinearLayout.LayoutParams(0, wrap, if (i == 0) 1.5f else 1f).apply { if (i > 0) leftMargin = dp(8) })
        }
        panel.addView(row)

        val h = LinearLayout(this); h.gravity = Gravity.CENTER_VERTICAL
        h.addView(head(t("Непрозрачность фона", "Непрозорість фону"), 16), LinearLayout.LayoutParams(0, wrap, 1f))
        val pct = tv("", 16f, W.AMBER, true).apply { setPadding(0, dp(16), 0, dp(10)) }; h.addView(pct); paint.add { pct.text = "$op%" }
        panel.addView(h)
        val sb = SeekBar(this)
        sb.max = 100; sb.progress = op
        sb.progressTintList = ColorStateList.valueOf(W.AMBER); sb.thumbTintList = ColorStateList.valueOf(W.AMBER)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { op = p; render() }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        panel.addView(sb, LinearLayout.LayoutParams(fill, dp(36)))

        if (light) {
            if (adr.size > 1) {
                panel.addView(head(t("Какие адреса показывать", "Які адреси показувати"), 14))
                adr.forEachIndexed { i, a ->
                    val k = a.optString("id")
                    panel.addView(chip(LightWidget.nameOf(a), { k !in hide }) { if (k in hide) hide.remove(k) else if (hide.size < adr.size - 1) hide.add(k) },
                        LinearLayout.LayoutParams(fill, wrap).apply { if (i > 0) topMargin = dp(8) })
                }
            }
            toggle(t("График на завтра", "Графік на завтра"), t("Если виджету хватает высоты", "Якщо віджету вистачає висоти"), { next }) { next = !next }
        }
        toggle(t("Одинаковый вид у всех виджетов", "Однаковий вигляд усіх віджетів"), t("Тема и фон для виджетов TileBuild", "Тема й фон для віджетів TileBuild"), { all }) { all = !all }
        root.addView(panel, LinearLayout.LayoutParams(fill, wrap).apply { topMargin = dp(14) })

        val bar = LinearLayout(this)
        fun btn(s: String, bg: Int, fg: Int, tap: () -> Unit) = tv(s, 16f, fg, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(15), dp(8), dp(15)); background = box(bg, 16); setOnClickListener { tap() }
        }
        bar.addView(btn(t("Отмена", "Скасувати"), Color.argb(240, 42, 43, 48), Color.WHITE) { finish() }, LinearLayout.LayoutParams(0, wrap, 1f))
        bar.addView(btn(t("Сохранить", "Зберегти"), W.AMBER, ink) {
            val e = W.prefs(this).edit()
            val to = if (all) (TeamWidget.ids(this) + LightWidget.ids(this)).toSet() + id else setOf(id)
            for (i in to) e.putString("th_$i", th).putInt("op_$i", op)
            if (light) e.putStringSet("hide_$id", hide.toSet()).putBoolean("next_$id", next)
            e.apply()
            try { TeamWidget.redraw(applicationContext) } catch (x: Throwable) {}
            try { LightWidget.draw(applicationContext); if (light) { LightWidget.arm(applicationContext); LightWidget.refreshAsync(applicationContext, null) } } catch (x: Throwable) {}
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(10) })
        root.addView(bar, LinearLayout.LayoutParams(fill, wrap).apply { topMargin = dp(14) })

        render()
        val sv = ScrollView(this)
        sv.isFillViewport = true
        sv.addView(root)
        setContentView(sv)
    }

    private fun sampleTeam(): JSONArray {
        val now = System.currentTimeMillis(); val h = 3600000L
        return JSONArray()
            .put(JSONObject().put("name", "Иван Петренко").put("site", W.t(this, "Объект 1", "Об’єкт 1")).put("start", now - 5 * h).put("out", 0L))
            .put(JSONObject().put("name", "Олег Коваль").put("site", W.t(this, "Объект 2", "Об’єкт 2")).put("start", now - 4 * h).put("out", now - 40 * 60000L))
    }

    private fun sampleLight(): JSONObject {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).also { it.timeZone = java.util.TimeZone.getTimeZone("Europe/Kiev") }
        val now = System.currentTimeMillis()
        val a = "1".repeat(16) + "0".repeat(8) + "1".repeat(24)
        val days = JSONObject().put(f.format(java.util.Date(now)), a).put(f.format(java.util.Date(now + 86400000L)), a)
        return JSONObject().put("list", JSONArray().put(JSONObject().put("id", "a").put("name", W.t(this, "Дом", "Дім"))))
            .put("d", JSONObject().put("a", JSONObject().put("g", "1").put("days", days)))
    }
}

package com.obekt.tracker

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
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

/** Настройки виджета: тема и непрозрачность, с предпросмотром на ваших обоях. */
class WidgetConfig : Activity() {

    private val themes = listOf("dark" to "Тёмная", "light" to "Светлая", "auto" to "Как в телефоне")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }

        val sp = getSharedPreferences("tbw", Context.MODE_PRIVATE)
        var th = sp.getString("th_$id", "dark") ?: "dark"
        var op = sp.getInt("op_$id", 90).coerceIn(0, 100)
        val d = resources.displayMetrics.density
        fun dp(x: Int) = (x * d).toInt()
        fun box(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * d }
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

        fun tv(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(48), dp(16), dp(24))

        root.addView(tv("Настройки виджета", 24f, Color.WHITE, true).apply { setPadding(dp(8), 0, 0, dp(14)) })

        // ----- предпросмотр -----
        val prevWrap = FrameLayout(this)
        prevWrap.setPadding(dp(8), dp(8), dp(8), dp(8))
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(14), dp(12), dp(14), dp(14))
        val pTitle = tv("На смене: 2", 17f, Color.WHITE, true)
        val pSub = tv("обновлено 22:41", 11f, Color.WHITE)
        val pR1 = tv("Иван Петренко\nул. Садовая · 2 ч 15 м", 13f, Color.WHITE)
        val pR2 = tv("⚠ Олег Коваль\nпр. Мира · 1 ч 05 м · вне объекта 40 м", 13f, Color.WHITE)
        pR1.setPadding(0, dp(8), 0, 0); pR2.setPadding(0, dp(8), 0, 0)
        card.addView(pTitle); card.addView(pSub); card.addView(pR1); card.addView(pR2)
        prevWrap.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(prevWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ----- панель настроек -----
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(20), dp(18), dp(20), dp(20))
        panel.background = box(Color.argb(235, 28, 29, 33), 28)

        panel.addView(tv("Тема", 17f, Color.WHITE))
        val chips = LinearLayout(this)
        chips.orientation = LinearLayout.HORIZONTAL
        chips.setPadding(0, dp(10), 0, dp(6))
        val chipViews = ArrayList<TextView>()

        val valueTxt = tv("", 17f, Color.parseColor("#7FA8FF"))
        val sb = SeekBar(this)

        fun render() {
            val dark = th == "dark" || (th == "auto" && night)
            val bg = if (dark) Color.parseColor("#151C2B") else Color.parseColor("#F4F6FA")
            card.background = box(Color.argb(op * 255 / 100, Color.red(bg), Color.green(bg), Color.blue(bg)), 22)
            val main = if (dark) Color.WHITE else Color.parseColor("#111827")
            val soft = if (dark) Color.parseColor("#9AA6BD") else Color.parseColor("#5B6678")
            pTitle.setTextColor(main); pR1.setTextColor(main); pR2.setTextColor(main); pSub.setTextColor(soft)
            valueTxt.text = "$op%"
            for ((i, c) in chipViews.withIndex()) {
                val on = themes[i].first == th
                c.background = box(if (on) Color.parseColor("#3D6BFF") else Color.parseColor("#3A3B41"), 20)
                c.setTextColor(Color.WHITE)
            }
        }

        for ((i, p) in themes.withIndex()) {
            val c = tv(p.second, 14f, Color.WHITE)
            c.gravity = Gravity.CENTER
            c.setPadding(dp(8), dp(11), dp(8), dp(11))
            c.setOnClickListener { th = p.first; render() }
            chipViews.add(c)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (i > 0) lp.leftMargin = dp(8)
            chips.addView(c, lp)
        }
        panel.addView(chips)

        val hdr = LinearLayout(this)
        hdr.orientation = LinearLayout.HORIZONTAL
        hdr.gravity = Gravity.CENTER_VERTICAL
        hdr.setPadding(0, dp(14), 0, dp(4))
        val ht = tv("Непрозрачность", 17f, Color.WHITE)
        hdr.addView(ht, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hdr.addView(valueTxt)
        panel.addView(hdr)

        sb.max = 100
        sb.progress = op
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { op = p; render() }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        panel.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(tv("0% — виден только текст, 100% — сплошной фон", 12f, Color.parseColor("#9AA0AC")).apply { setPadding(0, dp(2), 0, 0) })

        val lpPanel = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpPanel.topMargin = dp(14)
        root.addView(panel, lpPanel)

        // ----- кнопки -----
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER
        bar.setPadding(dp(4), dp(4), dp(4), dp(4))
        bar.background = box(Color.argb(240, 36, 37, 42), 40)
        fun btn(t: String, bold: Boolean, onClick: () -> Unit) = tv(t, 17f, Color.WHITE, bold).apply {
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(15), dp(26), dp(15))
            setOnClickListener { onClick() }
        }
        bar.addView(btn("Отменить", false) { finish() })
        bar.addView(View(this).apply { setBackgroundColor(Color.parseColor("#55FFFFFF")) }, LinearLayout.LayoutParams(dp(1), dp(22)))
        bar.addView(btn("Сохранить", true) {
            sp.edit().putString("th_$id", th).putInt("op_$id", op).apply()
            TeamWidget.redraw(applicationContext)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        })
        val lpBar = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lpBar.gravity = Gravity.CENTER_HORIZONTAL
        lpBar.topMargin = dp(20)
        root.addView(bar, lpBar)

        render()
        val sv = ScrollView(this)
        sv.isFillViewport = true
        sv.addView(root)
        setContentView(sv)
    }
}

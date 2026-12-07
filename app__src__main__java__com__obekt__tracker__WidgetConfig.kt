package com.obekt.tracker

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView

/** Настройки виджета: тема и прозрачность. Открывается при добавлении и из настроек виджета. */
class WidgetConfig : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }

        val sp = getSharedPreferences("tbw", Context.MODE_PRIVATE)
        val d = resources.displayMetrics.density
        fun dp(x: Int) = (x * d).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(22), dp(18), dp(22), dp(18))

        fun label(t: String, size: Float = 15f, bold: Boolean = false): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = size
            if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD)
            return v
        }
        root.addView(label("Виджет TileBuild", 20f, true))

        val l1 = label("Тема")
        l1.setPadding(0, dp(16), 0, dp(4))
        root.addView(l1)
        val rg = RadioGroup(this)
        val names = listOf("dark" to "Тёмная", "light" to "Светлая", "auto" to "Как в телефоне")
        val cur = sp.getString("th_$id", "dark") ?: "dark"
        for ((i, p) in names.withIndex()) {
            val r = RadioButton(this)
            r.id = 100 + i
            r.text = p.second
            r.textSize = 16f
            r.isChecked = p.first == cur
            rg.addView(r)
        }
        root.addView(rg)

        val op0 = sp.getInt("op_$id", 90).coerceIn(0, 100)
        val l2 = label("Прозрачность фона: " + (100 - op0) + "%")
        l2.setPadding(0, dp(16), 0, dp(4))
        root.addView(l2)
        val sb = SeekBar(this)
        sb.max = 100
        sb.progress = 100 - op0
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { l2.text = "Прозрачность фона: $p%" }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        root.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val hint = label("0% — сплошной фон, 100% — виден только текст", 12f)
        hint.setPadding(0, dp(2), 0, 0)
        root.addView(hint)

        val ok = Button(this)
        ok.text = "Сохранить"
        ok.setOnClickListener {
            val th = names[(rg.checkedRadioButtonId - 100).coerceIn(0, 2)].first
            sp.edit().putString("th_$id", th).putInt("op_$id", 100 - sb.progress).apply()
            TeamWidget.redraw(applicationContext)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(18)
        root.addView(ok, lp)
        root.gravity = Gravity.CENTER_HORIZONTAL
        setContentView(root)
    }
}

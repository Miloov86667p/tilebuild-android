package com.obekt.tracker

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Рисует виджеты в картинки build/shots: посмотреть вид до выпуска. Все данные выдуманы. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ru-w384dp-h832dp-night-xhdpi")
class WidgetShot {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val dir = File("build/shots").apply { mkdirs() }

    private fun save(v: View, w: Int, h: Int, name: String) {
        val d = ctx.resources.displayMetrics.density
        val pw = (w * d).toInt(); val ph = (h * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, pw, ph)
        val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); if (!name.startsWith("p_")) c.drawColor(0xFF6E8F55.toInt()); v.draw(c)
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(r: RemoteViews, w: Int, h: Int, name: String) { val p = FrameLayout(ctx); p.addView(r.apply(ctx, p)); save(p, w, h, name) }

    private fun light(): JSONObject {
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US).also { it.timeZone = java.util.TimeZone.getTimeZone("Europe/Kiev") }
        val now = System.currentTimeMillis()
        fun d(a: String, b: String) = JSONObject().put("g", "1").put("days", JSONObject().put(f.format(Date(now)), a).put(f.format(Date(now + 86400000L)), b))
        val t = "1".repeat(16) + "0".repeat(8) + "1".repeat(8) + "0".repeat(8) + "1".repeat(8)
        return JSONObject()
            .put("list", JSONArray().put(JSONObject().put("id", "a").put("name", "Объект 1")).put(JSONObject().put("id", "b").put("name", "вул. Прикладна, 100")))
            .put("d", JSONObject().put("a", d("000" + "1".repeat(13) + "0".repeat(9) + "1".repeat(11) + "0".repeat(8) + "1".repeat(4), t))
                .put("b", d("11" + "0".repeat(8) + "1".repeat(17) + "0".repeat(5) + "1".repeat(11) + "0".repeat(5), "1".repeat(48))))
    }

    private fun team(n: Int): JSONArray {
        val now = System.currentTimeMillis(); val h = 3600000L
        val a = JSONArray(); val nm = listOf("Иван Петренко", "Олег Коваль", "Имя Очень Длиннофамильный", "Пётр Сидоренко")
        for (i in 0 until n) a.put(JSONObject().put("name", nm[i % 4]).put("site", listOf("Объект 1", "Объект с длинным названием")[i % 2]).put("start", now - (if (i == 3) 26 * h else (5 - i) * h + 14 * 60000L)).put("out", if (i == 1) now - 40 * 60000L else 0L))
        return a
    }

    @Test fun shots() {
        val now = System.currentTimeMillis()
        for (th in listOf("dark", "light")) {
            val k = W.look(ctx, th, 94)
            shot(LightWidget.render(ctx, k, 314, 361, light(), null), 314, 361, "l_big_$th")
            shot(LightWidget.render(ctx, k, 314, 184, light(), null), 314, 184, "l_small_$th")
            shot(LightWidget.render(ctx, W.look(ctx, th, 94, setOf("a")), 314, 171, light(), null), 314, 171, "l_one_$th")
            shot(TeamWidget.render(ctx, k, 314, team(4), now, null, true), 314, 390, "t_big_$th")
            shot(TeamWidget.render(ctx, k, 314, JSONArray(), now, null), 314, 361, "t_none_$th")
            shot(TeamWidget.render(ctx, W.look(ctx, th, 100), 314, team(2), now, null, true), 314, 224, "p_team_$th")
            shot(TeamWidget.render(ctx, k, 314, JSONArray(), now, null), 314, 110, "t_none_small_$th")
            shot(TeamWidget.render(ctx, k, 314, null, 0, null), 314, 171, "t_noauth_$th")
        }
        W.prefs(ctx).edit().putString("lang", "uk").apply()
        shot(TeamWidget.render(ctx, W.look(ctx, "dark", 60), 314, team(2), now, "Немає зв’язку", true), 314, 224, "t_uk")
        shot(LightWidget.render(ctx, W.look(ctx, "dark", 60), 314, 361, light(), null), 314, 361, "l_uk")
        W.prefs(ctx).edit().putString("lang", "ru").apply()
    }

    /** «Авто»: один и тот же виджет телефон сам показывает светлым или тёмным. */
    @Test fun auto() {
        val now = System.currentTimeMillis(); val k = W.look(ctx, "auto", 94)
        for ((n, r) in listOf("t" to TeamWidget.render(ctx, k, 314, team(2), now, null, true), "l" to LightWidget.render(ctx, k, 314, 184, light(), null)))
            for (night in listOf(true, false)) {
                val c = android.content.res.Configuration(ctx.resources.configuration)
                c.uiMode = (c.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO)
                val x = ctx.createConfigurationContext(c); val p = FrameLayout(x); p.addView(r.apply(x, p)); save(p, 314, 200, "a_" + n + (if (night) "_night" else "_day"))
            }
    }

    @Test fun config() {
        ctx.getSharedPreferences("tbl", Context.MODE_PRIVATE).edit().putString("doc", light().toString()).apply()
        for (l in listOf(true, false)) {
            val a = Robolectric.buildActivity(WidgetConfig::class.java).get()
            a.build(7, l)
            save(a.window.decorView, 384, if (l) 960 else 720, if (l) "c_light" else "c_team")
        }
    }
}

package com.obekt.tracker

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.os.Build
import android.view.View
import android.content.res.Configuration
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {

    companion object {
        var inst: MainActivity? = null
        // Сообщение странице: какой-то шаг обновления приложения (start, wait, ok, fail:причина, none)
        fun updateState(t: String) { inst?.js("window.__upd&&__upd(" + org.json.JSONObject.quote(t) + ")") }

        fun sendTokenToPage(t: String) {
            val a = inst ?: return
            a.runOnUiThread { a.web.evaluateJavascript("window.tbPush&&tbPush('" + t.replace("'", "") + "')", null) }
        }
    }

    // Адрес вашего сайта (после публикации web/index.html), например https://obekt.netlify.app
    private val appUrl = BuildConfig.SITE_URL

    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var kbOver = false      // страница сама двигает поле ввода вместе с клавиатурой (чат)
    private var kbAnim = false
    private var imeB = 0
    private var navB = 0
    private var pendingWeb: PermissionRequest? = null
    private var pendingOrigin: String = ""
    private var pendingCallback: GeolocationPermissions.Callback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inst = this
        // Фон сразу по теме: выбранной в программе или, если там «Авто», по теме телефона (чтобы при запуске не мигал чужой цвет)
        wasNight = isNight()
        val th = getSharedPreferences("tb", Context.MODE_PRIVATE).getString("theme", "auto")
        val savedBg = if (th == "dark" || (th != "light" && wasNight)) Color.BLACK else Color.parseColor("#F4F5F6")
        setBar(savedBg, savedBg != Color.BLACK)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(savedBg))
        askStartupPermissions()
        web = WebView(this)
        web.setBackgroundColor(savedBg)
        root = FrameLayout(this)
        root.setBackgroundColor(savedBg)
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (Build.VERSION.SDK_INT >= 30) setupKeyboard()

        web.addJavascriptInterface(Bridge(), "TBBridge")
        web.settings.javaScriptEnabled = true
        web.settings.textZoom = (resources.configuration.fontScale * 100).toInt().coerceIn(80, 200)
        web.settings.domStorageEnabled = true
        web.settings.setGeolocationEnabled(true)
        web.settings.mediaPlaybackRequiresUserGesture = false

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = camFile(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == Uri.parse(appUrl).host) return false
                // Внешние ссылки (Google Карты и др.) открываем в других приложениях
                startActivity(Intent(Intent.ACTION_VIEW, url))
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    startActivityForResult(pickIntent(params), 2)
                    true
                } catch (e: Exception) {
                    try { startActivityForResult(params.createIntent(), 2); true } catch (e2: Exception) { fileCallback = null; false }
                }
            }

            // Без серой картинки с треугольником, пока видео или камера ещё не готовы
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

            // Камера и микрофон: если телефон ещё не дал разрешение, спрашиваем прямо сейчас
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val need = missing(request)
                    if (need.isEmpty()) request.grant(request.resources)
                    else { pendingWeb?.deny(); pendingWeb = request; requestPermissions(need.toTypedArray(), 4) }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    callback.invoke(origin, true, false)
                } else {
                    pendingOrigin = origin
                    pendingCallback = callback
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
                }
            }
        }
        try {
            android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest) = camFile(request.url)
            })
        } catch (e: Throwable) {}
        CamActivity.clean(this)
        // Камеру готовим заранее, чтобы она открывалась сразу
        web.postDelayed({ try { androidx.camera.lifecycle.ProcessCameraProvider.getInstance(applicationContext) } catch (e: Throwable) {} }, 3000)
        if (appUrl.contains("ВАШ-САЙТ")) {
            web.loadData("<h3 style='font-family:sans-serif;padding:24px'>Не указан адрес сайта. Впишите его в app/build.gradle.kts (SITE_URL) и соберите приложение заново.</h3>", "text/html; charset=utf-8", "UTF-8")
        } else web.loadUrl(appUrl)
    }

    private var wasNight = false
    private fun isNight(c: Configuration = resources.configuration) = (c.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    // Тема телефона сменилась: страница перекрашивается сразу, без перезагрузки; виджеты тоже
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val n = isNight(c)
        if (n == wasNight) return
        wasNight = n
        js("window.__theme&&__theme()")
        try { TeamWidget.redraw(this) } catch (e: Throwable) {}
        try { LightWidget.draw(this) } catch (e: Throwable) {}
    }

    // Снимок из камеры приложения страница забирает по адресу <сайт>/__cam/<имя>
    private fun camFile(u: Uri): android.webkit.WebResourceResponse? {
        if (u.host != Uri.parse(appUrl).host || u.path?.startsWith(CamActivity.PATH) != true) return null
        val f = CamActivity.file(this, u)
            ?: return android.webkit.WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
        return android.webkit.WebResourceResponse(CamActivity.mime(f.name), null, 200, "OK", mapOf("Cache-Control" to "no-store", "Content-Length" to f.length().toString()), f.inputStream())
    }

    private var camId = ""
    private var autoOk = false

    override fun onResume() {
        super.onResume()
        try { Updater.maybeCheck(this) } catch (e: Throwable) {}
        // вернулся из настроек: доступ «всегда» мог появиться
        try { val ok = AutoShift.canBackground(this); if (ok != autoOk) { if (AutoShift.cfg(this) != null) { AutoShift.apply(this); js("window.__auto&&__auto()") }; autoOk = ok } } catch (e: Throwable) {}
        try { if (LightWidget.ids(this).isNotEmpty()) { LightWidget.arm(this); LightWidget.refreshAsync(this, null) } } catch (e: Throwable) {}
        try { if (TeamWidget.ids(this).isNotEmpty()) { WidgetWorker.schedule(this); TeamWidget.arm(this); TeamWidget.refreshAsync(this, null) } } catch (e: Throwable) {}
    }

    // ---------- сайт ДТЭК на телефоне ----------
    private var dw: WebView? = null
    private var dwUrl = ""
    private val dwH = android.os.Handler(android.os.Looper.getMainLooper())
    private val dwKill = Runnable { dwStop() }

    private fun dwStop() { dw?.let { try { root.removeView(it); it.destroy() } catch (e: Throwable) {} }; dw = null; dwUrl = "" }

    private fun dtekEnd(id: String, json: String) { js("window.__dtek&&__dtek(" + org.json.JSONObject.quote(id) + "," + org.json.JSONObject.quote(json) + ")") }

    private fun dtekRun(id: String, region: String, script: String) {
        val host = mapOf("kyiv" to "kem", "kyiv-region" to "krem", "dnipro" to "dnem", "odesa" to "oem")[region] ?: return dtekEnd(id, "{\"err\":\"net\"}")
        val url = "https://www.dtek-$host.com.ua/ua/shutdowns"
        dwH.removeCallbacks(dwKill)
        if (dw == null || dwUrl != url) {
            dwStop()
            val v = WebView(this)
            v.settings.javaScriptEnabled = true
            v.settings.domStorageEnabled = true
            v.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !(request.url.host ?: "").endsWith("dtek-$host.com.ua")
            }
            root.addView(v, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            dw = v; dwUrl = url
            v.loadUrl(url)
        }
        val v = dw!!
        val t0 = System.currentTimeMillis()
        var sent = false
        val step = object : Runnable {
            override fun run() {
                if (dw !== v) return dtekEnd(id, "{\"err\":\"net\"}")
                val late = System.currentTimeMillis() - t0 > 30000
                val here = (Uri.parse(v.url ?: "").host ?: "").endsWith("dtek-$host.com.ua")
                val again = this
                if (!sent) {
                    if (late) { dwStop(); return dtekEnd(id, "{\"err\":\"check\"}") }
                    if (!here) { dwH.postDelayed(again, 300); return }
                    v.evaluateJavascript("(function(){try{return !!(DisconSchedule&&DisconSchedule.streets)}catch(e){return false}})()") { r ->
                        if (r == "true") { sent = true; v.evaluateJavascript("window.__tbr=null;$script", null) }
                        dwH.postDelayed(again, 300)
                    }
                } else v.evaluateJavascript("window.__tbr||''") { r ->
                    val o = try { org.json.JSONTokener(r).nextValue() as? String ?: "" } catch (e: Throwable) { "" }
                    if (o.isNotEmpty()) { dtekEnd(id, o); dwH.postDelayed(dwKill, 120000) }
                    else if (late) { dwStop(); dtekEnd(id, "{\"err\":\"net\"}") }
                    else dwH.postDelayed(again, 200)
                }
            }
        }
        dwH.post(step)
    }

    fun js(code: String) { runOnUiThread { try { web.evaluateJavascript(code, null) } catch (e: Throwable) {} } }

    private fun missing(r: PermissionRequest): List<String> {
        val l = mutableListOf<String>()
        if (r.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) l += Manifest.permission.RECORD_AUDIO
        if (r.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) l += Manifest.permission.CAMERA
        return l.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    // Выбор файлов: фото и видео через системную галерею (можно несколько сразу), остальное через проводник
    private fun pickIntent(p: WebChromeClient.FileChooserParams): Intent {
        val types = p.acceptTypes.flatMap { it.split(",") }.map { it.trim() }.filter { it.contains("/") }
        val many = p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val media = types.isNotEmpty() && types.all { it.startsWith("image/") || it.startsWith("video/") }
        if (media && Build.VERSION.SDK_INT >= 33) {
            val i = Intent(MediaStore.ACTION_PICK_IMAGES)
            if (types.none { it.startsWith("video/") }) i.type = "image/*" else if (types.none { it.startsWith("image/") }) i.type = "video/*"
            if (many) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(10, MediaStore.getPickImagesMaxLimit()))
            if (i.resolveActivity(packageManager) != null) return i
        }
        val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
        i.type = if (types.size == 1) types[0] else "*/*"
        if (types.size > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        if (many) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return i
    }

    // Клавиатура: в чате страница получает её высоту на каждом кадре и плавно поднимает поле ввода,
    // на остальных экранах окно, как обычно, становится ниже
    @RequiresApi(30)
    private fun setupKeyboard() {
        window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            imeB = ins.getInsets(WindowInsets.Type.ime()).bottom
            navB = b.bottom
            root.setPadding(b.left, b.top, b.right, if (kbOver) b.bottom else maxOf(b.bottom, imeB))
            if (kbOver && !kbAnim) sendKb(imeB, true)
            WindowInsets.CONSUMED
        }
        root.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
            private fun ime(a: WindowInsetsAnimation) = (a.typeMask and WindowInsets.Type.ime()) != 0
            override fun onPrepare(animation: WindowInsetsAnimation) { if (ime(animation)) kbAnim = true }
            override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>): WindowInsets {
                if (kbOver && running.any { ime(it) }) sendKb(insets.getInsets(WindowInsets.Type.ime()).bottom, false)
                return insets
            }
            override fun onEnd(animation: WindowInsetsAnimation) {
                if (ime(animation)) { kbAnim = false; if (kbOver) sendKb(imeB, true) }
            }
        })
    }

    private fun sendKb(px: Int, end: Boolean) {
        val v = maxOf(0, px - navB) / resources.displayMetrics.density
        try { web.evaluateJavascript("window.__kb&&__kb(" + v + "," + end + ")", null) } catch (e: Throwable) {}
    }

    // Сохранить фото, видео или файл в память телефона; возвращает адрес сохранённого файла
    private fun store(src: String, name: String): Uri? {
        val mime: String
        val tmp = File(cacheDir, "save.tmp")
        if (src.startsWith("data:")) {
            mime = src.substring(5, src.indexOf(',')).substringBefore(';')
            tmp.writeBytes(Base64.decode(src.substring(src.indexOf(',') + 1), Base64.DEFAULT))
        } else {
            val h = URL(src).openConnection() as HttpURLConnection
            h.connectTimeout = 20000; h.readTimeout = 60000
            if (h.responseCode != 200) return null
            mime = (h.contentType ?: "application/octet-stream").substringBefore(';')
            h.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        }
        val img = mime.startsWith("image/"); val vid = mime.startsWith("video/")
        var n = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (!n.contains('.')) n += "." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin")
        val dir = (if (img) Environment.DIRECTORY_PICTURES else if (vid) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_DOWNLOADS)
        val v = ContentValues()
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, n)
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        val col: Uri
        if (Build.VERSION.SDK_INT >= 29) {
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/TileBuild")
            col = if (img) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else if (vid) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            @Suppress("DEPRECATION")
            val d = File(Environment.getExternalStoragePublicDirectory(dir), "TileBuild"); d.mkdirs()
            @Suppress("DEPRECATION")
            v.put(MediaStore.MediaColumns.DATA, File(d, System.currentTimeMillis().toString() + "_" + n).absolutePath)
            col = if (img) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else if (vid) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external")
        }
        val u = contentResolver.insert(col, v) ?: return null
        contentResolver.openOutputStream(u)?.use { o -> tmp.inputStream().use { it.copyTo(o) } } ?: return null
        tmp.delete()
        return u
    }

    // Цвет строки состояния и системная тёмная тема — сайт управляет ими через TBBridge
    private fun setBar(color: Int, lightIcons: Boolean) {
        window.statusBarColor = color
        window.navigationBarColor = color
        var f = window.decorView.systemUiVisibility
        f = if (lightIcons) f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        if (Build.VERSION.SDK_INT >= 26) {
            f = if (lightIcons) f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        window.decorView.systemUiVisibility = f
    }

    inner class Bridge {
        @JavascriptInterface
        fun isDark(): Boolean = isNight()

        // Какая тема выбрана в программе: auto, light или dark
        @JavascriptInterface
        fun theme(mode: String) { if (mode in listOf("auto", "light", "dark")) getSharedPreferences("tb", Context.MODE_PRIVATE).edit().putString("theme", mode).apply() }

        // Камера приложения. Ответ приходит в window.__cam(id, json): {"f":[{"n":имя,"t":тип}],"g":из галереи} или {"err":…}; пусто — человек закрыл
        @JavascriptInterface
        fun camera(id: String, cfg: String) {
            runOnUiThread {
                try {
                    val j = org.json.JSONObject(cfg)
                    camId = id
                    startActivityForResult(Intent(this@MainActivity, CamActivity::class.java)
                        .putExtra("multi", j.optBoolean("multi")).putExtra("max", j.optInt("max", 1))
                        .putExtra("video", j.optBoolean("video")).putExtra("uk", j.optString("lang") == "uk"), 5)
                    overridePendingTransition(android.R.anim.fade_in, 0)
                } catch (e: Throwable) { js("window.__cam&&__cam(" + org.json.JSONObject.quote(id) + ",'{\"err\":\"open\"}')") }
            }
        }

        // Токен push-уведомлений (пусто, пока он не получен)
        @JavascriptInterface
        fun pushToken(): String {
            val sp = getSharedPreferences("tb", Context.MODE_PRIVATE)
            try {
                com.google.firebase.messaging.FirebaseMessaging.getInstance().token.addOnSuccessListener { t ->
                    if (t != null && t != sp.getString("push", "")) {
                        sp.edit().putString("push", t).apply()
                        sendTokenToPage(t)
                    }
                }
            } catch (e: Throwable) {}
            return sp.getString("push", "") ?: ""
        }

        // Фоновая передача места на смене (сайт вызывает при открытии и завершении смены)
        @JavascriptInterface
        fun startTracking(cfg: String) {
            try { TrackService.start(this@MainActivity, cfg) } catch (e: Throwable) {}
        }

        @JavascriptInterface
        fun stopTracking() {
            try { TrackService.stop(this@MainActivity) } catch (e: Throwable) {}
        }

        @JavascriptInterface
        fun trackingOn(): Boolean = getSharedPreferences("tb", Context.MODE_PRIVATE).getString("track", null) != null

        // Автоматическая смена: список объектов и режим; пустой режим — выключено
        @JavascriptInterface
        fun autoShift(json: String) { try { AutoShift.save(this@MainActivity, json) } catch (e: Throwable) {} }

        @JavascriptInterface
        fun autoState(): String = if (AutoShift.canBackground(this@MainActivity)) "ok" else "need"

        // Геолокация «всегда»: телефон сам открывает нужный экран настроек
        @JavascriptInterface
        fun autoAsk() { runOnUiThread { try { askAlways() } catch (e: Throwable) {} } }

        // Доступ для виджета на рабочем столе (сайт передаёт после входа в аккаунт)
        @JavascriptInterface
        fun saveAuth(json: String) {
            try { TeamWidget.saveAuth(this@MainActivity, json) } catch (e: Throwable) {}
            // виджеты говорят на том же языке, что и программа
            runOnUiThread {
                try {
                    web.evaluateJavascript("(function(){try{return localStorage.getItem('tb.lang')||''}catch(e){return ''}})()") { r ->
                        val l = (r ?: "").trim('"'); val p = W.prefs(this@MainActivity)
                        if (l in listOf("", "ru", "uk") && l != (p.getString("lang", "") ?: "")) {
                            p.edit().putString("lang", l).apply()
                            try { TeamWidget.redraw(this@MainActivity); LightWidget.draw(this@MainActivity) } catch (e: Throwable) {}
                        }
                    }
                } catch (e: Throwable) {}
            }
        }

        @JavascriptInterface
        fun clearAuth() {
            try { TeamWidget.clearAuth(this@MainActivity) } catch (e: Throwable) {}
            try { LightWidget.refreshAsync(this@MainActivity, null) } catch (e: Throwable) {}
        }

        // Номер установленной сборки: по нему сайт понимает, что умеет приложение
        @JavascriptInterface
        fun appVersion(): Int = BuildConfig.VERSION_CODE

        @JavascriptInterface
        fun updateApp() { try { Updater.manual(this@MainActivity) } catch (e: Throwable) { updateState("fail:" + e.message) } }

        // Очередь дома на сайте ДТЭК: страница открывается на самом телефоне, как в обычном браузере.
        // script выполняется только на сайтах ДТЭК и кладёт ответ в window.__tbr; ответ приходит в window.__dtek(id, json)
        @JavascriptInterface
        fun dtek(id: String, region: String, script: String) { runOnUiThread { try { dtekRun(id, region, script) } catch (e: Throwable) { dtekEnd(id, "{\"err\":\"net\"}") } } }

        // Поставить виджет «График света» на рабочий стол; false — телефон так не умеет
        @JavascriptInterface
        fun lightWidget(): Boolean {
            if (Build.VERSION.SDK_INT < 26) return false
            val m = android.appwidget.AppWidgetManager.getInstance(this@MainActivity)
            if (!m.isRequestPinAppWidgetSupported) return false
            return m.requestPinAppWidget(android.content.ComponentName(this@MainActivity, LightWidget::class.java), null, null)
        }

        // График или адреса изменились: обновить виджет сразу
        @JavascriptInterface
        fun lightChanged() { try { if (LightWidget.ids(this@MainActivity).isNotEmpty()) LightWidget.refreshAsync(this@MainActivity, null) } catch (e: Throwable) {} }

        // true — чат сам двигает поле ввода вместе с клавиатурой
        @JavascriptInterface
        fun kbMode(over: Boolean) {
            runOnUiThread { if (Build.VERSION.SDK_INT >= 30 && kbOver != over) { kbOver = over; root.requestApplyInsets() } }
        }

        @JavascriptInterface
        fun haptic(kind: String) {
            runOnUiThread {
                val k = when (kind) {
                    "long" -> HapticFeedbackConstants.LONG_PRESS
                    "ok" -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
                    else -> if (Build.VERSION.SDK_INT >= 23) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.VIRTUAL_KEY
                }
                web.performHapticFeedback(k)
            }
        }

        // Скачать в галерею (папка TileBuild). Ответ приходит в window.__saved(id, получилось)
        @JavascriptInterface
        fun save(id: String, src: String, name: String) {
            thread {
                val ok = try { store(src, name) != null } catch (e: Throwable) { false }
                js("window.__saved&&__saved(" + org.json.JSONObject.quote(id) + "," + ok + ")")
            }
        }

        // Поделиться в другом приложении (Telegram, Viber, почта)
        @JavascriptInterface
        fun share(src: String, name: String, text: String) {
            thread {
                try {
                    val i = Intent(Intent.ACTION_SEND)
                    if (src.isNotEmpty()) {
                        val u = store(src, name) ?: throw Exception("save")
                        i.type = contentResolver.getType(u) ?: "*/*"
                        i.putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } else i.type = "text/plain"
                    if (text.isNotEmpty()) i.putExtra(Intent.EXTRA_TEXT, text)
                    runOnUiThread { startActivity(Intent.createChooser(i, null)) }
                } catch (e: Throwable) { js("window.__saved&&__saved('share',false)") }
            }
        }

        @JavascriptInterface
        fun bar(color: String, lightIcons: Boolean) {
            runOnUiThread {
                try {
                    val c = Color.parseColor(color)
                    setBar(c, lightIcons)
                    web.setBackgroundColor(c)
                    root.setBackgroundColor(c)
                    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(c))
                    getSharedPreferences("tb", Context.MODE_PRIVATE).edit().putInt("bg", c).apply()
                } catch (e: Exception) {}
            }
        }
    }

    private fun askAlways() {
        if (AutoShift.canBackground(this)) { AutoShift.apply(this); js("window.__auto&&__auto()"); return }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 6); return }
        if (Build.VERSION.SDK_INT < 29) return
        val sp = getSharedPreferences("tb", Context.MODE_PRIVATE)
        // если человек уже отказал дважды, телефон окно не покажет: открываем настройки приложения
        if (sp.getBoolean("bgAsked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        else { sp.edit().putBoolean("bgAsked", true).apply(); requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 7) }
    }

    // При первом запуске сразу просим геолокацию, уведомления, камеру и доступ к фото/видео
    private fun askStartupPermissions() {
        val list = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= 33) {
            list += Manifest.permission.POST_NOTIFICATIONS
            list += Manifest.permission.READ_MEDIA_IMAGES
            list += Manifest.permission.READ_MEDIA_VIDEO
        } else {
            list += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val need = list.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 3)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            pendingCallback?.invoke(pendingOrigin, grantResults.any { it == PackageManager.PERMISSION_GRANTED }, false)
            pendingCallback = null
        }
        if (requestCode == 6 && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) askAlways()
        if (requestCode == 7) { AutoShift.apply(this); js("window.__auto&&__auto()") }
        if (requestCode == 4) {
            val r = pendingWeb; pendingWeb = null
            if (r != null) { if (missing(r).isEmpty()) r.grant(r.resources) else r.deny() }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 2) {
            var out: Array<Uri>? = null
            if (resultCode == RESULT_OK && data != null) {
                val c = data.clipData
                out = if (c != null && c.itemCount > 0) Array(c.itemCount) { c.getItemAt(it).uri } else data.data?.let { arrayOf(it) }
            }
            fileCallback?.onReceiveValue(out)
            fileCallback = null
        } else if (requestCode == 5) {
            val r = (if (resultCode == RESULT_OK) data?.getStringExtra("r") else null) ?: ""
            js("window.__cam&&__cam(" + org.json.JSONObject.quote(camId) + "," + org.json.JSONObject.quote(r) + ")")
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

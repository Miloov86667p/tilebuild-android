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

class MainActivity : Activity() {

    companion object {
        var inst: MainActivity? = null
        fun sendTokenToPage(t: String) {
            val a = inst ?: return
            a.runOnUiThread { a.web.evaluateJavascript("window.tbPush&&tbPush('" + t.replace("'", "") + "')", null) }
        }
    }

    // Адрес вашего сайта (после публикации web/index.html), например https://obekt.netlify.app
    private val appUrl = BuildConfig.SITE_URL

    private lateinit var web: WebView
    private var pendingOrigin: String = ""
    private var pendingCallback: GeolocationPermissions.Callback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inst = this
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        // Цвет, который сайт запомнил для текущей темы (чтобы при запуске и перезагрузке не мигал белый фон)
        val savedBg = getSharedPreferences("tb", Context.MODE_PRIVATE).getInt("bg", if (night) Color.BLACK else Color.parseColor("#F3F0EA"))
        setBar(savedBg, savedBg != Color.BLACK)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(savedBg))
        askStartupPermissions()
        web = WebView(this)
        web.setBackgroundColor(savedBg)
        setContentView(web, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        web.addJavascriptInterface(Bridge(), "TBBridge")
        web.settings.javaScriptEnabled = true
        web.settings.textZoom = (resources.configuration.fontScale * 100).toInt().coerceIn(80, 200)
        web.settings.domStorageEnabled = true
        web.settings.setGeolocationEnabled(true)

        web.webViewClient = object : WebViewClient() {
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
                    startActivityForResult(params.createIntent(), 2)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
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
        if (appUrl.contains("ВАШ-САЙТ")) {
            web.loadData("<h3 style='font-family:sans-serif;padding:24px'>Не указан адрес сайта. Впишите его в app/build.gradle.kts (SITE_URL) и соберите приложение заново.</h3>", "text/html; charset=utf-8", "UTF-8")
        } else web.loadUrl(appUrl)
    }

    override fun onResume() {
        super.onResume()
        try { Updater.maybeCheck(this) } catch (e: Throwable) {}
        try { if (TeamWidget.ids(this).isNotEmpty()) { WidgetWorker.schedule(this); TeamWidget.arm(this); TeamWidget.refreshAsync(this, null) } } catch (e: Throwable) {}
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
        fun isDark(): Boolean = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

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

        // Доступ для виджета на рабочем столе (сайт передаёт после входа в аккаунт)
        @JavascriptInterface
        fun saveAuth(json: String) {
            try { TeamWidget.saveAuth(this@MainActivity, json) } catch (e: Throwable) {}
        }

        @JavascriptInterface
        fun clearAuth() {
            try { TeamWidget.clearAuth(this@MainActivity) } catch (e: Throwable) {}
        }

        @JavascriptInterface
        fun bar(color: String, lightIcons: Boolean) {
            runOnUiThread {
                try {
                    val c = Color.parseColor(color)
                    setBar(c, lightIcons)
                    web.setBackgroundColor(c)
                    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(c))
                    getSharedPreferences("tb", Context.MODE_PRIVATE).edit().putInt("bg", c).apply()
                } catch (e: Exception) {}
            }
        }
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
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 2) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

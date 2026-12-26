package com.obekt.tracker

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Камера TileBuild: снимает самой камерой телефона (полное качество), а не кадром с экрана.
 * Работают все задние объективы: сверхширокий, основной и телекамеры. Если телефон при зуме сам не включил
 * телекамеру, приложение включает её; вплотную помогает «Макро» (сверхширокий объектив с автофокусом).
 * «Ночь» — ночной режим производителя, где он открыт приложениям. «Камера телефона» — родная камера со всеми
 * режимами: так доступны и те объективы, которые производитель от приложений прячет.
 * Зум щипком и кнопками, фокус по касанию, вспышка, сетка, несколько снимков подряд, видео удержанием.
 * Готовые файлы лежат в cache/cam, страница забирает их по адресу <сайт>/__cam/<имя>.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
class CamActivity : Activity(), LifecycleOwner {

    companion object {
        const val PATH = "/__cam/"
        private const val AMBER = 0xFFFFC93C.toInt()
        private const val TEAL = 0xFF2DD4BF.toInt()
        private const val ASK = 71
        private const val PICK = 72
        private const val STOCK = 73

        fun dir(c: Context) = File(c.cacheDir, "cam").apply { mkdirs() }

        fun clean(c: Context) {
            val old = System.currentTimeMillis() - 24 * 3600000L
            try { dir(c).listFiles()?.forEach { if (it.lastModified() < old) it.delete() } } catch (e: Throwable) {}
        }

        /** Файл снимка по адресу страницы; чужие имена и пути не пропускаем. */
        fun file(c: Context, u: Uri): File? {
            val p = u.path ?: return null
            if (!p.startsWith(PATH)) return null
            val n = p.substring(PATH.length)
            if (!Regex("[\\w-]+\\.[a-z0-9]{2,5}").matches(n)) return null
            return File(dir(c), n).takeIf { it.isFile }
        }

        fun mime(n: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.')) ?: "application/octet-stream"
    }

    private val reg = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = reg

    private val main = Handler(Looper.getMainLooper())
    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d + 0.5f).toInt()

    private var multi = false
    private var max = 1
    private var withVideo = false
    private var uk = false
    private fun t(r: String, u: String) = if (uk) u else r

    private lateinit var root: FrameLayout
    private lateinit var box: FrameLayout
    private lateinit var pv: PreviewView
    private lateinit var still: ImageView
    private lateinit var blink: View
    private lateinit var ring: FocusRing
    private lateinit var grid: GridView
    private lateinit var zoomBar: LinearLayout
    private lateinit var macroB: ImageView
    private lateinit var chip: TextView
    private lateinit var top: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var stripBox: HorizontalScrollView
    private lateinit var hint: TextView
    private lateinit var timer: TextView
    private lateinit var shut: ShutterView
    private lateinit var galB: ImageView
    private lateinit var doneB: TextView
    private lateinit var flipB: ImageView
    private lateinit var flashB: ImageView
    private lateinit var gridB: ImageView
    private lateinit var nightB: ImageView
    private lateinit var stockB: ImageView
    private lateinit var deny: LinearLayout

    private var prov: ProcessCameraProvider? = null
    private var cam: Camera? = null
    private var img: ImageCapture? = null
    private var vid: VideoCapture<Recorder>? = null
    private var rec: Recording? = null
    private var recAt = 0L
    private var front = false
    private var flash = 0          // 0 — авто, 1 — включена, 2 — выключена
    private var busy = false
    private var closed = false
    private var asked = false
    private val shots = ArrayList<File>()
    private var zMin = 1f
    private var zMax = 1f
    private var z = 1f
    private var zAnim: ValueAnimator? = null

    // объективы
    private var lenses: List<Lens> = emptyList()
    private var pin: Lens? = null           // объектив, который включило приложение (пусто — выбирает телефон)
    private var macro = false
    private var dig = 1f                    // обрезка кадра, когда объектив включён напрямую
    private val bad = HashSet<String>()     // объективы, которые не запустились
    private val bare = HashSet<String>()    // объективы, которым не подошёл первый способ запуска
    private var tries = 0
    private var gen = 0                     // номер запуска камеры
    @Volatile private var frames = 0
    @Volatile private var liveId: String? = null
    @Volatile private var liveF = 0f
    @Volatile private var fd = 0f
    @Volatile private var light = 0f
    private var swapping = false
    private var after: (() -> Unit)? = null
    private var later = false               // спуск нажали, пока менялся объектив
    private var said = ""
    private var touchAt = 0L
    private var chipDo: (() -> Unit)? = null
    private var odd = 0

    // ночной режим и родная камера
    private var ext: ExtensionsManager? = null
    private var night = false
    private var nightOk = false
    private var nightSaid = false
    private var dark = 0
    private var sysFile: File? = null
    private var turn: OrientationEventListener? = null
    private var rot = Surface.ROTATION_0
    private var tilt = 0f

    // ---------- жизнь экрана ----------

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        reg.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        multi = intent.getBooleanExtra("multi", false)
        max = intent.getIntExtra("max", 1).coerceIn(1, 20)
        withVideo = intent.getBooleanExtra("video", false)
        uk = intent.getBooleanExtra("uk", false)
        val p = getSharedPreferences("tbcam", Context.MODE_PRIVATE)
        flash = p.getInt("flash", 0)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        build(p.getBoolean("grid", false))
        setContentView(root)
        turn = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN || rec != null) return
                val r = when { o in 60..120 -> Surface.ROTATION_270; o in 150..210 -> Surface.ROTATION_180; o in 240..300 -> Surface.ROTATION_90; o <= 30 || o >= 330 -> Surface.ROTATION_0; else -> return }
                if (r == rot) return
                rot = r; img?.targetRotation = r; vid?.targetRotation = r
                val a = when (r) { Surface.ROTATION_90 -> 90f; Surface.ROTATION_270 -> -90f; Surface.ROTATION_180 -> 180f; else -> 0f }
                tilt = a
                for (v in listOf(galB, flipB, flashB, gridB, macroB, nightB, stockB)) v.animate().rotation(a).setDuration(220).start()
                for (i in 0 until zoomBar.childCount) zoomBar.getChildAt(i).animate().rotation(a).setDuration(220).start()
            }
        }
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.CAMERA
        if (withVideo && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.RECORD_AUDIO
        if (need.isEmpty()) open() else { asked = true; requestPermissions(need.toTypedArray(), ASK) }
    }

    override fun onStart() { super.onStart(); reg.handleLifecycleEvent(Lifecycle.Event.ON_START) }
    override fun onResume() {
        super.onResume(); reg.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        try { turn?.enable() } catch (e: Throwable) {}
        if (prov == null && !asked && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open()
    }
    override fun onPause() { stopRec(); turn?.disable(); reg.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE); super.onPause() }
    override fun onStop() { reg.handleLifecycleEvent(Lifecycle.Event.ON_STOP); super.onStop() }
    override fun onDestroy() { closed = true; reg.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY); super.onDestroy() }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (code != ASK) return
        asked = false
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open() else deny.visibility = View.VISIBLE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { leave() }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        if (k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_CAMERA) { if (e.repeatCount == 0) shoot(); return true }
        return super.onKeyDown(k, e)
    }

    /** Закрыть: сделанные снимки не теряем. */
    private fun leave() { if (rec != null) stopRec() else if (shots.isNotEmpty()) finishWith(shots) else { setResult(RESULT_CANCELED); end() } }

    private fun end() { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out) }

    private fun finishWith(l: List<File>, gallery: Boolean = false) {
        if (closed) return
        closed = true
        val a = JSONArray()
        for (f in l) a.put(JSONObject().put("n", f.name).put("t", mime(f.name)))
        setResult(RESULT_OK, Intent().putExtra("r", JSONObject().put("f", a).put("g", gallery).toString()))
        end()
    }

    // ---------- камера ----------

    private fun open() {
        deny.visibility = View.GONE
        if (lenses.isEmpty()) lenses = try { Lenses.read(cm()) } catch (e: Throwable) { emptyList() }
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({ try { prov = f.get(); bind(); extras() } catch (e: Throwable) { fail() } }, mainExecutor())
    }

    /** Ночной режим производителя: Samsung, Pixel, Xiaomi, OPPO, Honor и другие открывают его приложениям. */
    private fun extras() {
        val p = prov ?: return
        try {
            val f = ExtensionsManager.getInstanceAsync(this, p)
            f.addListener({
                try { ext = f.get(); nightOk = !closed && ext!!.isExtensionAvailable(CameraSelector.DEFAULT_BACK_CAMERA, ExtensionMode.NIGHT) } catch (e: Throwable) { nightOk = false }
                if (!closed) markNight()
            }, mainExecutor())
        } catch (e: Throwable) {}
    }

    private fun markNight() {
        nightB.visibility = if (nightOk && !front) View.VISIBLE else View.GONE
        nightB.setColorFilter(if (night) AMBER else Color.WHITE); nightB.isSelected = night
        nightB.contentDescription = if (night) t("Ночной режим включён", "Нічний режим увімкнено") else t("Ночной режим", "Нічний режим")
    }

    private fun setNight(on: Boolean) {
        if (busy || rec != null || swapping || !nightOk) return
        nightSaid = true; night = on; swap(null, z.coerceAtLeast(zMin)); markNight()
    }

    /** Родная камера телефона: все её режимы и объективы, снимок возвращается сюда. */
    private fun stock() {
        if (busy || rec != null || swapping || closed || multi && shots.size >= max) return
        val f = File(dir(this), "s" + System.currentTimeMillis() + ".jpg")
        try {
            val u = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.cam", f)
            val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.clipData = android.content.ClipData.newRawUri("", u)
            chip(null); freeze(); gen++; prov?.unbindAll(); cam = null; img = null; vid = null; sysFile = f
            @Suppress("DEPRECATION") startActivityForResult(i, STOCK)
        } catch (e: Throwable) { sysFile = null; toast(t("Камера телефона не открылась", "Камера телефону не відкрилася")); thaw(); bind() }
    }

    private fun stockBack(ok: Boolean) {
        val f = sysFile ?: return; sysFile = null
        if (ok && f.length() > 1000) {
            if (!multi) return finishWith(listOf(f))
            shots += f; drawShots()
            if (shots.size >= max) return finishWith(shots)
        } else f.delete()
        main.post { if (!closed) { z = 1f; night = false; pin = null; macro = false; bind(); markNight(); main.postDelayed({ if (!swapping) thaw() }, 900) } }
    }

    private fun cm() = getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private fun mainExecutor() = java.util.concurrent.Executor { main.post(it) }

    private fun fail() {
        if (closed) return
        closed = true
        setResult(RESULT_OK, Intent().putExtra("r", "{\"err\":\"cam\"}")); end()
    }

    private fun byId(id: String) = CameraSelector.Builder().addCameraFilter { l -> l.filter { Camera2CameraInfo.from(it).cameraId == id } }.build()

    private fun bind() {
        val p = prov ?: return
        if (closed) return
        if (front) { pin = null; night = false }
        if (pin == null) macro = false else night = false
        val n = pin
        var sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else if (n != null) byId(n.open) else CameraSelector.DEFAULT_BACK_CAMERA
        if (!has(p, sel)) {
            if (n != null) { bad += n.id; pin = null; return bind() }
            front = !front; sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA; if (!has(p, sel)) return fail()
        }
        flipB.visibility = if (has(p, CameraSelector.DEFAULT_BACK_CAMERA) && has(p, CameraSelector.DEFAULT_FRONT_CAMERA)) View.VISIBLE else View.INVISIBLE
        val my = ++gen; val nt = night && nightOk && ext != null
        if (nt) try { sel = ext!!.getExtensionEnabledCameraSelector(CameraSelector.DEFAULT_BACK_CAMERA, ExtensionMode.NIGHT) } catch (e: Throwable) { night = false; nightOk = false; return bind() }
        frames = 0; dark = 0; liveId = null; liveF = 0f; fd = 0f; light = 0f; odd = 0
        val r43 = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val ph = n?.phys
        fun only(b: ResolutionSelector.Builder, photo: Boolean): ResolutionSelector {
            if (ph != null) { val can = Lenses.sizes(cm(), ph, photo).toHashSet(); if (can.isNotEmpty()) b.setResolutionFilter { l, _ -> l.filter { it in can }.ifEmpty { l } } }
            return b.build()
        }
        val pb = Preview.Builder().setResolutionSelector(only(ResolutionSelector.Builder().setAspectRatioStrategy(r43), false))
        val ib = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setJpegQuality(95)
            .setResolutionSelector(only(ResolutionSelector.Builder().setAspectRatioStrategy(r43)
                .setResolutionStrategy(ResolutionStrategy(Size(4096, 3072), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)), true))
            .setTargetRotation(rot)
        if (!nt) Camera2Interop.Extender(pb).setSessionCaptureCallback(watch(my, ph))
        if (ph != null && Build.VERSION.SDK_INT >= 28) { Camera2Interop.Extender(pb).setPhysicalCameraId(ph); Camera2Interop.Extender(ib).setPhysicalCameraId(ph) }
        val pre = pb.build(); val ic = ib.build()
        p.unbindAll(); vid = null
        cam = null
        if (n != null || pinned) try { hints(p, n?.open ?: "", ph == null || n.id in bare); pinned = n != null } catch (e: Throwable) {}
        if (withVideo && ph == null && !nt) try {
            val q = QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD), FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
            val v = VideoCapture.withOutput(Recorder.Builder().setQualitySelector(q).setTargetVideoEncodingBitRate(6_000_000).build())
            v.targetRotation = rot
            cam = p.bindToLifecycle(this, sel, pre, ic, v); vid = v
        } catch (e: Throwable) { try { p.unbindAll() } catch (x: Throwable) {} }
        if (cam == null) try { cam = p.bindToLifecycle(this, sel, pre, ic) } catch (e: Throwable) {
            if (nt) { night = false; nightOk = false; return bind() }
            if (n == null) return fail()
            bad += n.id; pin = null; return bind()
        }
        pre.setSurfaceProvider(pv.surfaceProvider)
        img = ic
        val me = cam!!
        hint.visibility = if (canVideo()) View.VISIBLE else View.INVISIBLE
        flashB.visibility = if (me.cameraInfo.hasFlashUnit()) View.VISIBLE else View.INVISIBLE
        setFlash(flash)
        val s = me.cameraInfo.zoomState
        if (n == null) { dig = 1f; s.value?.let { zMin = it.minZoomRatio; zMax = it.maxZoomRatio } }
        scale(); pills()
        setZoom(if (swapping) z else 1f)
        s.observe(this) { st ->
            if (st == null || cam !== me || pin != null) return@observe
            if (st.minZoomRatio != zMin || st.maxZoomRatio != zMax) { zMin = st.minZoomRatio; zMax = st.maxZoomRatio; pills() }
            z = st.zoomRatio; mark()
        }
        // объектив включён, но картинки нет — возвращаем обычный режим
        if (nt) {
            // у ночного режима свой конвейер: о картинке узнаём по экрану
            pv.previewStreamState.observe(this) { if (my == gen && it == PreviewView.StreamState.STREAMING && frames == 0) { frames = 9; main.postDelayed({ if (my == gen && swapping) landed() }, 350) } }
            main.postDelayed({ if (my == gen && frames == 0 && !closed && reg.currentState.isAtLeast(Lifecycle.State.RESUMED)) { night = false; nightOk = false; bind(); markNight() } }, 4500)
        }
        if (n != null) {
            val no = Runnable { if (my == gen && frames < 3 && !closed && reg.currentState.isAtLeast(Lifecycle.State.RESUMED)) { if (ph != null && bare.add(n.id)) bind() else { bad += n.id; pin = null; bind() } } }
            main.postDelayed(no, 2500)
            me.cameraInfo.cameraState.observe(this) { if (my == gen && it?.error?.code == CameraState.ERROR_STREAM_CONFIG) { main.removeCallbacks(no); main.post(no) } }
        }
        settle(900)
        val sp = getSharedPreferences("tbcam", Context.MODE_PRIVATE)
        if (!sp.getBoolean("stockTip", false)) main.postDelayed({ if (my == gen && !closed && rec == null && chipDo == null) { sp.edit().putBoolean("stockTip", true).apply(); chip(t("Телефон вверху — родная камера со всеми режимами", "Телефон угорі — рідна камера з усіма режимами")); chip.removeCallbacks(hideChip); chip.postDelayed(hideChip, 5000) } }, 1600)
    }

    private var pinned = false
    private var plans: Map<*, *>? = null

    /**
     * CameraX 1.4 помечает потоки «назначением» по общей камере, а отдельный объектив внутри неё такие метки часто
     * не понимает, и камера не запускается («stream use case not supported»). Для прямого запуска объектива метки выключаем.
     * Настройки для этого в библиотеке нет, поэтому меняем её внутренний признак; не вышло — работает обычный режим.
     */
    private fun hints(p: ProcessCameraProvider, id: String, on: Boolean) {
        val map = plans ?: run {
            var row: List<Any> = listOf(p); val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>()); var hit: Map<*, *>? = null
            for (step in 0..4) {
                val next = ArrayList<Any>()
                for (o in row) {
                    var c: Class<*>? = o.javaClass
                    while (c != null && c.name.startsWith("androidx.camera.")) {
                        for (f in c.declaredFields) {
                            val v = try { f.isAccessible = true; f.get(o) } catch (e: Throwable) { null } ?: continue
                            if (v is Map<*, *>) { if (v.values.firstOrNull()?.javaClass?.simpleName == "SupportedSurfaceCombination") hit = v }
                            else if (v.javaClass.name.startsWith("androidx.camera.") && seen.add(v)) next += v
                        }
                        c = c.superclass
                    }
                }
                if (hit != null) break
                row = next
            }
            hit?.also { plans = it } ?: return
        }
        for ((k, v) in map) {
            if (v == null) continue
            val f = v.javaClass.getDeclaredField("mIsStreamUseCaseSupported"); f.isAccessible = true
            if (k == id && !on) { if (f.getBoolean(v)) { f.setBoolean(v, false); muted += v } }
            else if (muted.remove(v)) f.setBoolean(v, true)
        }
    }
    private val muted: MutableSet<Any> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    private fun has(p: ProcessCameraProvider, s: CameraSelector) = try { p.hasCamera(s) } catch (e: Throwable) { false }
    private fun canVideo() = withVideo && (vid != null || pin?.phys != null || night)

    // ---------- объективы ----------

    /** Следит за кадрами: какой объектив работает, далеко ли предмет, темно ли. */
    private fun watch(my: Int, ph: String?) = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, q: CaptureRequest, t: TotalCaptureResult) {
            if (my != gen) return
            val n = ++frames
            if (n != 6 && n % 8 != 0) return
            try {
                @Suppress("DEPRECATION")
                val r: CaptureResult = (if (ph != null && Build.VERSION.SDK_INT >= 28) t.physicalCameraResults[ph] else null) ?: t
                fd = r.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f
                liveF = r.get(CaptureResult.LENS_FOCAL_LENGTH) ?: 0f
                liveId = ph ?: if (Build.VERSION.SDK_INT >= 29) t.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null
                light = (r.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0) * ((r.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L) / 1e9f)
            } catch (e: Throwable) {}
            main.post { if (my == gen && !closed) tickCam(n) }
        }
    }

    private fun live(): Lens? = pin ?: if (front) null else Lenses.live(lenses, liveId, liveF)

    private var thinkAt = 0L
    private fun settle(ms: Long = 650) { thinkAt = android.os.SystemClock.uptimeMillis() + ms }

    private fun tickCam(n: Int) {
        if (n >= 6 && swapping) landed()
        if (front || busy || rec != null || swapping || lenses.size < 2) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now < thinkAt || zAnim?.isRunning == true) return
        val d = Lenses.think(lenses, z, pin, macro, live(), fd, light, bad, tries)
        val t = Lenses.tele(lenses, z, bad)
        // решение должно продержаться несколько проверок подряд, чтобы объективы не прыгали
        if (d == Lenses.Do.STAY) { odd = 0; if (chipDo != null && !(nightSaid && light > 20f && z < 1.3f)) chip(null) } else odd++
        when (d) {
            Lenses.Do.PIN -> if (odd >= 2 && t != null) swap(t, z)
            Lenses.Do.OFFER -> if (odd >= 3 && t != null && chipDo == null) chip(t("Включить телекамеру ", "Увімкнути телекамеру ") + num(t.x) + "×") { tries = 0; swap(t, z) }
            Lenses.Do.AUTO -> if (odd >= 3) { tries++; swap(null, z) }
            Lenses.Do.MACRO -> if (odd >= 4 && chipDo == null) chip(t("Слишком близко · включить макро", "Надто близько · увімкнути макро")) { setMacro(true) }
            else -> {}
        }
        // темно: один раз предлагаем ночной режим
        if (d == Lenses.Do.STAY && nightOk && !night && !nightSaid && !macro && pin == null && light > 30f) { if (++dark >= 5) { nightSaid = true; chip(t("Темно · включить ночной режим", "Темно · увімкнути нічний режим")) { setNight(true) }; chip.postDelayed(hideChip, 5000); return } } else dark = 0
        // после зума коротко показываем, какой камерой снимаем
        val l = live()
        if (l != null && d == Lenses.Do.STAY && l.id != said) { val first = said.isEmpty(); said = l.id; if (!first && now - touchAt < 4000) chip(name(l)) }
    }

    private fun name(l: Lens) = when { macro && pin === l -> t("Макро: поднесите телефон ближе", "Макро: піднесіть телефон ближче"); l.x < 0.9f -> t("Сверхширокая камера", "Надширока камера"); l.x > 1.3f -> t("Телекамера ", "Телекамера ") + num(l.x) + "×"; else -> t("Основная камера", "Основна камера") }

    /** Плашка над зумом: подсказка сама исчезает, предложение ждёт нажатия. */
    private fun chip(s: String?, on: (() -> Unit)? = null) {
        chip.animate().cancel(); chip.removeCallbacks(hideChip); chipDo = on
        if (s == null) { hideChip.run(); return }
        chip.text = s; chip.isClickable = on != null
        chip.setTextColor(if (on != null) 0xFF04211E.toInt() else Color.WHITE); chip.background = round(if (on != null) TEAL else 0x99000000.toInt(), 17)
        if (chip.visibility != View.VISIBLE) { chip.alpha = 0f; chip.translationY = 8 * d; chip.visibility = View.VISIBLE }
        chip.animate().alpha(1f).translationY(0f).setDuration(180).withEndAction(null).start()
        if (on == null) chip.postDelayed(hideChip, 1700)
    }
    private val hideChip = Runnable { chipDo = null; chip.animate().alpha(0f).setDuration(180).withEndAction { chip.visibility = View.GONE }.start() }

    /** Сменить объектив: последний кадр остаётся на экране размытым, пока не пойдёт новая картинка. */
    private fun swap(l: Lens?, v: Float, then: (() -> Unit)? = null) {
        if (closed || rec != null || busy) return
        zAnim?.cancel(); chip(null)
        freeze(); swapping = true; after = then
        pin = l; if (l == null) macro = false; z = v; said = ""
        val my = gen + 1
        bind(); markMacro()
        main.postDelayed({ if (swapping && gen >= my) landed() }, 6000)
    }

    private fun freeze() {
        try { pv.bitmap?.let { still.setImageBitmap(it); still.scaleX = pv.scaleX; still.scaleY = pv.scaleY; still.alpha = 1f; still.visibility = View.VISIBLE; if (Build.VERSION.SDK_INT >= 31) still.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(9 * d, 9 * d, android.graphics.Shader.TileMode.CLAMP)) } } catch (e: Throwable) {}
    }
    private fun thaw() { still.visibility = View.GONE; still.alpha = 1f; still.scaleX = 1f; still.scaleY = 1f; if (Build.VERSION.SDK_INT >= 31) still.setRenderEffect(null) }

    private fun landed() {
        swapping = false; settle(700)
        still.animate().alpha(0f).setStartDelay(60).setDuration(200).withEndAction { thaw() }.start()
        pin?.let { said = it.id; chip(name(it)) }
        if (night) chip(t("Ночной режим: держите телефон ровно", "Нічний режим: тримайте телефон рівно"))
        val a = after; after = null; a?.invoke()
        if (later) { later = false; shoot() }
    }

    private fun setMacro(on: Boolean) {
        val l = Lenses.macro(lenses, bad) ?: return
        if (busy || rec != null || swapping) return
        macro = on; night = false; markNight(); touchAt = android.os.SystemClock.uptimeMillis()
        swap(if (on) l else null, if (on) z.coerceIn(1f, 2f) else 1f)
    }
    private fun markMacro() {
        macroB.visibility = if (!front && Lenses.macro(lenses, bad) != null) View.VISIBLE else View.GONE
        macroB.setColorFilter(if (macro) AMBER else Color.WHITE); macroB.isSelected = macro
        macroB.contentDescription = if (macro) t("Макро включено", "Макро увімкнено") else t("Макро", "Макро")
    }

    /** Кнопка приближения: где нужно, сразу включаем нужный объектив. */
    private fun aim(v: Float) {
        if (swapping || busy) return
        touchAt = android.os.SystemClock.uptimeMillis(); tries = 0; said = said.ifEmpty { live()?.id ?: "-" }
        val p = pin; val tl = Lenses.tele(lenses, v, bad)
        val want = when {
            front -> null
            v < zMin - 0.04f -> lenses.firstOrNull { it.x < 0.95f && it.id !in bad }
            tl != null && v > zMax + 0.01f -> tl
            tl != null && p != null && p.x > 1.3f && v / tl.x < 1.6f -> tl
            else -> null
        }
        if (want != null && night) { night = false; markNight() }
        if (want?.id != p?.id || macro) { macro = false; swap(want, v) } else { zoomTo(v); settle() }
    }

    /** Список камер телефона: долгое нажатие на кнопки зума. */
    private fun about() {
        val s = StringBuilder()
        for (l in lenses) { val m = macro; macro = false; s.append(if (live()?.id == l.id) "●  " else "○  ").append(name(l)).append(if (l.id in bad) t("  (не запустилась)", "  (не запустилася)") else "").append('\n'); macro = m }
        s.append('\n').append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE).append(String.format(Locale.US, "\n%.1f–%.0f×", zMin, zMax))
        for (l in lenses) s.append(String.format(Locale.US, "\n%s/%s: %.0f mm, %.1f D", l.open, l.phys ?: "-", l.mm, l.near))
        s.append(String.format(Locale.US, "\nid %s, f %.2f, %.1f D, %.1f", liveId ?: "-", liveF, fd, light))
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(t("Камеры телефона", "Камери телефону")).setMessage(s).setPositiveButton("OK", null).show()
    }

    private fun setFlash(f: Int) {
        flash = f
        flashB.setImageResource(when (f) { 1 -> R.drawable.cam_flash; 2 -> R.drawable.cam_flash_off; else -> R.drawable.cam_flash_auto })
        flashB.setColorFilter(if (f == 1) AMBER else Color.WHITE)
        flashB.contentDescription = when (f) { 1 -> t("Вспышка включена", "Спалах увімкнено"); 2 -> t("Вспышка выключена", "Спалах вимкнено"); else -> t("Вспышка авто", "Спалах авто") }
        img?.flashMode = when (f) { 1 -> ImageCapture.FLASH_MODE_ON; 2 -> ImageCapture.FLASH_MODE_OFF; else -> ImageCapture.FLASH_MODE_AUTO }
    }

    // ---------- зум ----------

    private fun num(v: Float): String { val s = String.format(Locale.US, if (v < 9.95f) "%.1f" else "%.0f", v); return s.removeSuffix(".0").replace('.', ',') }

    private fun pills() {
        val far = if (front) emptyList() else lenses.filter { it.x > 1.3f && it.id !in bad }.map { it.x }
        if (pin == null) { uiMin = zMin; if (!front) lenses.firstOrNull { it.x < 0.95f && it.id !in bad }?.let { if (it.x < zMin - 0.04f) uiMin = it.x }; uiMax = maxOf(minOf(zMax, 30f), (far.lastOrNull() ?: 0f) * 2) }
        val l = ArrayList<Float>()
        if (uiMin < 0.95f) l += uiMin
        l += 1f
        // кнопки стоят на настоящих объективах, а если телекамеры нет — на обычных шагах
        if (far.isNotEmpty()) { l += far; if (uiMax >= 9.9f && far.last() <= 6f && l.size < 5) l += 10f }
        else for (x in listOf(2f, 3f, 5f, 10f)) if (x <= uiMax + 0.01f && (x != 3f || uiMax < 5f)) l += x
        markMacro()
        zoomBar.removeAllViews()
        zoomBar.visibility = if (l.size > 1) View.VISIBLE else View.GONE
        for (x in l) zoomBar.addView(TextView(this).apply {
            tag = x; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 13f; typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            rotation = tilt; contentDescription = t("Приближение ", "Наближення ") + num(x)
            setOnClickListener { tick(it); aim(x) }
            setOnLongClickListener { if (lenses.isNotEmpty()) about(); true }
        }, LinearLayout.LayoutParams(dp(42), dp(42)).also { it.setMargins(dp(2), dp(2), dp(2), dp(2)) })
        mark()
    }

    /** Активная кнопка показывает точное приближение. */
    private fun mark() {
        val n = zoomBar.childCount; if (n == 0) return
        var on = 0
        for (i in 0 until n) if (z >= (zoomBar.getChildAt(i).tag as Float) - 0.05f) on = i
        for (i in 0 until n) {
            val v = zoomBar.getChildAt(i) as TextView; val a = i == on
            v.text = if (a) num(z) + "×" else num(v.tag as Float)
            v.setTextColor(if (a) AMBER else Color.WHITE)
            v.background = if (a) round(0x8C000000.toInt(), 21) else null
            v.isSelected = a
        }
    }

    private var uiMin = 1f
    private var uiMax = 1f

    private fun lo() = pin?.x ?: zMin
    private fun hi() = pin?.let { minOf(it.x * 4f, 30f) } ?: zMax

    private fun setZoom(v: Float) {
        val c = cam ?: return; val p = pin
        z = v.coerceIn(lo(), maxOf(lo(), hi()))
        // объектив внутри общей камеры приближаем обрезкой кадра, отдельную камеру — её собственным зумом
        val r = if (p == null) z else z / p.x
        if (p?.phys != null) { dig = r; scale() } else { dig = 1f; scale(); try { c.cameraControl.setZoomRatio(c.cameraInfo.zoomState.value?.let { r.coerceIn(it.minZoomRatio, it.maxZoomRatio) } ?: r) } catch (e: Throwable) {} }
        mark()
    }

    private fun scale() { if (pv.scaleX != dig) { pv.scaleX = dig; pv.scaleY = dig } }

    private fun zoomTo(v: Float) {
        zAnim?.cancel()
        val a = ln(z.coerceAtLeast(0.1f)); val b = ln(v.coerceIn(lo(), maxOf(lo(), hi())))
        zAnim = ValueAnimator.ofFloat(a, b).apply { duration = 240; addUpdateListener { setZoom(exp(it.animatedValue as Float)) }; start() }
    }

    /** Щипок: за краем объектива переходим на соседний. */
    private fun pinch(k: Float) {
        if (swapping || busy) return
        zAnim?.cancel(); touchAt = android.os.SystemClock.uptimeMillis(); settle()
        if (said.isEmpty()) said = live()?.id ?: "-"
        val v = z * k; val p = pin
        if (rec == null && !front) {
            if (p != null && !macro && (if (p.x < 0.95f) v > 1.02f else v < p.x * 0.97f)) return swap(null, v)
            if (p == null && v < zMin * 0.99f && uiMin < zMin - 0.04f) return aim(uiMin)
        }
        setZoom(v)
    }

    // ---------- снимок ----------

    private fun shoot() {
        val ic = img ?: return
        if (busy || closed || rec != null || deny.visibility == View.VISIBLE) return
        if (multi && shots.size >= max) return
        if (swapping) { later = true; return }
        busy = true
        root.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        blink.alpha = 0.85f; blink.visibility = View.VISIBLE
        blink.animate().alpha(0f).setDuration(200).withEndAction { blink.visibility = View.GONE }.start()
        // в чате экран замирает на снятом кадре, пока фото сохраняется
        if (!multi) try { pv.bitmap?.let { still.animate().cancel(); thaw(); still.setImageBitmap(it); still.scaleX = pv.scaleX; still.scaleY = pv.scaleY; still.visibility = View.VISIBLE } } catch (e: Throwable) {}
        val cut = dig
        shut.wait(true); if (night) chip(t("Не двигайте телефон…", "Не рухайте телефон…"))
        val f = File(dir(this), "p" + System.currentTimeMillis() + ".jpg")
        val o = ImageCapture.OutputFileOptions.Builder(f).setMetadata(ImageCapture.Metadata().also { it.isReversedHorizontal = front }).build()
        ic.takePicture(o, mainExecutor(), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                if (cut < 1.02f) return got(f)
                thread { crop(f, cut); main.post { got(f) } }
            }
            private fun got(f: File) {
                busy = false; shut.wait(false)
                if (closed) return
                if (!multi) { finishWith(listOf(f)); return }
                shots += f; drawShots()
                if (shots.size >= max) finishWith(shots)
            }
            override fun onError(e: ImageCaptureException) {
                busy = false; shut.wait(false); thaw()
                toast(t("Не получилось, снимите ещё раз", "Не вдалося, зніміть ще раз"))
            }
        })
    }

    /** Вырезать середину снимка: на фото ровно то, что было на экране. */
    private fun crop(f: File, k: Float) {
        try {
            val o = ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
            @Suppress("DEPRECATION") val r = BitmapRegionDecoder.newInstance(f.path, false) ?: return
            val w = (r.width / k).toInt(); val h = (r.height / k).toInt(); val x = (r.width - w) / 2; val y = (r.height - h) / 2
            val op = BitmapFactory.Options(); if (Build.VERSION.SDK_INT >= 26) op.inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
            val b = r.decodeRegion(Rect(x, y, x + w, y + h), op); r.recycle()
            val n = File(f.path + ".tmp")
            n.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            ExifInterface(n.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, o.toString()); saveAttributes() }
            if (n.length() > 0) n.renameTo(f)
        } catch (e: Throwable) {}
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    private fun thumb(f: File, px: Int): Bitmap? = try {
        val o = BitmapFactory.Options().also { it.inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().also { it.inSampleSize = maxOf(1, minOf(o.outWidth, o.outHeight) / px) })
        val a = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6, 5 -> 90f; 3, 4 -> 180f; 8, 7 -> 270f; else -> 0f }
        if (a == 0f || b == null) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().also { it.postRotate(a) }, true)
    } catch (e: Throwable) { null }

    private fun drawShots() {
        strip.removeAllViews()
        for (f in shots) {
            val v = FrameLayout(this)
            v.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clip(this, 12); setBackgroundColor(0xFF222222.toInt()); val i = this; thread { val b = thumb(f, dp(54)); main.post { i.setImageBitmap(b) } } }, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.BOTTOM or Gravity.START))
            v.addView(ImageView(this).apply { setImageResource(R.drawable.cam_close); background = round(0xE6000000.toInt(), 11); setPadding(dp(5), dp(5), dp(5), dp(5)) }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END))
            v.contentDescription = t("Убрать снимок", "Прибрати знімок")
            v.setOnClickListener { tick(it); shots.remove(f); f.delete(); drawShots() }
            strip.addView(v, LinearLayout.LayoutParams(dp(61), dp(61)).also { it.rightMargin = dp(6) })
        }
        stripBox.visibility = if (shots.isEmpty()) View.INVISIBLE else View.VISIBLE
        stripBox.post { stripBox.fullScroll(View.FOCUS_RIGHT) }
        doneB.visibility = if (shots.isEmpty()) View.GONE else View.VISIBLE
        doneB.text = t("Готово · ", "Готово · ") + shots.size
        galB.visibility = if (shots.isEmpty()) View.VISIBLE else View.GONE
    }

    // ---------- видео ----------

    private fun startRec(): Boolean {
        val v = vid ?: return false
        if (busy || rec != null || closed) return false
        val f = File(dir(this), "v" + System.currentTimeMillis() + ".mp4")
        try {
            var p = v.output.prepareRecording(this, FileOutputOptions.Builder(f).setDurationLimitMillis(120_000).setFileSizeLimit(95L * 1024 * 1024).build())
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) p = p.withAudioEnabled()
            if (flash == 1) cam?.cameraControl?.enableTorch(true)
            rec = p.start(mainExecutor()) { e ->
                if (e is VideoRecordEvent.Status) { val s = e.recordingStats.recordedDurationNanos / 1_000_000_000L; timer.text = String.format(Locale.US, "%d:%02d", s / 60, s % 60); shut.progress(s / 120f) }
                if (e is VideoRecordEvent.Finalize) {
                    rec = null; shut.rec(false); chrome(true); timer.visibility = View.GONE
                    try { cam?.cameraControl?.enableTorch(false) } catch (x: Throwable) {}
                    val ok = f.length() > 20000 && (!e.hasError() || e.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED || e.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED || e.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE)
                    if (ok) finishWith(listOf(f)) else { f.delete(); toast(t("Видео не записалось", "Відео не записалося")) }
                }
            }
        } catch (e: Throwable) { rec = null; return false }
        recAt = System.currentTimeMillis()
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        timer.text = "0:00"; timer.visibility = View.VISIBLE; shut.rec(true); chrome(false)
        return true
    }

    private fun stopRec() { val r = rec ?: return; val wait = 700 - (System.currentTimeMillis() - recAt); if (wait > 0) main.postDelayed({ try { r.stop() } catch (e: Throwable) {} }, wait) else try { r.stop() } catch (e: Throwable) {} }

    /** Во время записи лишние кнопки прячем. */
    private fun chrome(on: Boolean) { if (!on) chip(null); macroB.isEnabled = on; for (v in listOf(galB, flipB, top.getChildAt(0), gridB, flashB, macroB, nightB, stockB)) v.animate().alpha(if (on) 1f else 0f).setDuration(160).start(); hint.alpha = if (on) 1f else 0f }

    // ---------- галерея ----------

    private fun pick() {
        val n = if (multi) max - shots.size else 10
        var i: Intent? = null
        if (Build.VERSION.SDK_INT >= 33) {
            i = Intent(MediaStore.ACTION_PICK_IMAGES); if (!withVideo) i.type = "image/*"
            if (n > 1) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(n, MediaStore.getPickImagesMaxLimit()))
            if (i.resolveActivity(packageManager) == null) i = null
        }
        if (i == null) i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).also {
            it.type = if (withVideo) "*/*" else "image/*"; if (withVideo) it.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")); it.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, n > 1)
        }
        try { @Suppress("DEPRECATION") startActivityForResult(i, PICK) } catch (e: Throwable) { toast(t("Галерея не открылась", "Галерея не відкрилася")) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(q: Int, r: Int, data: Intent?) {
        if (q == STOCK) return stockBack(r == RESULT_OK)
        if (q != PICK || r != RESULT_OK || data == null) return
        val c = data.clipData; val n = if (multi) max - shots.size else 10
        val l = if (c != null && c.itemCount > 0) (0 until c.itemCount).map { c.getItemAt(it).uri } else listOfNotNull(data.data)
        if (l.isEmpty()) return
        busy = true; shut.wait(true)
        thread {
            val out = ArrayList<File>()
            l.take(n).forEachIndexed { k, u ->
                try {
                    val m = contentResolver.getType(u) ?: "image/jpeg"
                    val e = (MimeTypeMap.getSingleton().getExtensionFromMimeType(m) ?: "jpg").lowercase(Locale.US)
                    val f = File(dir(this), "g" + System.currentTimeMillis() + "_" + k + "." + e)
                    contentResolver.openInputStream(u)!!.use { a -> f.outputStream().use { b -> a.copyTo(b) } }
                    out += f
                } catch (e: Throwable) {}
            }
            main.post { busy = false; shut.wait(false); if (out.isEmpty()) toast(t("Не удалось открыть фото", "Не вдалося відкрити фото")) else finishWith(shots + out, true) }
        }
    }

    // ---------- вид ----------

    private fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = r * d }
    private fun clip(v: View, r: Int) { v.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(w: View, o: Outline) { o.setRoundRect(0, 0, w.width, w.height, r * d) } }; v.clipToOutline = true }
    private fun tick(v: View) { v.performHapticFeedback(if (Build.VERSION.SDK_INT >= 23) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.VIRTUAL_KEY) }
    private fun btn(icon: Int, desc: String, bg: Int, on: () -> Unit) = ImageView(this).apply {
        setImageResource(icon); contentDescription = desc; setPadding(dp(11), dp(11), dp(11), dp(11)); background = round(bg, 24)
        setOnClickListener { tick(it); on() }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun build(g: Boolean) {
        val fill = ViewGroup.LayoutParams.MATCH_PARENT; val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        root = object : FrameLayout(this) {
            override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); post { place() } }
        }
        root.setBackgroundColor(Color.BLACK)

        box = FrameLayout(this); clip(box, 22); box.setBackgroundColor(0xFF111113.toInt())
        pv = PreviewView(this); pv.implementationMode = PreviewView.ImplementationMode.COMPATIBLE; pv.scaleType = PreviewView.ScaleType.FILL_CENTER
        still = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        blink = View(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        ring = FocusRing(this); grid = GridView(this); grid.visibility = if (g) View.VISIBLE else View.GONE
        zoomBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = round(0x73000000, 24); setPadding(dp(2), dp(1), dp(2), dp(1)); visibility = View.GONE }
        for (v in listOf(pv, grid, still, ring, blink)) box.addView(v, FrameLayout.LayoutParams(fill, fill))
        box.addView(zoomBar, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = dp(12) })
        macroB = btn(R.drawable.cam_macro, t("Макро", "Макро"), 0x73000000) { setMacro(!macro) }.apply { visibility = View.GONE }
        box.addView(macroB, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.BOTTOM or Gravity.START).also { it.bottomMargin = dp(13); it.leftMargin = dp(12) })
        chip = TextView(this).apply { textSize = 14f; typeface = android.graphics.Typeface.create("sans-serif-medium", 0); gravity = Gravity.CENTER; setPadding(dp(14), dp(7), dp(14), dp(7)); visibility = View.GONE; setOnClickListener { val f = chipDo; if (f != null) { tick(it); chip(null); f() } } }
        box.addView(chip, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = dp(72) })
        root.addView(box, FrameLayout.LayoutParams(fill, fill))

        top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(10), 0) }
        top.addView(btn(R.drawable.cam_close, t("Закрыть", "Закрити"), 0) { leave() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        gridB = btn(R.drawable.cam_grid, t("Сетка", "Сітка"), 0) {
            val on = grid.visibility != View.VISIBLE; grid.visibility = if (on) View.VISIBLE else View.GONE; gridB.setColorFilter(if (on) AMBER else Color.WHITE)
            getSharedPreferences("tbcam", Context.MODE_PRIVATE).edit().putBoolean("grid", on).apply()
        }
        gridB.setColorFilter(if (g) AMBER else Color.WHITE)
        flashB = btn(R.drawable.cam_flash_auto, "", 0) { setFlash((flash + 1) % 3); getSharedPreferences("tbcam", Context.MODE_PRIVATE).edit().putInt("flash", flash).apply() }
        nightB = btn(R.drawable.cam_night, t("Ночной режим", "Нічний режим"), 0) { setNight(!night) }.apply { visibility = View.GONE }
        stockB = btn(R.drawable.cam_phone, t("Камера телефона", "Камера телефону"), 0) { stock() }
        top.addView(stockB, LinearLayout.LayoutParams(dp(48), dp(48))); top.addView(nightB, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(gridB, LinearLayout.LayoutParams(dp(48), dp(48))); top.addView(flashB, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top, FrameLayout.LayoutParams(fill, dp(56)))
        timer = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; typeface = android.graphics.Typeface.create("sans-serif-medium", 0); background = round(0xFFE5382E.toInt(), 14); setPadding(dp(12), dp(4), dp(12), dp(4)); visibility = View.GONE }
        root.addView(timer, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        strip = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), 0, dp(12), 0) }
        stripBox = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip); visibility = View.INVISIBLE; overScrollMode = View.OVER_SCROLL_NEVER }
        hint = TextView(this).apply { text = t("Нажмите — фото, удерживайте — видео", "Натисніть — фото, утримуйте — відео"); setTextColor(0xB3FFFFFF.toInt()); textSize = 13f; gravity = Gravity.CENTER; visibility = View.INVISIBLE }
        if (multi) bottom.addView(stripBox, LinearLayout.LayoutParams(fill, dp(62)).also { it.bottomMargin = dp(12) })
        else bottom.addView(hint, LinearLayout.LayoutParams(fill, wrap).also { it.bottomMargin = dp(16) })
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(22), 0, dp(22), 0) }
        galB = btn(R.drawable.cam_gallery, t("Галерея", "Галерея"), 0x24FFFFFF) { pick() }
        doneB = TextView(this).apply { setTextColor(0xFF04211E.toInt()); textSize = 15f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD); background = round(TEAL, 24); gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); maxLines = 1; visibility = View.GONE; setOnClickListener { tick(it); finishWith(shots) } }
        val left = FrameLayout(this)
        left.addView(galB, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER_VERTICAL or Gravity.START))
        left.addView(doneB, FrameLayout.LayoutParams(wrap, dp(48), Gravity.CENTER_VERTICAL or Gravity.START))
        row.addView(left, LinearLayout.LayoutParams(0, dp(84), 1f))
        shut = ShutterView(this); shut.contentDescription = t("Снять", "Зняти")
        row.addView(shut, LinearLayout.LayoutParams(dp(84), dp(84)))
        val right = FrameLayout(this)
        flipB = btn(R.drawable.cam_flip, t("Другая камера", "Інша камера"), 0x24FFFFFF) {
            if (busy || rec != null || swapping) return@btn
            chip(null); pin = null; macro = false; night = false; said = ""; front = !front; markNight(); box.animate().scaleX(.96f).scaleY(.96f).alpha(.35f).setDuration(120).withEndAction { bind(); box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setStartDelay(160).start() }.setStartDelay(0).start()
        }
        right.addView(flipB, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER_VERTICAL or Gravity.END))
        row.addView(right, LinearLayout.LayoutParams(0, dp(84), 1f))
        bottom.addView(row, LinearLayout.LayoutParams(fill, wrap))
        root.addView(bottom, FrameLayout.LayoutParams(fill, wrap, Gravity.TOP))

        deny = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(36), 0, dp(36), 0); visibility = View.GONE; setBackgroundColor(0xFF111113.toInt()) }
        deny.addView(TextView(this).apply { text = t("Нет доступа к камере", "Немає доступу до камери"); setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD })
        deny.addView(TextView(this).apply { text = t("Разрешите камеру в настройках приложения, и съёмка заработает.", "Дозвольте камеру в налаштуваннях застосунку, і зйомка запрацює."); setTextColor(0xB3FFFFFF.toInt()); textSize = 15f; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(20)) })
        deny.addView(TextView(this).apply { text = t("Открыть настройки", "Відкрити налаштування"); setTextColor(0xFF04211E.toInt()); textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD; background = round(TEAL, 26); gravity = Gravity.CENTER; setPadding(dp(24), dp(14), dp(24), dp(14)); setOnClickListener { try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) } catch (e: Throwable) {} } }, LinearLayout.LayoutParams(wrap, wrap))
        box.addView(deny, FrameLayout.LayoutParams(fill, fill))

        root.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30) { val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); insT = b.top; insB = b.bottom }
            else @Suppress("DEPRECATION") { insT = i.systemWindowInsetTop; insB = i.systemWindowInsetBottom }
            place(); i
        }

        // щипок — зум, касание — фокус
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val sg = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(s: ScaleGestureDetector): Boolean { pinch(s.scaleFactor); return true }
        })
        var x0 = 0f; var y0 = 0f; var tap = false
        pv.setOnTouchListener { _, e ->
            sg.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; tap = true }
                MotionEvent.ACTION_POINTER_DOWN -> tap = false
                MotionEvent.ACTION_MOVE -> if (abs(e.x - x0) > slop || abs(e.y - y0) > slop) tap = false
                MotionEvent.ACTION_UP -> if (tap) focus(e.x, e.y)
            }
            true
        }

        // спуск: нажатие — фото, удержание — видео, палец вверх во время записи — зум
        var hold: Runnable? = null; var zy = 0f; var z0 = 1f; var down = false
        shut.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (rec != null) { stopRec(); return@setOnTouchListener true }
                    down = true; shut.press(true)
                    if (canVideo()) hold = Runnable {
                        hold = null
                        val go = { if (down) { zy = 0f; z0 = z; if (!startRec()) { down = false; shut.press(false) } } }
                        if (down) { if (vid != null) go() else { night = false; swap(null, z, go); markNight() } }
                    }.also { main.postDelayed(it, 380) }
                }
                MotionEvent.ACTION_MOVE -> if (rec != null && down) { val dy = -e.y - zy; if (dy > dp(20)) setZoom(exp(ln(z0) + (ln(minOf(zMax, 10f)) - ln(z0)).coerceAtLeast(0f) * ((dy - dp(20)) / dp(260)).coerceIn(0f, 1f))) }
                MotionEvent.ACTION_UP -> { shut.press(false); if (down) { down = false; val h = hold; if (h != null || !canVideo()) { h?.let { main.removeCallbacks(it) }; hold = null; v.performClick() } else stopRec() } }
                MotionEvent.ACTION_CANCEL -> { shut.press(false); down = false; hold?.let { main.removeCallbacks(it) }; hold = null; stopRec() }
            }
            true
        }
        shut.setOnClickListener { shoot() }
    }

    private var insT = 0
    private var insB = 0

    /** Кадр 3:4 во всю ширину: на экране ровно то, что будет на фото. */
    private fun place() {
        val w = root.width; val h = root.height; if (w == 0) return
        val ph = w * 4 / 3; val bar = dp(56); val low = dp(if (multi) 172 else 136) + insB
        val y = (insT + bar).coerceAtMost(maxOf(0, h - low - ph))
        (box.layoutParams as FrameLayout.LayoutParams).also { it.width = w; it.height = minOf(ph, h - y); it.topMargin = y; box.layoutParams = it }
        (top.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = insT; top.layoutParams = it }
        (timer.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = insT + dp(13); timer.layoutParams = it }
        val by = minOf(y + ph, h - low)
        (bottom.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = by; it.height = h - by - insB; bottom.layoutParams = it }
    }

    private fun focus(x: Float, y: Float) {
        val c = cam ?: return
        ring.show((x - pv.width / 2f) * pv.scaleX + pv.width / 2f, (y - pv.height / 2f) * pv.scaleY + pv.height / 2f); tick(pv)
        try { c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pv.meteringPointFactory.createPoint(x, y)).setAutoCancelDuration(5, TimeUnit.SECONDS).build()) } catch (e: Throwable) {}
    }

    // ---------- рисованные части ----------

    class GridView(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x73FFFFFF; strokeWidth = resources.displayMetrics.density }
        override fun onDraw(c: Canvas) { val w = width.toFloat(); val h = height.toFloat(); for (i in 1..2) { c.drawLine(w * i / 3, 0f, w * i / 3, h, p); c.drawLine(0f, h * i / 3, w, h * i / 3, p) } }
    }

    class FocusRing(c: Context) : View(c) {
        private val dn = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC93C.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.8f * dn }
        private var x0 = 0f; private var y0 = 0f; private var k = 0f; private var a = 0f; private var an: ValueAnimator? = null
        fun show(x: Float, y: Float) {
            x0 = x; y0 = y; an?.cancel()
            an = ValueAnimator.ofFloat(0f, 1f).apply { duration = 1500; addUpdateListener { val v = it.animatedValue as Float; k = (v / 0.2f).coerceAtMost(1f); a = if (v < 0.75f) 1f else (1f - v) / 0.25f; invalidate() }; start() }
        }
        override fun onDraw(c: Canvas) { if (a <= 0f) return; p.alpha = (255 * a).toInt(); val r = (52 - 16 * (1 - (1 - k) * (1 - k))) * dn; c.drawRoundRect(x0 - r, y0 - r, x0 + r, y0 + r, 12 * dn, 12 * dn, p); p.style = Paint.Style.FILL; c.drawCircle(x0, y0, 1.6f * dn, p); p.style = Paint.Style.STROKE }
    }

    class ShutterView(c: Context) : View(c) {
        private val dn = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var press = 0f; private var rec = 0f; private var prog = 0f; private var spin = false
        private fun to(from: Float, t: Float, ms: Long, f: (Float) -> Unit) = ValueAnimator.ofFloat(from, t).apply { duration = ms; addUpdateListener { f(it.animatedValue as Float); invalidate() }; start() }
        fun press(on: Boolean) { to(press, if (on) 1f else 0f, 110) { press = it } }
        fun rec(on: Boolean) { prog = 0f; to(rec, if (on) 1f else 0f, 200) { rec = it } }
        fun progress(v: Float) { prog = v.coerceIn(0f, 1f); invalidate() }
        fun wait(on: Boolean) { spin = on; invalidate() }
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = 38 * dn
            p.style = Paint.Style.STROKE; p.strokeWidth = 4 * dn; p.color = if (spin) 0x59FFFFFF else Color.WHITE
            c.drawCircle(x, y, r, p)
            if (spin) { p.color = 0xFFFFC93C.toInt(); p.strokeCap = Paint.Cap.ROUND; c.drawArc(x - r, y - r, x + r, y + r, (android.os.SystemClock.uptimeMillis() % 900) * 0.4f, 80f, false, p); postInvalidateOnAnimation() }
            if (rec > 0.5f && prog > 0f) { p.color = 0xFFFF453A.toInt(); c.drawArc(x - r, y - r, x + r, y + r, -90f, 360 * prog, false, p) }
            p.style = Paint.Style.FILL
            p.color = if (rec > 0.02f) 0xFFFF453A.toInt() else Color.WHITE
            val q = (31 - 3.5f * press * (1 - rec) - 16 * rec) * dn; val k = q * (1 - rec) + 6 * dn * rec
            c.drawRoundRect(x - q, y - q, x + q, y + q, k, k, p)
        }
    }
}

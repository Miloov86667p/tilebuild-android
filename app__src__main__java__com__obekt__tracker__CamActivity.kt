package com.obekt.tracker

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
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
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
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
 * Зум щипком и кнопками, фокус по касанию, вспышка, сетка, несколько снимков подряд, видео удержанием.
 * Готовые файлы лежат в cache/cam, страница забирает их по адресу <сайт>/__cam/<имя>.
 */
class CamActivity : Activity(), LifecycleOwner {

    companion object {
        const val PATH = "/__cam/"
        private const val AMBER = 0xFFFFC93C.toInt()
        private const val TEAL = 0xFF2DD4BF.toInt()
        private const val ASK = 71
        private const val PICK = 72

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
                for (v in listOf(galB, flipB, flashB, gridB)) v.animate().rotation(a).setDuration(220).start()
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
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({ try { prov = f.get(); bind() } catch (e: Throwable) { fail() } }, mainExecutor())
    }

    private fun mainExecutor() = java.util.concurrent.Executor { main.post(it) }

    private fun fail() {
        if (closed) return
        closed = true
        setResult(RESULT_OK, Intent().putExtra("r", "{\"err\":\"cam\"}")); end()
    }

    private fun bind() {
        val p = prov ?: return
        if (closed) return
        var sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (!p.hasCamera(sel)) { front = !front; sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA; if (!p.hasCamera(sel)) return fail() }
        flipB.visibility = if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) && p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) View.VISIBLE else View.INVISIBLE
        val r43 = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val pre = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(r43).build()).build()
        val ic = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setJpegQuality(95)
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(r43)
                .setResolutionStrategy(ResolutionStrategy(Size(4096, 3072), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .setTargetRotation(rot).build()
        p.unbindAll(); vid = null
        cam = null
        if (withVideo) try {
            val q = QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD), FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
            val v = VideoCapture.withOutput(Recorder.Builder().setQualitySelector(q).setTargetVideoEncodingBitRate(6_000_000).build())
            v.targetRotation = rot
            cam = p.bindToLifecycle(this, sel, pre, ic, v); vid = v
        } catch (e: Throwable) { try { p.unbindAll() } catch (x: Throwable) {} }
        if (cam == null) try { cam = p.bindToLifecycle(this, sel, pre, ic) } catch (e: Throwable) { return fail() }
        pre.setSurfaceProvider(pv.surfaceProvider)
        img = ic
        hint.visibility = if (withVideo && vid != null) View.VISIBLE else View.INVISIBLE
        flashB.visibility = if (cam!!.cameraInfo.hasFlashUnit()) View.VISIBLE else View.INVISIBLE
        setFlash(flash)
        val s = cam!!.cameraInfo.zoomState
        s.value?.let { zMin = it.minZoomRatio; zMax = it.maxZoomRatio; z = it.zoomRatio }
        pills()
        s.observe(this) { st -> if (st != null) { if (st.minZoomRatio != zMin || st.maxZoomRatio != zMax) { zMin = st.minZoomRatio; zMax = st.maxZoomRatio; pills() }; z = st.zoomRatio; mark() } }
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
        val top = minOf(zMax, 30f)
        val l = ArrayList<Float>()
        if (zMin < 0.95f) l += zMin
        l += 1f
        for (x in listOf(2f, 3f, 5f, 10f)) if (x <= top + 0.01f && (x != 3f || top < 5f)) l += x
        zoomBar.removeAllViews()
        zoomBar.visibility = if (l.size > 1) View.VISIBLE else View.GONE
        for (x in l) zoomBar.addView(TextView(this).apply {
            tag = x; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 13f; typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            rotation = tilt; contentDescription = t("Приближение ", "Наближення ") + num(x)
            setOnClickListener { tick(it); zoomTo(x) }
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

    private fun setZoom(v: Float) { val c = cam ?: return; z = v.coerceIn(zMin, zMax); try { c.cameraControl.setZoomRatio(z) } catch (e: Throwable) {}; mark() }

    private fun zoomTo(v: Float) {
        zAnim?.cancel()
        val a = ln(z.coerceAtLeast(0.1f)); val b = ln(v.coerceIn(zMin, zMax))
        zAnim = ValueAnimator.ofFloat(a, b).apply { duration = 240; addUpdateListener { setZoom(exp(it.animatedValue as Float)) }; start() }
    }

    // ---------- снимок ----------

    private fun shoot() {
        val ic = img ?: return
        if (busy || closed || rec != null || deny.visibility == View.VISIBLE) return
        if (multi && shots.size >= max) return
        busy = true
        root.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        blink.alpha = 0.85f; blink.visibility = View.VISIBLE
        blink.animate().alpha(0f).setDuration(200).withEndAction { blink.visibility = View.GONE }.start()
        // в чате экран замирает на снятом кадре, пока фото сохраняется
        if (!multi) try { pv.bitmap?.let { still.setImageBitmap(it); still.visibility = View.VISIBLE } } catch (e: Throwable) {}
        shut.wait(true)
        val f = File(dir(this), "p" + System.currentTimeMillis() + ".jpg")
        val o = ImageCapture.OutputFileOptions.Builder(f).setMetadata(ImageCapture.Metadata().also { it.isReversedHorizontal = front }).build()
        ic.takePicture(o, mainExecutor(), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                busy = false; shut.wait(false)
                if (closed) return
                if (!multi) { finishWith(listOf(f)); return }
                shots += f; drawShots()
                if (shots.size >= max) finishWith(shots)
            }
            override fun onError(e: ImageCaptureException) {
                busy = false; shut.wait(false); still.visibility = View.GONE
                toast(t("Не получилось, снимите ещё раз", "Не вдалося, зніміть ще раз"))
            }
        })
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
    private fun chrome(on: Boolean) { for (v in listOf(galB, flipB, top.getChildAt(0), gridB, flashB)) v.animate().alpha(if (on) 1f else 0f).setDuration(160).start(); hint.alpha = if (on) 1f else 0f }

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
        zoomBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = round(0x59000000, 24); setPadding(dp(2), dp(1), dp(2), dp(1)); visibility = View.GONE }
        for (v in listOf(pv, grid, still, ring, blink)) box.addView(v, FrameLayout.LayoutParams(fill, fill))
        box.addView(zoomBar, FrameLayout.LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = dp(12) })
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
            if (busy || rec != null) return@btn
            front = !front; box.animate().scaleX(.96f).scaleY(.96f).alpha(.35f).setDuration(120).withEndAction { bind(); box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setStartDelay(160).start() }.setStartDelay(0).start()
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
            override fun onScale(s: ScaleGestureDetector): Boolean { zAnim?.cancel(); setZoom(z * s.scaleFactor); return true }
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
                    if (vid != null) hold = Runnable { hold = null; if (down) { zy = 0f; z0 = z; if (!startRec()) { down = false; shut.press(false) } } }.also { main.postDelayed(it, 380) }
                }
                MotionEvent.ACTION_MOVE -> if (rec != null && down) { val dy = -e.y - zy; if (dy > dp(20)) setZoom(exp(ln(z0) + (ln(minOf(zMax, 10f)) - ln(z0)).coerceAtLeast(0f) * ((dy - dp(20)) / dp(260)).coerceIn(0f, 1f))) }
                MotionEvent.ACTION_UP -> { shut.press(false); if (down) { down = false; val h = hold; if (h != null || vid == null) { h?.let { main.removeCallbacks(it) }; hold = null; v.performClick() } else stopRec() } }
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
        ring.show(x, y); tick(pv)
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
            an = ValueAnimator.ofFloat(0f, 1f).apply { duration = 1100; addUpdateListener { val v = it.animatedValue as Float; k = (v / 0.2f).coerceAtMost(1f); a = if (v < 0.75f) 1f else (1f - v) / 0.25f; invalidate() }; start() }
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

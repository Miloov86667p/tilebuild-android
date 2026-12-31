package com.obekt.tracker

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Size
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Один объектив телефона.
 * open — какую камеру открыть, phys — какой объектив внутри неё взять (пусто, если камера открывается сама по себе).
 */
class Lens(val id: String, val open: String, val phys: String?, val mm: Float, val focal: Float, val near: Float, val x: Float)

/** Все задние объективы телефона и решение, какой из них сейчас нужен. */
object Lenses {
    /** near — самый близкий фокус в диоптриях (1/метр), 0 — объектив без автофокуса; mp — мегапиксели (0 — неизвестно). */
    class Raw(val id: String, val parent: String?, val focal: Float, val diag: Float, val near: Float, val mp: Float = 0f)

    /** «Круглое» приближение объектива: 2,91 — это 3×, 0,57 — это 0,6×. */
    fun nice(b: Float): Float {
        val n = floatArrayOf(0.5f, 0.6f, 0.7f, 1f, 2f, 2.5f, 3f, 3.5f, 4f, 5f, 6f, 8f, 10f).minByOrNull { abs(ln(b / it)) }!!
        return if (abs(b / n - 1) < 0.09f) n else (b * 10).roundToInt() / 10f
    }

    fun plan(raw: List<Raw>, first: String): List<Lens> {
        val all = raw.filter { it.focal > 0f && it.diag > 0f }.map { it to it.focal * 43.27f / it.diag }
        if (all.isEmpty()) return emptyList()
        val best = all.maxOf { it.first.mp }
        // Основной объектив: тот, с которым открывается камера телефона (обычный угол, около 24 мм)
        val home = all.filter { it.first.parent == first || it.first.id == first }.ifEmpty { all }
        val main = home.minByOrNull { abs(ln(it.second / 25f)) }!!
        val out = ArrayList<Lens>()
        // Камеру, которая открывается сама, берём охотнее, чем объектив внутри общей
        for ((r, mm) in all.sortedBy { if (it.first === main.first) 0 else if (it.first.parent == null) 1 else 2 }) {
            val x = if (r === main.first) 1f else nice(mm / main.second)
            // Почти такой же угол, как у основной, или датчик на 2 Мп (глубина, дешёвое макро) — это не отдельная камера для съёмки
            if (r !== main.first && (x > 0.8f && x < 1.35f || r.mp > 0f && r.mp < 4.5f && best > 7f)) continue
            if (x < 0.4f || x > 15f || out.any { abs(it.mm / mm - 1) < 0.1f }) continue
            out += Lens(r.id, r.parent ?: r.id, if (r.parent == null) null else r.id, mm, r.focal, r.near, x)
        }
        return out.sortedBy { it.x }
    }

    private fun usable(c: CameraCharacteristics) = c.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK &&
        c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.let { it.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) && !it.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME) } == true

    private fun raw(id: String, parent: String?, c: CameraCharacteristics): Raw? {
        val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val s = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val p = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        return Raw(id, parent, f, hypot(s.width, s.height), c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f, if (p == null) 0f else p.width * p.height / 1e6f)
    }

    fun read(m: CameraManager): List<Lens> {
        val l = ArrayList<Raw>(); var first = ""
        for (id in m.cameraIdList) try {
            val c = m.getCameraCharacteristics(id)
            if (!usable(c)) continue
            if (first.isEmpty()) first = id
            val inside = if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds else emptySet<String>()
            var n = 0
            for (p in inside) try { val pc = m.getCameraCharacteristics(p); if (usable(pc)) raw(p, id, pc)?.let { l += it; n++ } } catch (e: Throwable) {}
            if (n == 0) raw(id, null, c)?.let { l += it }
        } catch (e: Throwable) {}
        return plan(l, first)
    }

    /** Размеры, которые умеет сам объектив: у общей камеры список длиннее. */
    fun sizes(m: CameraManager, id: String, photo: Boolean): List<Size> = try {
        val s = m.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        (if (photo) s.getOutputSizes(ImageFormat.JPEG) else s.getOutputSizes(SurfaceTexture::class.java)).toList()
    } catch (e: Throwable) { emptyList() }

    // ---------- решение ----------

    /** STAY — всё в порядке, PIN — включить телекамеру самим, OFFER — предложить её кнопкой, AUTO — вернуть обычный режим, MACRO — предложить макро. */
    enum class Do { STAY, PIN, OFFER, AUTO, MACRO }

    /** Телекамера для этого приближения. */
    fun tele(l: List<Lens>, z: Float, bad: Set<String>) = l.lastOrNull { it.x > 1.3f && it.x <= z * 1.02f && it.id !in bad }

    /** Сверхширокая с автофокусом умеет снимать вплотную: ближе, чем основная. */
    fun macro(l: List<Lens>, bad: Set<String>): Lens? { val m = l.firstOrNull { it.x == 1f } ?: return null; return l.firstOrNull { it.x < 0.9f && it.near > 0f && it.near > m.near * 1.15f && it.id !in bad } }

    fun live(l: List<Lens>, id: String?, focal: Float): Lens? = l.firstOrNull { it.id == id } ?: if (id != null || focal <= 0f) null else l.minByOrNull { abs(it.focal - focal) }?.takeIf { abs(it.focal / focal - 1) < 0.03f }

    /**
     * fd — расстояние до предмета в диоптриях, light — ISO × выдержка (больше — темнее),
     * tries — сколько раз телекамера уже не справилась вблизи.
     */
    fun think(l: List<Lens>, z: Float, pin: Lens?, macro: Boolean, live: Lens?, fd: Float, light: Float, bad: Set<String>, tries: Int): Do {
        if (macro) return Do.STAY
        if (pin != null) return if (pin.x > 1.3f && pin.near > 0f && fd >= pin.near * 0.95f) Do.AUTO else Do.STAY
        val t = tele(l, z, bad)
        if (t != null) {
            if (live != null && live.id == t.id) return Do.STAY
            val close = t.near > 0f && fd > t.near * 0.8f
            if (close) return Do.STAY
            return if (light > 40f || tries >= 2) Do.OFFER else Do.PIN
        }
        val m = l.firstOrNull { it.x == 1f } ?: return Do.STAY
        return if (z >= 0.95f && m.near > 0f && fd >= m.near * 0.93f && (live == null || live.id == m.id) && macro(l, bad) != null) Do.MACRO else Do.STAY
    }
}

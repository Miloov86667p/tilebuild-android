package com.obekt.tracker

import com.obekt.tracker.Lenses.Do
import com.obekt.tracker.Lenses.Raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Выбор объектива: числа как у телефона с четырьмя камерами. */
class LensTest {
    // сверхширокая, основная, 3× и 5× внутри общей камеры 0; сверхширокая открывается и отдельно
    private val ultra = listOf(Raw("2", "0", 2.2f, 7.06f, 28f), Raw("5", "0", 6.3f, 12.2f, 5f), Raw("6", "0", 7.0f, 4.55f, 3f), Raw("7", "0", 18.5f, 7.2f, 3.8f), Raw("2", null, 2.2f, 7.06f, 28f))
    private val l = Lenses.plan(ultra, "0")
    private val no = emptySet<String>()
    private fun by(x: Float) = l.first { it.x == x }

    @Test fun plan() {
        assertEquals(listOf(0.6f, 1f, 3f, 5f), l.map { it.x })
        assertEquals(listOf("2/null", "0/5", "0/6", "0/7"), l.map { it.open + "/" + it.phys })
        assertEquals(listOf(1f), Lenses.plan(listOf(Raw("0", null, 4f, 7f, 10f)), "0").map { it.x })
        assertEquals(emptyList<Float>(), Lenses.plan(emptyList(), "").map { it.x })
        // отдельные камеры без общей, порядок любой; вторая такая же основная не нужна
        assertEquals(listOf(0.6f, 1f, 2f), Lenses.plan(listOf(Raw("0", null, 5.6f, 10f, 9f), Raw("2", null, 1.9f, 5.8f, 0f), Raw("3", null, 5.7f, 5f, 2f), Raw("4", null, 5.6f, 10.1f, 9f)), "0").map { it.x })
    }

    /** Разные телефоны: какие кнопки зума появятся. */
    @Test fun phones() {
        fun x(vararg r: Raw) = Lenses.plan(r.toList(), r[0].parent ?: r[0].id).map { it.x }
        // недорогой: основная, сверхширокая, глубина 2 Мп, макро 2 Мп
        assertEquals(listOf(0.6f, 1f), x(Raw("0", null, 5.2f, 9.6f, 10f, 12f), Raw("2", null, 1.8f, 5.6f, 0f, 8f), Raw("3", null, 1.8f, 3.6f, 0f, 2f), Raw("4", null, 1.77f, 3.5f, 0f, 1.9f)))
        // одна камера
        assertEquals(listOf(1f), x(Raw("0", null, 3.5f, 6f, 10f, 8f)))
        // три объектива внутри общей камеры, теле 5×
        assertEquals(listOf(0.5f, 1f, 5f), x(Raw("2", "0", 6.9f, 12.4f, 5f, 12.5f), Raw("3", "0", 2f, 7.2f, 20f, 12f), Raw("4", "0", 18f, 6.6f, 2f, 12f)))
        // отдельные камеры без общей, теле 2×; вторая камера с таким же углом — повтор
        assertEquals(listOf(0.6f, 1f, 2f), x(Raw("0", null, 5.6f, 10f, 9f, 12f), Raw("2", null, 1.9f, 5.8f, 0f, 12f), Raw("3", null, 5.7f, 5f, 2f, 12f), Raw("4", null, 5.0f, 9.9f, 9f, 12f)))
        // телефон со старым датчиком 5 Мп не остаётся без камеры
        assertEquals(listOf(1f), x(Raw("0", null, 3f, 4.5f, 0f, 5f)))
        assertEquals(listOf(1f), x(Raw("0", null, 3f, 4.5f, 0f, 1.9f)))
    }

    @Test fun tele() {
        assertNull(Lenses.tele(l, 2f, no)); assertEquals("6", Lenses.tele(l, 3f, no)!!.id); assertEquals("7", Lenses.tele(l, 10f, no)!!.id); assertEquals("6", Lenses.tele(l, 10f, setOf("7"))!!.id)
        assertEquals("2", Lenses.macro(l, no)!!.id); assertNull(Lenses.macro(l, setOf("2")))
        assertEquals("6", Lenses.live(l, "6", 0f)!!.id); assertEquals("7", Lenses.live(l, null, 18.5f)!!.id); assertNull(Lenses.live(l, null, 0f))
    }

    @Test fun think() {
        val main = by(1f); val t3 = by(3f); val t5 = by(5f); val uw = by(0.6f)
        fun d(z: Float, pin: Lens?, live: Lens?, fd: Float, light: Float, tries: Int = 0, macro: Boolean = false, bad: Set<String> = no) = Lenses.think(l, z, pin, macro, live, fd, light, bad, tries)
        assertEquals("обычный кадр", Do.STAY, d(1f, null, main, 1f, 5f))
        assertEquals("3× на основной камере", Do.PIN, d(3f, null, main, 1f, 5f))
        assertEquals("телефон сам включил теле", Do.STAY, d(3f, null, t3, 1f, 5f))
        assertEquals("5× на объективе 3×", Do.PIN, d(5f, null, t3, 1f, 5f))
        assertEquals("темно — предлагаем", Do.OFFER, d(3f, null, main, 1f, 90f))
        assertEquals("слишком близко для теле", Do.STAY, d(3f, null, main, 2.8f, 5f))
        assertEquals("теле не наводится вблизи", Do.AUTO, d(3f, t3, t3, 2.95f, 5f))
        assertEquals("теле работает", Do.STAY, d(3f, t3, t3, 1f, 5f))
        assertEquals("после двух возвратов только кнопка", Do.OFFER, d(5f, null, main, 1f, 5f, 2))
        assertEquals("вплотную — макро", Do.MACRO, d(1f, null, main, 4.9f, 5f))
        assertEquals("макро уже включено", Do.STAY, d(1f, uw, uw, 20f, 5f, 0, true))
        assertEquals("сверхширокая вплотную", Do.STAY, d(0.6f, null, uw, 20f, 5f))
        assertEquals("сломанный объектив не трогаем", Do.STAY, d(3f, null, main, 1f, 5f, 0, false, setOf("6", "7")))
    }
}

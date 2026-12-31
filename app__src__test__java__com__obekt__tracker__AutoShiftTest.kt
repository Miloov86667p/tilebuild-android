package com.obekt.tracker

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AutoShiftTest {
    private val now = 1_800_000_000_000L
    private fun row(uid: String, site: String, out: Long?) = JSONObject().put("document", JSONObject().put("fields", JSONObject().put("uid", JSONObject().put("stringValue", uid)).put("siteId", JSONObject().put("stringValue", site)).apply { if (out != null) put("outAt", JSONObject().put("integerValue", out.toString())) }))
    private fun rows(vararg r: JSONObject) = JSONArray().apply { r.forEach { put(it) } }

    @Test fun можно_начать() {
        assertTrue(AutoShift.free(rows(), "me", "s1", now))
        assertTrue("чужая открытая смена не мешает", AutoShift.free(rows(row("other", "s1", null)), "me", "s1", now))
        assertFalse("своя уже идёт", AutoShift.free(rows(row("me", "s2", null)), "me", "s1", now))
        assertFalse("только что закончил здесь", AutoShift.free(rows(row("me", "s1", now - 10 * 60000)), "me", "s1", now))
        assertTrue("закончил на другом объекте", AutoShift.free(rows(row("me", "s2", now - 10 * 60000)), "me", "s1", now))
        assertTrue("закончил давно", AutoShift.free(rows(row("me", "s1", now - 40 * 60000)), "me", "s1", now))
        assertTrue("пустой ответ базы", AutoShift.free(JSONArray("[{\"readTime\":\"x\"}]"), "me", "s1", now))
    }

    @Test fun отметка_проходит_правила_базы() {
        val f = JSONObject(AutoShift.doc("me", JSONObject().put("id", "s1").put("n", "Дом"), 50.1, 30.2, 12, now)).getJSONObject("fields")
        val bad = listOf("outAt", "cont", "manual", "by", "outManual", "outBy", "edBy", "removedBy")
        bad.forEach { assertFalse(it, f.has(it)) }
        assertEquals("me", f.getJSONObject("uid").getString("stringValue")); assertEquals(now.toString(), f.getJSONObject("ts").getString("integerValue")); assertEquals("1", f.getJSONObject("auto").getString("integerValue"))
    }

    @Test fun границы_объектов() {
        val j = JSONObject("{\"mode\":\"auto\",\"sites\":[{\"id\":\"a\",\"n\":\"A\",\"a\":50.0,\"o\":30.0,\"r\":40},{\"id\":\"\",\"a\":1,\"o\":1},{\"id\":\"b\",\"n\":\"B\",\"a\":50.1,\"o\":30.1,\"r\":300}]}")
        assertEquals(listOf("a", "b"), AutoShift.fences(j).map { it.requestId })
        assertEquals("B", AutoShift.site(j, "b")!!.getString("n")); assertNull(AutoShift.site(j, "zz"))
    }
}

package vn.nang.aieditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.nang.aieditor.capcut.CapCutKnowledge
import vn.nang.aieditor.capcut.Purpose
import vn.nang.aieditor.capcut.capcutNorm
import java.io.File

/**
 * Chứng minh bộ não biết nút hoạt động đúng — đây là phần trả lời yêu cầu
 * "phải tạo cho nó học các nút".
 */
class CapCutKnowledgeTest {

    // ── 1. Từ điển mục đích: nhận đúng nút, không nhầm nút ──

    @Test
    fun `subtitle button is recognised in vietnamese and without diacritics`() {
        assertEquals(Purpose.OPEN_CAPTIONS, Purpose.of("Phụ đề"))
        assertEquals(Purpose.OPEN_CAPTIONS, Purpose.of("Phu de"))
        assertEquals(Purpose.OPEN_CAPTIONS, Purpose.of("PHỤ ĐỀ"))
        assertEquals(Purpose.OPEN_CAPTIONS, Purpose.of("Captions"))
    }

    @Test
    fun `auto captions wins over generic generate`() {
        // Đây là lỗi cũ: "Tự động tạo phụ đề" bị "tạo" kéo về GENERATE nên agent
        // bấm nhầm nút "Tạo" ở màn hình khác.
        assertEquals(Purpose.AUTO_CAPTIONS, Purpose.of("Tự động tạo phụ đề"))
        assertEquals(Purpose.AUTO_CAPTIONS, Purpose.of("Tu dong tao phu de"))
        assertEquals(Purpose.AUTO_CAPTIONS, Purpose.of("Auto captions"))
        assertEquals(Purpose.AUTO_CAPTIONS, Purpose.of("Nhận dạng giọng nói"))

        // Còn nút "Tạo" trơn thì vẫn phải là GENERATE.
        assertEquals(Purpose.GENERATE, Purpose.of("Tạo"))
        assertEquals(Purpose.GENERATE, Purpose.of("Start"))
    }

    @Test
    fun `other buttons map to their own purpose`() {
        assertEquals(Purpose.EXPORT, Purpose.of("Xuất video"))
        assertEquals(Purpose.EXPORT, Purpose.of("Export"))
        assertEquals(Purpose.CONFIRM, Purpose.of("Xong"))
        assertEquals(Purpose.CONFIRM, Purpose.of("Done"))
        assertEquals(Purpose.AUDIO, Purpose.of("Âm thanh"))
        assertEquals(Purpose.TRIM, Purpose.of("Cắt"))
        assertEquals(Purpose.RATIO, Purpose.of("Tỉ lệ khung hình"))
        assertEquals(Purpose.OTHER, Purpose.of("Khoảng trắng vô nghĩa 123"))
    }

    // ── 2. Chọn đúng nhãn đang hiện trên màn hình ──

    @Test
    fun `labels for purpose returns only the matching visible button`() {
        val visible = listOf("Cắt", "Phụ đề", "Âm thanh", "Hiệu ứng", "Xuất")
        val labels = CapCutKnowledge.forTest().labelsFor(Purpose.OPEN_CAPTIONS, visible)
        assertEquals(listOf("Phụ đề"), labels)
    }

    @Test
    fun `labels for auto captions does not return the plain tao button`() {
        val visible = listOf("Tạo", "Tự động tạo phụ đề", "Xong")
        val labels = CapCutKnowledge.forTest().labelsFor(Purpose.AUTO_CAPTIONS, visible)
        assertTrue(labels.contains("Tự động tạo phụ đề"))
        assertTrue(!labels.contains("Tạo"))
    }

    // ── 3. Kho nút: ghi nhớ, xếp hạng, lưu bền ──

    @Test
    fun `learned button outranks dictionary match`() {
        val k = CapCutKnowledge.forTest()
        // Người dùng dạy: nút tên "CC" trên màn hình này là nút phụ đề.
        k.remember("screen1", "CC", "TextView", 0.8f, 0.9f, Purpose.OPEN_CAPTIONS)
        val labels = k.labelsFor(Purpose.OPEN_CAPTIONS, listOf("Phụ đề", "CC"))
        assertEquals("CC", labels.first())
        assertTrue(labels.contains("Phụ đề"))
    }

    @Test
    fun `remember survives a reload from disk`() {
        val file = File.createTempFile("capcut_knowledge", ".json")
        try {
            val k1 = CapCutKnowledge.forTest(file)
            k1.remember("s1", "Phụ đề", "TextView", 0.5f, 0.95f, Purpose.OPEN_CAPTIONS)
            k1.remember("s1", "Tự động tạo phụ đề", "TextView", 0.5f, 0.6f, Purpose.AUTO_CAPTIONS)
            assertEquals(2, k1.size)

            val k2 = CapCutKnowledge.forTest(file)
            assertEquals(2, k2.size)
            val reloaded = k2.forScreen("s1")
            assertTrue(reloaded.any { it.label == "Phụ đề" && it.purpose == Purpose.OPEN_CAPTIONS })
            assertTrue(reloaded.any { it.label == "Tự động tạo phụ đề" })
        } finally {
            file.delete()
        }
    }

    @Test
    fun `remembering the same button twice accumulates hits`() {
        val k = CapCutKnowledge.forTest()
        k.remember("s1", "Phụ đề", "TextView", 0.5f, 0.9f)
        k.remember("s1", "Phụ đề", "TextView", 0.5f, 0.9f)
        val b = k.forScreen("s1").single()
        assertEquals(2, b.hits)
        assertEquals(0, b.misses)
    }

    @Test
    fun `misses push a button down the ranking`() {
        val k = CapCutKnowledge.forTest()
        k.remember("s1", "Phụ đề", "TextView", 0.5f, 0.9f)
        k.remember("s1", "Captions", "TextView", 0.5f, 0.8f)
        repeat(3) { k.recordOutcome("s1", "Phụ đề", false) }
        k.recordOutcome("s1", "Captions", true)
        val labels = k.labelsFor(Purpose.OPEN_CAPTIONS, listOf("Phụ đề", "Captions"))
        assertEquals("Captions", labels.first())
    }

    @Test
    fun `link next screen is stored`() {
        val k = CapCutKnowledge.forTest()
        k.remember("s1", "Phụ đề", "TextView", 0.5f, 0.9f)
        k.linkNext("s1", "Phụ đề", "s2")
        assertEquals("s2", k.forScreen("s1").single().nextScreenKey)
    }

    @Test
    fun `clear empties the knowledge`() {
        val k = CapCutKnowledge.forTest()
        k.remember("s1", "Phụ đề", "TextView", 0.5f, 0.9f)
        k.clear()
        assertEquals(0, k.size)
        assertTrue(k.forScreen("s1").isEmpty())
    }

    @Test
    fun `export and import roundtrip`() {
        val a = CapCutKnowledge.forTest()
        a.remember("s1", "Phụ đề", "TextView", 0.5f, 0.9f, Purpose.OPEN_CAPTIONS)
        a.remember("s2", "Xuất", "Button", 0.9f, 0.1f, Purpose.EXPORT)
        val json = a.exportJson()

        val b = CapCutKnowledge.forTest()
        assertEquals(2, b.importJson(json))
        assertEquals(2, b.size)
        assertTrue(b.forScreen("s2").any { it.label == "Xuất" && it.purpose == Purpose.EXPORT })
    }

    // ── 4. Dấu vân tay màn hình ──

    @Test
    fun `screen key ignores order and case`() {
        val a = CapCutKnowledge.screenKeyOf(listOf("Phụ đề", "Cắt", "Xuất"))
        val b = CapCutKnowledge.screenKeyOf(listOf("xuat", "phu de", "cat"))
        assertEquals(a, b)
    }

    @Test
    fun `screen key changes when a new button appears`() {
        val a = CapCutKnowledge.screenKeyOf(listOf("Phụ đề", "Cắt"))
        val b = CapCutKnowledge.screenKeyOf(listOf("Phụ đề", "Cắt", "Tự động tạo phụ đề"))
        assertNotEquals(a, b)
    }

    @Test
    fun `empty screen has its own key`() {
        assertEquals("empty", CapCutKnowledge.screenKeyOf(emptyList()))
    }

    // ── 5. Chuẩn hoá nhãn ──

    @Test
    fun `normalisation strips diacritics and punctuation`() {
        assertEquals("phu de", capcutNorm("Phụ đề"))
        assertEquals("phu de tu dong", capcutNorm("  Phụ-Đề   TỰ  ĐỘNG "))
        assertEquals("xuat video", capcutNorm("Xuất video!"))
    }

    @Test
    fun `summary explains how to learn when empty`() {
        val k = CapCutKnowledge.forTest()
        assertNotNull(k.summary())
        assertTrue(k.summary().contains("Chế độ học"))
    }
}

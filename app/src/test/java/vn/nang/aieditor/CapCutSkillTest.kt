package vn.nang.aieditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.nang.aieditor.capcut.CapCutSkills
import vn.nang.aieditor.capcut.Purpose

/**
 * Kiểm chứng "kỹ năng" CapCut — phần sửa lỗi người dùng báo:
 * "vào được chỉnh sửa rồi nhưng không biết làm gì tiếp, cứ bị mắc kẹt ở phần phụ đề".
 *
 * Điểm mấu chốt: kỹ năng phụ đề phải có ĐỦ 5 bước con và phải có bước CHỜ LÂU
 * (nhận dạng giọng nói 20–90 giây) — bản cũ thiếu đúng bước này nên đứng hình.
 */
class CapCutSkillTest {

    @Test
    fun `auto captions co dung 5 buoc con`() {
        val s = CapCutSkills.AUTO_CAPTIONS
        assertEquals("auto_captions", s.id)
        assertEquals(5, s.steps.size)
        // 3 bước bắt buộc: mở Phụ đề, bấm Tự động tạo phụ đề, bấm Tạo
        // 2 bước tuỳ chọn: chọn ngôn ngữ, bấm Xong sau khi nhận dạng xong
        assertEquals(3, s.requiredSteps)
    }

    @Test
    fun `auto captions co buoc cho lau de nhan dang giong noi`() {
        val waits = CapCutSkills.AUTO_CAPTIONS.steps.filter { it.longWaitMs > 0 }
        assertEquals("Phải có đúng 1 bước chờ lâu", 1, waits.size)
        val w = waits.first()
        assertEquals(Purpose.CONFIRM, w.purpose)
        assertTrue("Phải chờ tối thiểu 120 giây", w.longWaitMs >= 120_000)
        assertTrue("Phải chờ ít nhất 6 giây trước khi bấm Xong", w.minWaitMs >= 6_000)
        assertTrue("Bước Xong là tuỳ chọn (CapCut có thể tự đóng)", w.optional)
        assertTrue("Nhãn Xong phải nằm trong danh sách", w.labels.any { it == "Xong" })
    }

    @Test
    fun `auto captions buoc dau tien mo bang phu de va cho panel hien ra`() {
        val first = CapCutSkills.AUTO_CAPTIONS.steps.first()
        assertEquals(Purpose.OPEN_CAPTIONS, first.purpose)
        assertTrue(first.labels.any { it.contains("Phụ đề") })
        assertTrue(
            "Phải chờ panel phụ đề mở ra trước khi bấm tiếp",
            first.waitForLabels.any { it.contains("Tự động tạo phụ đề") }
        )
        assertFalse("Bước mở panel là bắt buộc", first.optional)
    }

    @Test
    fun `buoc thu hai phai nham dung muc dich AUTO_CAPTIONS chu khong phai GENERATE`() {
        val second = CapCutSkills.AUTO_CAPTIONS.steps[1]
        assertEquals(Purpose.AUTO_CAPTIONS, second.purpose)
        assertTrue(second.labels.contains("Tự động tạo phụ đề"))
        // và bước "Tạo" mới là GENERATE
        val generate = CapCutSkills.AUTO_CAPTIONS.steps.first { it.purpose == Purpose.GENERATE }
        assertTrue(generate.labels.contains("Tạo"))
    }

    @Test
    fun `forStep anh xa dung moi kich ban tieng Viet co dau va khong dau`() {
        assertEquals(CapCutSkills.AUTO_CAPTIONS, CapCutSkills.forStep("Tạo phụ đề tự động"))
        assertEquals(CapCutSkills.AUTO_CAPTIONS, CapCutSkills.forStep("phu de"))
        assertEquals(CapCutSkills.AUTO_CAPTIONS, CapCutSkills.forStep("Add captions"))
        assertEquals(CapCutSkills.AUTO_CAPTIONS, CapCutSkills.forStep("SUBTITLE tiếng Việt"))

        assertEquals(CapCutSkills.EXPORT, CapCutSkills.forStep("Xuất video 1080p"))
        assertEquals(CapCutSkills.EXPORT, CapCutSkills.forStep("export"))

        assertEquals(CapCutSkills.ADD_MUSIC, CapCutSkills.forStep("Thêm nhạc nền"))
        assertEquals(CapCutSkills.ADD_MUSIC, CapCutSkills.forStep("âm thanh"))
        assertEquals(CapCutSkills.ADD_MUSIC, CapCutSkills.forStep("background music"))

        assertEquals(CapCutSkills.TRIM, CapCutSkills.forStep("Cắt đoạn đầu"))
        assertEquals(CapCutSkills.TRIM, CapCutSkills.forStep("chia nhỏ clip"))
        assertEquals(CapCutSkills.TRIM, CapCutSkills.forStep("split"))

        assertEquals(CapCutSkills.RATIO, CapCutSkills.forStep("Đổi tỉ lệ khung hình 9:16"))
        assertEquals(CapCutSkills.RATIO, CapCutSkills.forStep("aspect ratio"))

        assertEquals(CapCutSkills.EFFECTS, CapCutSkills.forStep("Áp hiệu ứng chuyển cảnh"))
        assertEquals(CapCutSkills.EFFECTS, CapCutSkills.forStep("bộ lọc"))
        assertEquals(CapCutSkills.EFFECTS, CapCutSkills.forStep("filter"))
    }

    @Test
    fun `forStep tra null khi khong lien quan`() {
        assertNull(CapCutSkills.forStep(""))
        assertNull(CapCutSkills.forStep("   "))
        assertNull(CapCutSkills.forStep("chào hỏi"))
        assertNull(CapCutSkills.forStep("hello world"))
    }

    @Test
    fun `byId tim dung ky nang va tra null khi sai`() {
        CapCutSkills.ALL.forEach { s ->
            assertEquals(s, CapCutSkills.byId(s.id))
        }
        assertNull(CapCutSkills.byId("khong_ton_tai"))
        assertEquals(6, CapCutSkills.ALL.size)
    }

    @Test
    fun `moi ky nang deu co it nhat mot buoc bat buoc va id duy nhat`() {
        val ids = CapCutSkills.ALL.map { it.id }
        assertEquals("id phải duy nhất", ids.size, ids.toSet().size)
        CapCutSkills.ALL.forEach { s ->
            assertTrue("${s.id} phải có bước", s.steps.isNotEmpty())
            assertTrue("${s.id} phải có bước bắt buộc", s.requiredSteps >= 1)
            assertTrue("${s.id} phải có tiêu đề", s.title.isNotBlank())
            assertTrue("${s.id} phải có mục tiêu", s.goal.isNotBlank())
        }
    }

    @Test
    fun `xuat video phai cho lau hon 3 phut`() {
        val wait = CapCutSkills.EXPORT.steps.first { it.longWaitMs > 0 }
        assertTrue(wait.longWaitMs >= 180_000)
        assertTrue(wait.minWaitMs >= 8_000)
    }

    @Test
    fun `moi buoc deu co nhan hoac waitForLabels de bam duoc`() {
        CapCutSkills.ALL.forEach { s ->
            s.steps.forEach { st ->
                assertTrue(
                    "${s.id} / ${st.title} không có nhãn nào để bấm",
                    st.labels.isNotEmpty() || st.waitForLabels.isNotEmpty()
                )
                assertTrue("timeout phải dương", st.timeoutMs > 0)
                assertTrue("settleMs không âm", st.settleMs >= 0)
            }
        }
    }

    @Test
    fun `purpose hintLabels luon co du lieu du phong`() {
        // OTHER là "không xác định" nên cố ý không có nhãn gợi ý.
        Purpose.entries.filter { it != Purpose.OTHER }.forEach { p ->
            assertNotNull(p.hintLabels())
            assertTrue("${p.name} thiếu nhãn dự phòng", p.hintLabels().isNotEmpty())
            assertTrue("${p.name} thiếu tiêu đề", p.title.isNotBlank())
        }
        assertTrue("OTHER phải rỗng", Purpose.OTHER.hintLabels().isEmpty())
    }
}

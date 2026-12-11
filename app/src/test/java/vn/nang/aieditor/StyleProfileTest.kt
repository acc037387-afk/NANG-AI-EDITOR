package vn.nang.aieditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.nang.aieditor.style.StyleProfile

class StyleProfileTest {

    @Test
    fun `json round trip keeps every field`() {
        val original = StyleProfile.default().copy(
            name = "TikTok nhanh",
            cutRhythmSec = 1.4f,
            cutVarianceSec = 0.3f,
            hookSec = 2.5f,
            hookStyle = "text",
            overlayDensity = 1.2f,
            overlayPosition = "top",
            overlayFontSize = 72,
            overlayColor = "#FFEE00",
            overlayOutline = "#111111",
            overlayAnimation = "pop",
            subtitleStyle = "bold_top",
            musicVolume = 0.4f,
            originalVolume = 0.8f,
            transition = "cut",
            colorGrade = "warm",
            aspectRatio = "9:16",
            fps = 60,
            notes = listOf("cắt rất nhanh", "chữ vàng"),
            samples = 3
        )

        val restored = StyleProfile.fromJson(original.toJson().toString())
        assertNotNull(restored)
        assertEquals(original, restored)
    }

    @Test
    fun `extracts json from chatty model output`() {
        val raw = """
            Đây là phong cách tôi nhận ra:
            ```json
            {"name":"Mẫu","cut_rhythm_sec":1.8,"overlay_font_size":64,"notes":["hook mạnh"]}
            ```
            Hy vọng giúp được bạn.
        """.trimIndent()
        val p = StyleProfile.fromJson(raw)
        assertNotNull(p)
        assertEquals(1.8f, p!!.cutRhythmSec, 0.001f)
        assertEquals(64, p.overlayFontSize)
        assertEquals(listOf("hook mạnh"), p.notes)
    }

    @Test
    fun `clamps absurd values from model`() {
        val p = StyleProfile.fromJson(
            """{"cut_rhythm_sec":0.01,"overlay_font_size":9000,"music_volume":9,"fps":500}"""
        )
        assertNotNull(p)
        assertTrue(p!!.cutRhythmSec >= 0.3f)
        assertTrue(p.overlayFontSize in 16..200)
        assertTrue(p.musicVolume <= 1f)
        assertTrue(p.fps in 15..60)
    }

    @Test
    fun `merge blends measurements and accumulates samples`() {
        val a = StyleProfile.default().copy(cutRhythmSec = 2f, samples = 1, notes = listOf("a"))
        val b = StyleProfile.default().copy(cutRhythmSec = 4f, samples = 1, notes = listOf("b"))
        val merged = a.merge(b, weight = 1f)
        assertEquals(3f, merged.cutRhythmSec, 0.01f)
        assertEquals(2, merged.samples)
        assertTrue(merged.notes.containsAll(listOf("a", "b")))
    }

    @Test
    fun `describe produces a non empty vietnamese brief`() {
        val text = StyleProfile.default().describe()
        assertTrue(text.isNotBlank())
        assertTrue(text.contains("nhịp") || text.contains("Nhịp"))
    }
}

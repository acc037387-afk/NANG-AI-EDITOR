package vn.nang.aieditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.nang.aieditor.ai.AiRouter
import vn.nang.aieditor.ai.MediaAsset
import vn.nang.aieditor.editor.Director
import vn.nang.aieditor.style.StyleProfile

/**
 * Kiểm tra đường OFFLINE của Director — đường quan trọng nhất, vì nó là đường duy nhất
 * luôn chạy được khi người dùng không có API key, không có mạng, không có ffmpeg.
 */
class DirectorTest {

    private fun director() = Director(AiRouter { emptyList() })

    private fun asset(name: String, durMs: Long) =
        MediaAsset(name, "/data/$name", durMs, 1080, 1920, true)

    @Test
    fun `offline plan splits footage by learned rhythm`() {
        val style = StyleProfile.default().copy(cutRhythmSec = 2f)
        val plan = director().offlinePlan(
            "làm video 20 giây",
            listOf(asset("a.mp4", 10_000), asset("b.mp4", 10_000)),
            style,
            null
        )

        // 20s footage, nhịp 2s ⇒ khoảng 10 cảnh (có thể lệch 1 do làm tròn).
        assertTrue("số cảnh = ${plan.clips.size}", plan.clips.size in 8..12)
        assertTrue(plan.clips.all { it.source.startsWith("/data/") })
        assertTrue(plan.clips.all { it.endMs != null && it.endMs!! > (it.startMs ?: 0L) })
    }

    @Test
    fun `offline plan never invents sources`() {
        val assets = listOf(asset("a.mp4", 6_000), asset("b.mp4", 6_000))
        val plan = director().offlinePlan("ghép lại", assets, StyleProfile.default(), null)
        val allowed = assets.map { it.uri }.toSet()
        assertTrue(plan.clips.all { it.source in allowed })
    }

    @Test
    fun `offline plan caps total length`() {
        val long = MediaAsset("long.mp4", "/data/long.mp4", 600_000, 1080, 1920, true)
        val plan = director().offlinePlan("dài", listOf(long), StyleProfile.default(), null)
        val total = plan.clips.sumOf { (it.endMs ?: 0L) - (it.startMs ?: 0L) }
        assertTrue("tổng $total ms phải ≤ 60s", total <= 60_000L)
    }

    @Test
    fun `offline plan adds hook and captions`() {
        val style = StyleProfile.default().copy(overlayDensity = 1f, hookSec = 3f)
        val plan = director().offlinePlan(
            "hook về cà phê",
            listOf(asset("a.mp4", 20_000)),
            style,
            "/data/music.mp3"
        )
        assertTrue("phải có ít nhất hook", plan.overlays.isNotEmpty())
        assertNotNull(plan.overlays.firstOrNull())
        assertTrue(plan.overlays.all { it.endMs > it.startMs })
        // Nhạc nền được giữ nguyên nếu người dùng đã chọn.
        assertEquals("/data/music.mp3", plan.audio.backgroundMusic)
    }

    @Test
    fun `zero density keeps only the hook`() {
        val style = StyleProfile.default().copy(overlayDensity = 0f)
        val plan = director().offlinePlan("chỉ cắt", listOf(asset("a.mp4", 12_000)), style, null)
        assertTrue(plan.clips.isNotEmpty())
        // Hook luôn được giữ — đó là thứ giữ người xem 3 giây đầu — nhưng không thêm caption.
        assertEquals(1, plan.overlays.size)
        assertEquals(0L, plan.overlays[0].startMs)
    }
}

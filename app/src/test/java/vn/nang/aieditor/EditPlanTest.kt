package vn.nang.aieditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.nang.aieditor.editor.EditPlan

class EditPlanTest {

    @Test
    fun `parses plain json`() {
        val plan = EditPlan.fromJson(
            """
            {"title":"Biển xanh","summary":"Video ngắn","aspect_ratio":"9:16","resolution":"1080p","fps":30,
             "clips":[{"source":"/data/a.mp4","start_ms":0,"end_ms":5000,"transition":"fade","speed":1.0,"volume":1.0}],
             "audio":{"background_music":"/data/m.mp3","music_volume":0.3,"duck_music":true,"mute_original":false},
             "subtitles":{"enabled":true,"language":"vi","burn_in":false,
               "style":{"font_size":20,"primary_color":"#FFFFFF","outline_color":"#000000","bold":true,"position":"bottom"}},
             "effects":[{"type":"contrast","intensity":0.4}],
             "capcut":{"template":"Travel","steps":["Mở CapCut","Xuất"],"auto_export":true},
             "notes":["Dùng nhạc nhẹ"]}
            """.trimIndent()
        )
        assertEquals("Biển xanh", plan.title)
        assertEquals(1, plan.clips.size)
        assertEquals(5000L, plan.clips[0].endMs)
        assertEquals(0.3f, plan.audio.musicVolume, 0.001f)
        assertTrue(plan.subtitles.enabled)
        assertEquals(20, plan.subtitles.style.fontSize)
        assertEquals(2, plan.capcut.steps.size)
    }

    @Test
    fun `strips markdown fence and chatter`() {
        val raw = """
            Đây là kế hoạch:
            ```json
            {"title":"Test","clips":[{"source":"x.mp4"}]}
            ```
            Chúc bạn thành công.
        """.trimIndent()
        val plan = EditPlan.fromJson(raw)
        assertEquals("Test", plan.title)
        assertEquals("x.mp4", plan.clips[0].source)
    }

    @Test
    fun `clamps invalid values and drops clips without source`() {
        val plan = EditPlan.fromJson(
            """{"aspect_ratio":"3:2","resolution":"8k","fps":200,
                "clips":[{"source":""},{"source":"b.mp4","speed":99,"volume":-5}]}"""
        )
        assertEquals("9:16", plan.aspectRatio)
        assertEquals("1080p", plan.resolution)
        assertEquals(60, plan.fps)
        assertEquals(1, plan.clips.size)
        assertEquals(4f, plan.clips[0].speed, 0.001f)
        assertEquals(0f, plan.clips[0].volume, 0.001f)
        assertNull(plan.clips[0].startMs)
    }

    @Test
    fun `roundtrip keeps data`() {
        val plan = EditPlan.fromJson(
            """{"title":"Round","clips":[{"source":"a.mp4","start_ms":1000,"end_ms":3000}],
                "audio":{"mute_original":true},"subtitles":{"enabled":true}}"""
        )
        val again = EditPlan.fromJson(plan.toJson().toString())
        assertEquals(plan.title, again.title)
        assertEquals(plan.clips.size, again.clips.size)
        assertEquals(plan.clips[0].startMs, again.clips[0].startMs)
        assertTrue(again.audio.muteOriginal)
    }

    @Test
    fun `parses text overlays and clamps them`() {
        val plan = EditPlan.fromJson(
            """
            {"title":"Overlay","clips":[{"source":"a.mp4"}],
             "overlays":[
               {"text":"3 sai lam","start_ms":0,"end_ms":3000,"position":"center","font_size":900,"animation":"pop"},
               {"text":"cuoi","start_ms":-500,"end_ms":100,"position":"bottom","font_size":40}
             ]}
            """.trimIndent()
        )
        assertEquals(2, plan.overlays.size)
        // font_size bị kẹp về 200, start không âm, end phải sau start ít nhất 200ms
        assertEquals(200, plan.overlays[0].fontSize)
        assertEquals(0L, plan.overlays[1].startMs)
        assertTrue(plan.overlays[1].endMs >= 200L)
        assertEquals("pop", plan.overlays[0].animation)
    }

    @Test
    fun `overlays survive a json roundtrip`() {
        val plan = EditPlan.fromJson(
            """{"title":"O","overlays":[{"text":"hook","start_ms":0,"end_ms":2500,"box_color":"#000000"}]}"""
        )
        val again = EditPlan.fromJson(plan.toJson().toString())
        assertEquals(1, again.overlays.size)
        assertEquals("hook", again.overlays[0].text)
        assertEquals("#000000", again.overlays[0].boxColor)
    }
}

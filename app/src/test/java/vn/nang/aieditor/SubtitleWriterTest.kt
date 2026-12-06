package vn.nang.aieditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.nang.aieditor.editor.SubtitleCue
import vn.nang.aieditor.editor.SubtitleStyle
import vn.nang.aieditor.editor.SubtitleWriter

class SubtitleWriterTest {

    @Test
    fun `srt has index timing and text`() {
        val srt = SubtitleWriter.srt(
            listOf(
                SubtitleCue(0, 1500, "Xin chào"),
                SubtitleCue(1500, 3200, "Đây là NANG AI")
            )
        )
        assertTrue(srt.startsWith("1\n00:00:00,000 --> 00:00:01,500\nXin chào"))
        assertTrue(srt.contains("2\n00:00:01,500 --> 00:00:03,200\nĐây là NANG AI"))
    }

    @Test
    fun `ass converts colors to bgr`() {
        val ass = SubtitleWriter.ass(
            listOf(SubtitleCue(0, 1000, "Test")),
            SubtitleStyle(primaryColor = "#FF0000", outlineColor = "#0000FF")
        )
        assertTrue(ass.contains("&H000000FF"))
        assertTrue(ass.contains("&H00FF0000"))
        assertTrue(ass.contains("Dialogue: 0,0:00:00.00,0:00:01.00,Nang"))
    }

    @Test
    fun `long cue is split into smaller cues`() {
        val cues = SubtitleWriter.splitLongCues(
            listOf(SubtitleCue(0, 6000, "một hai ba bốn năm sáu bảy tám chín mười mười một mười hai")),
            maxChars = 20
        )
        assertTrue(cues.size > 1)
        assertTrue(cues.all { it.text.length <= 20 })
        assertEquals(0L, cues.first().startMs)
        assertEquals(6000L, cues.last().endMs)
    }
}

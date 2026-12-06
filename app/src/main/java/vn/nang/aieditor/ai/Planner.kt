package vn.nang.aieditor.ai

import vn.nang.aieditor.editor.EditPlan

data class MediaAsset(
    val name: String,
    val uri: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean
) {
    fun describe(): String =
        "- $name | uri=$uri | ${durationMs / 1000.0}s | ${width}x$height | audio=${if (hasAudio) "có" else "không"}"
}

/**
 * Biến câu lệnh tiếng Việt (kèm danh sách media thật) thành EditPlan có cấu trúc.
 */
class Planner(private val router: AiRouter) {

    suspend fun plan(instruction: String, assets: List<MediaAsset>, history: List<AiMessage> = emptyList()): Pair<ProviderConfig, EditPlan> {
        val assetBlock = if (assets.isEmpty()) {
            "(chưa có media nào – hãy để clips rỗng và ghi chú cần người dùng thêm video)"
        } else assets.joinToString("\n") { it.describe() }

        val user = buildString {
            appendLine("YÊU CẦU NGƯỜI DÙNG:")
            appendLine(instruction.trim())
            appendLine()
            appendLine("MEDIA CÓ SẴN (chỉ được dùng đúng uri này, không bịa uri):")
            appendLine(assetBlock)
        }

        val messages = history.takeLast(6) + AiMessage("user", user)
        val (config, raw) = router.withFallback(Capabilities.PLAN) {
            it.complete(messages, SYSTEM_PROMPT, jsonMode = true, maxTokens = 3000, temperature = 0.3)
        }
        val plan = EditPlan.fromJson(raw)
        return config to plan
    }

    suspend fun revise(instruction: String, current: EditPlan, assets: List<MediaAsset>): Pair<ProviderConfig, EditPlan> {
        val user = buildString {
            appendLine("KẾ HOẠCH HIỆN TẠI:")
            appendLine(current.toJson().toString())
            appendLine()
            appendLine("YÊU CẦU CHỈNH SỬA:")
            appendLine(instruction.trim())
            appendLine()
            appendLine("MEDIA CÓ SẴN:")
            appendLine(assets.joinToString("\n") { it.describe() })
        }
        val (config, raw) = router.withFallback(Capabilities.PLAN) {
            it.complete(listOf(AiMessage("user", user)), SYSTEM_PROMPT, jsonMode = true, maxTokens = 3000, temperature = 0.3)
        }
        return config to validate(EditPlan.fromJson(raw), assets)
    }

    /**
     * AI đôi khi bịa hoặc viết lại đường dẫn media. Lọc lại theo danh sách thật để
     * render không chết ở bước "Không tìm thấy media", và ghi chú rõ số clip bị bỏ.
     */
    private fun validate(plan: EditPlan, assets: List<MediaAsset>): EditPlan {
        if (assets.isEmpty()) return plan
        val valid = plan.clips.filter { clip ->
            assets.any { asset ->
                asset.uri == clip.source ||
                    asset.uri.endsWith(clip.source) ||
                    clip.source.endsWith(asset.uri) ||
                    asset.name == clip.source
            }
        }
        val dropped = plan.clips.size - valid.size
        if (dropped <= 0) return plan
        return plan.copy(
            clips = valid,
            notes = plan.notes + "Đã bỏ $dropped clip vì nguồn AI trả về không có trong Studio."
        )
    }

    suspend fun chat(messages: List<AiMessage>, system: String? = null): Pair<ProviderConfig, String> =
        router.withFallback(Capabilities.CHAT) { it.complete(messages, system, maxTokens = 1500) }

    companion object {
        val SYSTEM_PROMPT = """
            Bạn là NANG AI, đạo diễn dựng video cho ứng dụng Android "NANG AI EDITOR".
            Bạn nói tiếng Việt, hiểu lệnh tiếng Việt (kể cả viết tắt, không dấu, teencode).
            Nhiệm vụ: chuyển yêu cầu thành KẾ HOẠCH DỰNG có cấu trúc.

            Chỉ trả về MỘT đối tượng JSON hợp lệ, không markdown, không giải thích ngoài JSON.
            Lược đồ:
            {
              "title": string,
              "summary": string (1-2 câu tiếng Việt),
              "aspect_ratio": "9:16" | "16:9" | "1:1" | "4:5",
              "resolution": "720p" | "1080p" | "4k",
              "fps": 24-60,
              "clips": [
                {"source": "<uri CHÍNH XÁC từ danh sách media>", "start_ms": number|null,
                 "end_ms": number|null, "transition": "none|fade|slide|zoom", "speed": 0.25-4,
                 "volume": 0-2, "note": string}
              ],
              "audio": {"background_music": string|null, "music_volume": 0-1,
                        "voiceover": string|null, "duck_music": boolean, "mute_original": boolean},
              "subtitles": {"enabled": boolean, "language": "vi"|"en"|..., "burn_in": boolean,
                            "style": {"font_name": string, "font_size": 10-48,
                                      "primary_color": "#RRGGBB", "outline_color": "#RRGGBB",
                                      "bold": boolean, "position": "bottom"|"center"|"top"}},
              "effects": [{"type": "brightness|contrast|saturation|sharpen|vignette|blur", "intensity": 0-1}],
              "capcut": {"template": string|null, "steps": [string], "auto_export": boolean},
              "notes": [string]
            }

            Quy tắc:
            1. Chỉ dùng uri có trong danh sách media. Không bịa tên file.
            2. Nếu người dùng không nói cắt, hãy để start_ms/end_ms là null (dùng toàn bộ clip).
            3. Sắp xếp clips theo thứ tự kể chuyện hợp lý; tổng thời lượng bám yêu cầu (ví dụ "video 30 giây").
            4. Nếu yêu cầu mơ hồ, chọn phương án hợp lý nhất và ghi lý do ngắn trong notes.
            5. capcut.steps chỉ gồm các bước thao tác trên giao diện CapCut bằng tiếng Việt ngắn gọn.
            6. Không bao giờ đề xuất mua bản quyền, đăng nhập hộ, hay đăng video công khai.
            7. Nếu không có media, clips = [] và notes nêu rõ cần thêm video.
        """.trimIndent()
    }
}

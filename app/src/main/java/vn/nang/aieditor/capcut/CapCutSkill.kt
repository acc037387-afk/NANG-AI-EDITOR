package vn.nang.aieditor.capcut

/**
 * Một bước trong kỹ năng.
 *
 * Khác hẳn cách cũ (bấm một nút rồi đi tiếp), mỗi bước biết:
 *  - **mục đích** cần đạt ([purpose]) chứ không chỉ một chuỗi nhãn cứng;
 *  - **chờ** màn hình chuyển sang trạng thái mong đợi ([waitForLabels]);
 *  - **chờ lâu** khi CapCut đang xử lý nặng ([longWaitMs]) — nhận dạng giọng nói
 *    cho phụ đề mất 20–90 giây, đây chính là chỗ agent cũ "đứng hình";
 *  - bước **không bắt buộc** ([optional]) thì trượt không tính là hỏng;
 *  - **cuộn thanh công cụ** để tìm nút nằm ngoài màn hình ([scrollToFind]).
 */
data class SkillStep(
    val purpose: Purpose,
    val title: String,
    val labels: List<String> = emptyList(),
    val optional: Boolean = false,
    val waitForLabels: List<String> = emptyList(),
    val settleMs: Long = 700,
    val timeoutMs: Long = 10_000,
    val scrollToFind: Boolean = true,
    /** > 0 ⇒ chờ tới khi nút xuất hiện (tối đa ngần này ms) rồi mới bấm. */
    val longWaitMs: Long = 0,
    /** Trong [longWaitMs] đầu, không bấm sớm hơn ngần này ms (tránh bấm "Xong" của panel cũ). */
    val minWaitMs: Long = 0
)

/** Một kỹ năng chỉnh sửa trên CapCut = chuỗi bước có kiểm chứng. */
data class CapCutSkill(
    val id: String,
    val title: String,
    val goal: String,
    val steps: List<SkillStep>
) {
    val requiredSteps: Int get() = steps.count { !it.optional }
}

/**
 * THƯ VIỆN KỸ NĂNG CAPCUT.
 *
 * Đây là phần "học chỉnh sửa trên CapCut" được đóng gói sẵn: mỗi kỹ năng là một
 * quy trình đúng như người dùng vẫn làm tay, kèm điều kiện chờ thật.
 */
object CapCutSkills {

    /**
     * PHỤ ĐỀ TỰ ĐỘNG — kỹ năng quan trọng nhất, sửa đúng lỗi "kẹt ở phần phụ đề".
     *
     * Luồng thật trên CapCut:
     *   thanh công cụ → "Phụ đề" → panel mở ra → "Tự động tạo phụ đề"
     *   → (hộp thoại chọn ngôn ngữ) → "Tạo" → **vòng xoay nhận dạng 20–90s**
     *   → "Xong".
     *
     * Bản cũ bấm đúng một lần vào "Phụ đề" rồi chuyển sang bước xuất, nên người
     * dùng thấy nó "vào được nhưng không biết làm gì tiếp".
     */
    val AUTO_CAPTIONS = CapCutSkill(
        id = "auto_captions",
        title = "Phụ đề tự động",
        goal = "Bật phụ đề tự động cho toàn bộ video",
        steps = listOf(
            SkillStep(
                purpose = Purpose.OPEN_CAPTIONS,
                title = "Mở bảng Phụ đề",
                labels = listOf("Phụ đề", "Captions", "Phụ đề tự động", "Văn bản", "Text"),
                waitForLabels = listOf(
                    "Tự động tạo phụ đề", "Auto captions", "Nhận dạng giọng nói",
                    "Tạo phụ đề", "Phụ đề tự động", "Ngôn ngữ"
                ),
                timeoutMs = 14_000,
                settleMs = 900
            ),
            SkillStep(
                purpose = Purpose.AUTO_CAPTIONS,
                title = "Bấm \"Tự động tạo phụ đề\"",
                labels = listOf(
                    "Tự động tạo phụ đề", "Auto captions", "Phụ đề tự động",
                    "Nhận dạng giọng nói", "Tạo phụ đề", "Auto subtitle", "Tạo phụ đề tự động"
                ),
                waitForLabels = listOf("Tạo", "Start", "Bắt đầu", "Ngôn ngữ", "Language", "Tiếng Việt"),
                timeoutMs = 12_000,
                settleMs = 900
            ),
            SkillStep(
                purpose = Purpose.LANGUAGE,
                title = "Chọn ngôn ngữ (nếu CapCut hỏi)",
                labels = listOf("Tiếng Việt", "Vietnamese", "Ngôn ngữ", "Language"),
                optional = true,
                timeoutMs = 4_000,
                settleMs = 700
            ),
            SkillStep(
                purpose = Purpose.GENERATE,
                title = "Bấm \"Tạo\" để bắt đầu nhận dạng",
                labels = listOf("Tạo", "Start", "Bắt đầu", "Generate", "Nhận dạng", "Tạo phụ đề"),
                timeoutMs = 8_000,
                settleMs = 1_500
            ),
            SkillStep(
                purpose = Purpose.CONFIRM,
                title = "Chờ nhận dạng giọng nói rồi bấm \"Xong\"",
                labels = listOf("Xong", "Done", "Hoàn tất", "Hoàn thành", "✓", "Đóng", "Close"),
                optional = true,
                longWaitMs = 120_000,
                minWaitMs = 6_000,
                timeoutMs = 6_000,
                settleMs = 800
            )
        )
    )

    /** XUẤT VIDEO — chờ tới khi xuất xong mới bấm tiếp. */
    val EXPORT = CapCutSkill(
        id = "export",
        title = "Xuất video",
        goal = "Xuất video ra thư viện",
        steps = listOf(
            SkillStep(
                purpose = Purpose.EXPORT,
                title = "Mở màn hình xuất",
                labels = listOf("Xuất", "Export", "Xuất video"),
                waitForLabels = listOf("Xuất video", "Export", "Độ phân giải", "1080P", "Lưu"),
                timeoutMs = 12_000,
                settleMs = 1_200
            ),
            SkillStep(
                purpose = Purpose.EXPORT,
                title = "Bấm \"Xuất video\"",
                labels = listOf("Xuất video", "Export", "Xuất", "1080P", "Lưu", "Save"),
                timeoutMs = 10_000,
                settleMs = 1_800
            ),
            SkillStep(
                purpose = Purpose.CONFIRM,
                title = "Chờ xuất xong",
                labels = listOf("Xong", "Done", "Hoàn tất", "Chia sẻ", "Share", "Đã lưu"),
                optional = true,
                longWaitMs = 180_000,
                minWaitMs = 8_000,
                timeoutMs = 6_000,
                settleMs = 800
            )
        )
    )

    /** THÊM NHẠC NỀN. */
    val ADD_MUSIC = CapCutSkill(
        id = "add_music",
        title = "Thêm nhạc nền",
        goal = "Chèn nhạc nền vào dự án",
        steps = listOf(
            SkillStep(
                purpose = Purpose.AUDIO,
                title = "Mở Âm thanh",
                labels = listOf("Âm thanh", "Audio", "Nhạc", "Music"),
                waitForLabels = listOf("Nhạc", "Music", "Thêm âm thanh", "Add audio", "Âm thanh"),
                timeoutMs = 12_000,
                settleMs = 900
            ),
            SkillStep(
                purpose = Purpose.AUDIO,
                title = "Chọn mục Nhạc",
                labels = listOf("Nhạc", "Music", "Thêm âm thanh", "Add audio", "Âm thanh"),
                timeoutMs = 8_000,
                settleMs = 900
            ),
            SkillStep(
                purpose = Purpose.CONFIRM,
                title = "Xác nhận chèn nhạc",
                labels = listOf("✓", "Sử dụng", "Use", "Thêm", "Add", "Xong", "Done"),
                optional = true,
                timeoutMs = 6_000,
                settleMs = 700
            )
        )
    )

    /** CẮT / CHIA ĐOẠN. */
    val TRIM = CapCutSkill(
        id = "trim",
        title = "Cắt đoạn",
        goal = "Cắt hoặc chia đoạn video",
        steps = listOf(
            SkillStep(
                purpose = Purpose.TRIM,
                title = "Mở Cắt",
                labels = listOf("Cắt", "Split", "Trim", "Chia"),
                waitForLabels = listOf("Chia", "Split", "Cắt", "Trim"),
                timeoutMs = 10_000,
                settleMs = 800
            ),
            SkillStep(
                purpose = Purpose.TRIM,
                title = "Bấm Chia / Cắt",
                labels = listOf("Chia", "Split", "Cắt", "Trim"),
                optional = true,
                timeoutMs = 6_000,
                settleMs = 700
            )
        )
    )

    /** TỈ LỆ KHUNG HÌNH. */
    val RATIO = CapCutSkill(
        id = "ratio",
        title = "Tỉ lệ khung hình",
        goal = "Đổi tỉ lệ khung hình (9:16 / 16:9 / 1:1)",
        steps = listOf(
            SkillStep(
                purpose = Purpose.RATIO,
                title = "Mở Tỉ lệ khung hình",
                labels = listOf("Tỉ lệ khung hình", "Tỷ lệ", "Tỉ lệ", "Aspect ratio", "Định dạng"),
                waitForLabels = listOf("9:16", "16:9", "1:1", "4:3"),
                timeoutMs = 10_000,
                settleMs = 800
            ),
            SkillStep(
                purpose = Purpose.CONFIRM,
                title = "Chọn tỉ lệ",
                labels = listOf("9:16", "16:9", "1:1", "4:3"),
                optional = true,
                timeoutMs = 5_000,
                settleMs = 700
            )
        )
    )

    /** HIỆU ỨNG / BỘ LỌC. */
    val EFFECTS = CapCutSkill(
        id = "effects",
        title = "Hiệu ứng",
        goal = "Áp hiệu ứng hoặc bộ lọc",
        steps = listOf(
            SkillStep(
                purpose = Purpose.EFFECTS,
                title = "Mở Hiệu ứng",
                labels = listOf("Hiệu ứng", "Effects", "Bộ lọc", "Filters"),
                waitForLabels = listOf("Áp dụng", "Apply", "✓", "Xong", "Done"),
                timeoutMs = 12_000,
                settleMs = 900
            ),
            SkillStep(
                purpose = Purpose.CONFIRM,
                title = "Áp dụng hiệu ứng",
                labels = listOf("✓", "Áp dụng", "Apply", "Xong", "Done"),
                optional = true,
                timeoutMs = 6_000,
                settleMs = 700
            )
        )
    )

    val ALL: List<CapCutSkill> = listOf(
        AUTO_CAPTIONS, EXPORT, ADD_MUSIC, TRIM, RATIO, EFFECTS
    )

    fun byId(id: String): CapCutSkill? = ALL.firstOrNull { it.id == id }

    /**
     * Ánh xạ một bước kịch bản (chữ người dùng/AI viết) sang kỹ năng.
     * Trả `null` ⇒ không có kỹ năng, agent dùng đường bấm-một-nút cũ.
     */
    fun forStep(raw: String): CapCutSkill? {
        val s = capcutNorm(raw)
        if (s.isBlank()) return null
        return when {
            s.contains("phu de") || s.contains("caption") || s.contains("subtitle") -> AUTO_CAPTIONS
            s.contains("xuat") || s.contains("export") -> EXPORT
            s.contains("nhac") || s.contains("music") || s.contains("am thanh") ||
                s.contains("audio") -> ADD_MUSIC
            s.contains("cat") || s.contains("trim") || s.contains("split") ||
                s.contains("chia") || s.contains("tach") -> TRIM
            s.contains("ti le") || s.contains("ty le") || s.contains("ratio") ||
                s.contains("khung hinh") -> RATIO
            s.contains("hieu ung") || s.contains("effect") || s.contains("loc") ||
                s.contains("filter") -> EFFECTS
            else -> null
        }
    }
}

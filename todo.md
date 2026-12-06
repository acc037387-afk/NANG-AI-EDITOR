# TODO — NANG AI EDITOR

## 1. Khung dự án
- [x] Clone repo, đọc code khởi điểm (1 màn hình placeholder)
- [x] Cấu hình Gradle: AGP 8.7.3, Kotlin 2.0.21, compileSdk 35, minSdk 26, Java 17
- [x] Thêm dependencies: Compose Material3, lifecycle-viewmodel-compose, security-crypto, documentfile
- [x] AndroidManifest: quyền, queries CapCut, service trợ năng, foreground service, FileProvider
- [x] AppGraph (singleton) + NangApplication

## 2. Lớp AI
- [x] 5 provider: OpenAI, Gemini, Claude, DeepSeek, Grok (3 wire format: OpenAI/Gemini/Claude)
- [x] Lưu API key mã hoá EncryptedSharedPreferences (fallback prefs thường)
- [x] AiRouter: chấm điểm năng lực, fallback tự động, cooldown 90s
- [x] Vision (ảnh base64) cho Gemini/OpenAI/Claude
- [x] Planner: prompt tiếng Việt + schema JSON EditPlan
- [x] Parser khoan dung: bóc markdown fence, clamp giá trị, bỏ clip rỗng

## 3. Lớp dựng video
- [x] NativeVideoEngine: trim, concat, muxAudio, extractAudio (MediaExtractor/MediaMuxer)
- [x] MediaProbe: đọc thời lượng, kích thước, có audio
- [x] Whisper: multipart upload, verbose_json, timestamp từng segment
- [x] SubtitleWriter: SRT + ASS, chia cue dài > 42 ký tự
- [x] FfmpegBridge (plugin tuỳ chọn): burn phụ đề, hiệu ứng màu, scale 1080p, mix audio
- [x] RenderPipeline: trim → concat → audio → phụ đề → hiệu ứng → scale → publish
- [x] OutputStore: publish vào Movies/NANG AI EDITOR qua MediaStore
- [x] RenderService: foreground service + tiến trình trên notification

## 4. CapCut + quan sát màn hình
- [x] CapCutAccessibilityService: đọc cây UI, click theo text, gesture fallback, screenshot API 30+
- [x] CapCutAgent: mở CapCut, share media qua FileProvider, chạy kịch bản từng bước, dừng khi lệch UI
- [x] ScreenCaptureService: MediaProjection + VirtualDisplay + ImageReader → JPEG
- [x] VisionAnalyzer: gửi ảnh chụp cho AI vision, trả về mô tả tiếng Việt

## 5. UI
- [x] Theme tối Material3 (cam #FF8A32)
- [x] 5 tab: Chat, AI, Studio, CapCut, Plugin
- [x] Chat: hội thoại nhiều lượt, đổi AI, gửi ảnh
- [x] AI: bật/tắt provider, nhập key/model/endpoint, kiểm tra tất cả, cấu hình Whisper, mặc định tỉ lệ/độ phân giải
- [x] Studio: chọn video, danh sách media, lệnh tiếng Việt, tạo/sửa kế hoạch, render + tiến trình + log, mở/chia sẻ kết quả
- [x] CapCut: trạng thái trợ năng, đọc màn hình, chụp + phân tích AI, kịch bản, hộp thoại xác nhận
- [x] Plugin: cài ffmpeg binary, thêm provider qua JSON, tài liệu kiến trúc plugin
- [x] Nhận video chia sẻ từ app khác (SEND / SEND_MULTIPLE)

## 6. Build & phát hành
- [x] Unit test: EditPlanTest (4), SubtitleWriterTest (3)
- [x] Build local: assembleDebug OK, testDebugUnitTest OK
- [x] APK debug 17MB, minSdk 26, targetSdk 35, đã ký debug, không native lib → chạy trên OPPO A58
- [x] Push branch `feat/complete-app`, mở PR #1
- [ ] CI GitHub Actions: workflow hiện tại lỗi `sdkmanager: command not found`; GitHub App không có quyền `workflows` để sửa file workflow → cần người dùng sửa workflow (nội dung đã ghi trong PR)

## Rà soát toàn bộ lỗi (bản 1.2.0)
- [x] Đọc lại 31 file Kotlin, đối chiếu chữ ký hàm với nơi gọi
- [x] Sửa 4 lỗi engine làm mất tiếng / ghép sai (muxAudio, concat, trim PTS)
- [x] Thực thi speed, transition, chuẩn hoá độ phân giải, âm lượng nhạc trong RenderPipeline
- [x] Sửa crash RenderService.stop, MediaStore IS_PENDING, ScreenCaptureService token
- [x] Đồng bộ package CapCut ở 4 nơi; parser AI chịu lỗi Gemini/Claude
- [x] Planner lọc clip bịa; MediaLibrary chặn đầy bộ nhớ
- [x] Build lại: assembleDebug + testDebugUnitTest thành công, APK 1.2.0 đã ký

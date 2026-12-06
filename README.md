# NANG AI EDITOR

Ứng dụng Android dựng video có AI: hiểu lệnh tiếng Việt, lập kế hoạch dựng, cắt/ghép/thay nhạc thật,
tạo phụ đề bằng Whisper, điều khiển CapCut qua Accessibility và quan sát màn hình bằng MediaProjection.

## Tải APK
Vào tab **Actions** → workflow **Android APK** → chọn lần chạy mới nhất → tải artifact
`nang-ai-editor-debug-apk`. APK nằm trong `app/build/outputs/apk/debug/`.

Build thủ công:

```bash
gradle testDebugUnitTest assembleDebug
```

## Đã hoàn thiện

### 1. Đa nhà cung cấp AI + API key
- OpenAI, Gemini, Claude, DeepSeek, Grok (xAI) — mỗi provider cấu hình key/model/endpoint riêng.
- `AiRouter` chấm điểm theo năng lực (`chat`, `plan`, `vision`, `code`, `fast`, `cheap`),
  tự fallback khi provider lỗi và tạm nghỉ 90 giây cho provider hỏng.
- Key lưu bằng `EncryptedSharedPreferences` (AES256-GCM + Android Keystore), có cảnh báo nếu máy không hỗ trợ.
- Plugin provider: thêm endpoint tương thích OpenAI (proxy nội bộ, Ollama, LM Studio, gateway công ty).

### 2. Hiểu lệnh tiếng Việt → EditPlan
- `Planner` gửi media thật (tên, uri, thời lượng, độ phân giải, có tiếng hay không) kèm prompt hệ thống.
- Kết quả là JSON có kiểm chứng: `clips[]`, `audio`, `subtitles`, `effects`, `capcut.steps`, `notes`.
- Parser chịu lỗi: bóc markdown fence, bỏ lời dẫn, clamp giá trị sai, loại clip thiếu source.
- Có chế độ "chỉnh theo yêu cầu" (revise) dựa trên kế hoạch hiện tại.

### 3. Engine dựng video thật (không phụ thuộc thư viện ngoài)
- `NativeVideoEngine` dùng `MediaExtractor` + `MediaMuxer`: cắt chính xác theo mốc, ghép nhiều clip,
  bỏ tiếng gốc, thay nhạc/voiceover, trích audio cho Whisper.
- Kiểm tra tương thích codec/độ phân giải trước khi ghép, báo lỗi rõ thay vì tạo file hỏng.
- Xuất vào `Movies/NANG AI EDITOR` qua MediaStore (Android 10+) hoặc thư mục công khai (Android 8–9).
- `RenderService` giữ tiến trình sống và hiển thị tiến độ trên notification.

### 4. Phụ đề
- `WhisperClient` gửi multipart tới OpenAI/Groq/faster-whisper, nhận `verbose_json` có timestamp.
- Sinh `.srt` (chia câu dài ≤ 42 ký tự) và `.ass` (style màu, cỡ chữ, vị trí).
- Burn-in vào hình khi có plugin ffmpeg; nếu không, vẫn xuất kèm file phụ đề.

### 5. CapCut Agent
- `CapCutAccessibilityService` đọc cây giao diện, tìm theo text/contentDescription/viewId,
  bấm bằng ACTION_CLICK hoặc gesture dự phòng, nhập text, back/home, chụp màn hình (API 30+).
- `CapCutAgent` chạy kịch bản: mở CapCut, đẩy media qua share intent (FileProvider),
  chọn template, bật phụ đề, xuất video. Không khớp giao diện thì **dừng và ghi log**, không bấm mò.
- Hộp thoại xác nhận trước khi thao tác trên app khác (mặc định bật).

### 6. AI quan sát màn hình
- `ScreenCaptureService` dùng MediaProjection (cấp quyền từng phiên), chụp frame JPEG.
- `VisionAnalyzer` gửi ảnh cho model vision (OpenAI/Gemini/Claude) và nhận mô tả + bước tiếp theo.

### 7. Plugin & ffmpeg
- Plugin JSON trong `filesDir/plugins` (`provider` hoặc `tool`).
- Cài ffmpeg binary arm64 do người dùng chọn → `chmod +x` → dùng cho burn phụ đề, hiệu ứng màu, scale 1080p.

### 8. Kiểm thử & CI
- Unit test cho parser `EditPlan` và `SubtitleWriter` (SRT/ASS/chia câu).
- GitHub Actions: unit test → `assembleDebug` → upload APK + báo cáo test.

## Giới hạn có chủ đích
- Không nhúng ffmpeg vào APK (dung lượng + giấy phép) → các bước nặng là tuỳ chọn.
- Chưa có backend proxy: key nằm trên máy người dùng, không chia sẻ APK đã nhập key.
- CapCut đổi giao diện theo phiên bản; agent dừng khi không khớp thay vì đoán.
- Chưa hỗ trợ đăng video công khai, mua bản quyền, đăng nhập hộ — không nằm trong phạm vi an toàn.

## Cấu trúc
```
app/src/main/java/vn/nang/aieditor/
├── ai/        AiCore (3 wire format), AiRouter, Planner, WhisperClient
├── editor/    EditPlan, NativeVideoEngine, RenderPipeline, SubtitleWriter, FfmpegBridge, OutputStore, RenderService
├── capcut/    CapCutAccessibilityService, CapCutAgent
├── capture/   ScreenCaptureService, VisionAnalyzer
├── core/      AppGraph, SettingsStore, MediaLibrary, PluginManager
└── ui/        AppViewModel, NangApp, screens/*
```

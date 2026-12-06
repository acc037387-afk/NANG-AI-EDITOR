# NANG AI EDITOR – hoàn thiện

## 1. Khung dự án
- [x] Clone repo, đọc mã hiện có
- [ ] Cấu hình Gradle: dependency, security-crypto, buildConfig
- [ ] Manifest: quyền, service Accessibility/MediaProjection/Foreground

## 2. Lớp AI (đa nhà cung cấp)
- [ ] Model + interface AiProvider
- [ ] OpenAI / Gemini / Claude / DeepSeek / Grok adapters
- [ ] AiRouter: chọn theo năng lực, fallback, health
- [ ] Planner: hiểu lệnh tiếng Việt -> EditPlan JSON
- [ ] Whisper: transcribe + SRT

## 3. Lớp dựng video
- [ ] EditPlan models + parser
- [ ] MediaProbe
- [ ] NativeVideoEngine: trim / concat / mute / thay audio
- [ ] Subtitle writer (SRT/ASS)
- [ ] RenderPipeline + lưu vào Movies (MediaStore)
- [ ] FfmpegBridge (plugin tuỳ chọn: burn phụ đề, hiệu ứng)

## 4. CapCut + quan sát màn hình
- [ ] AccessibilityService + config XML
- [ ] CapCutAgent: script, tìm node, retry, an toàn
- [ ] MediaProjection service + chụp frame
- [ ] VisionAnalyzer (AI nhìn màn hình)

## 5. UI
- [ ] Theme + khung điều hướng
- [ ] Chat
- [ ] AI Manager (5 provider + key mã hoá)
- [ ] Video Studio (chọn media, plan, render, tiến độ)
- [ ] CapCut Agent
- [ ] Plugins

## 6. Build & phát hành
- [ ] GitHub Actions: test + assembleDebug + artifact
- [ ] Push branch, tạo PR
- [ ] Chạy CI, tải APK, xác minh

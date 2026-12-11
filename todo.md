# NANG AI EDITOR — Tiến độ

## v1.2.6 — Sửa TRIỆT ĐỂ chuỗi tự chỉnh sửa CapCut
- [x] Fix gốc #1: thêm `canPerformGestures="true"` (dispatchGesture luôn false trước đây)
- [x] Fix gốc #2: clickNode 3 lớp, 12 cấp tổ tiên, bounds 0x0 → dùng tổ tiên có kích thước
- [x] Fix gốc #3: runPlan không còn `return results` khi một bước trượt
- [x] Fix gốc #4: screenSignature() + clickVerified() kiểm chứng sau khi bấm
- [x] Fix gốc #5: bộ nhãn Việt/Anh rộng + fallback AI chọn nhãn từ text thật
- [x] Thêm ensureImported() + ensureEditor() + defaultSteps(plan)
- [x] Thêm tap()/swipeUp()/centerOf()/refreshRoot()/clickableLabels()/dumpTree()
- [x] Tự kiểm tra mở rộng 7 → 9 mục (thêm cử chỉ + nút bấm đọc được)
- [x] Build APK 1.2.6 (versionCode 10) — BUILD SUCCESSFUL
- [x] Verify: canPerformGestures=true, typeAllMask, exported=true, chữ ký trùng 1.2.5
- [x] Viết BUGFIX-1.2.6.md, commit + push

## Chờ người dùng
- [ ] Cài đè APK 1.2.6, TẮT rồi BẬT lại trợ năng (bắt buộc)
- [ ] Chạy "Tự kiểm tra" → gửi kết quả 9 dòng

## Bản 1.2.7 — Sửa lỗi "không chạm vào được màn hình"

- [x] Xác định nguyên nhân: `dispatchGesture(gesture, null, null)` không có `GestureResultCallback` → không thấy `onCancelled` → báo "đã bấm" giả
- [x] Thêm `dispatchAndWait()` với `GestureResultCallback` thật + `CountDownLatch` + timeout
- [x] Thêm `Semaphore(1)` chống chồng cử chỉ (dispatchGesture huỷ cử chỉ trước)
- [x] Thêm `HandlerThread("nang-gesture")` riêng cho callback, dọn trong `onDestroy()`
- [x] Đổi `clickNode()` → `clickNodeVerified()` (suspend, 3 tầng, tầng 3 có xác nhận)
- [x] `centerOf()` đi lên 10 cấp cha khi bounds 0×0
- [x] Thêm `tapAndWait()`, `swipeAndWait()`, `scrollForwardVerified()`
- [x] Thêm `@Volatile lastGestureError` trong companion, ghi lý do thật
- [x] `CapCutAgent.clickVerified()` dùng API mới, chèn `lastGestureError` vào `StepResult.detail`
- [x] Thêm `tapSelfTest()` — chạm thật tại (width/2, 6), chờ `onCompleted`
- [x] Thêm `gestureStatus()` — dòng tình trạng cử chỉ
- [x] Tự kiểm tra lên 10 mục, mục 10 là chạm thử thật
- [x] UI: dòng "Cử chỉ: ..." cập nhật 1,5s + nút "Chạm thử màn hình"
- [x] `AppViewModel.testTap()` cho UI
- [x] Bump versionCode 11 / versionName 1.2.7
- [x] Build thành công, APK 16.845.742 bytes
- [x] Kiểm chứng APK: versionCode 11, canPerformGestures=true, exported=true, dex có onCancelled, chữ ký SHA-256 khớp
- [x] Viết BUGFIX-1.2.7.md
- [x] Commit + push

## Chờ người dùng xác nhận

- [ ] Cài 1.2.7, tắt/bật lại trợ năng, chạy "Tự kiểm tra", gửi kết quả **mục 10**
- [ ] Nếu mục 10 đạt mà bước nào hỏng: gửi dòng "Đang có: ..." để bổ sung nhãn nút
- [ ] Dán nội dung `ci/android.yml.fixed` vào GitHub (token app thiếu quyền `workflows`)

## Bản 1.3.0 — Sửa 3 lỗi người dùng báo sau khi bấm "Chạy trên CapCut"

### Lỗi A — video chỉ nhập được 3 giây
- [x] Xác định nguyên nhân: FileProvider (phục vụ từ tiến trình app đang bận) + quyền URI bị thu hồi + MIME cứng `video/mp4`
- [x] Tạo `core/MediaExporter.kt`: xuất sang MediaStore `Movies/NANG AI EDITOR` (hệ thống phục vụ, không bị thu hồi quyền)
- [x] Dùng `IS_PENDING=1` khi ghi, `IS_PENDING=0` khi xong
- [x] `mimeOf()` map MIME thật theo đuôi file (mp4/mov/mkv/webm/3gp/avi/ts/flv/wmv/mts) + fallback `video/*`
- [x] Kiểm chứng sau xuất: `sizeOk` (byte > 0) + `durationOk` (lệch ≤ 400 ms so với gốc)
- [x] `grantUriPermission()` tường minh cho package CapCut
- [x] FileProvider chỉ còn là phương án cuối
- [x] `NativeVideoEngine.MediaProbe.probeUri()` đọc metadata từ `content://`
- [x] `ShareOutcome.durationReport` → hiện trong nhật ký

### Lỗi B — AI không tương tác được với CapCut
- [x] Xác định nguyên nhân: chỉ đọc `rootInActiveWindow` (MỘT cửa sổ) → không thấy PopupWindow/Dialog/BottomSheet
- [x] `allRoots()` gom root MỌI cửa sổ, khử trùng bằng identityHashCode
- [x] Viết lại `visibleTexts`/`find`/`clickableLabels`/`setTextInAnyField`/`scrollForwardVerified` duyệt `allRoots()`
- [x] `normalize()` không dấu (NFD + bỏ Mn + đ→d) → `matches()` không phân biệt dấu
- [x] `findBest(labels)` trả cả node và nhãn khớp để log rõ
- [x] `scrollToolbar()` vuốt NGANG thật thanh công cụ (code cũ dùng ACTION_SCROLL_FORWARD vô nghĩa với RecyclerView ngang)
- [x] `dumpAllWindows()` đổ cây giao diện mọi cửa sổ có nhãn `── WINDOW n ──`

### Lỗi C — rất khó thao tác
- [x] Xác định nguyên nhân: kịch bản chạy liền 7–15 bước, CapCut chiếm màn hình, app NANG bị đẩy xuống nền
- [x] `CapCutAgent.stepByStep` + `gate: CompletableDeferred` + `gateWait()`
- [x] `continueNow()` / `cancelRun()` / `isWaiting` / `lastStatus`
- [x] `gateWait` chèn sau nhập media, sau vào editor, sau MỖI bước, trước xuất
- [x] `cancelled` kiểm tra ở đầu mỗi vòng lặp
- [x] Tạo `overlay/FloatingPanelService.kt` — bảng nổi trên màn hình CapCut, kéo được, nhớ vị trí
- [x] Bảng nổi: ▶ Bước tiếp, ■ Dừng, Đọc MH, Dump, Chạm tâm, Vuốt ngang, ◀ Tool / Tool ▶
- [x] Dòng trạng thái đọc `CapCutAgent.lastStatus`, đổi màu theo tình trạng
- [x] `AndroidManifest.xml`: `SYSTEM_ALERT_WINDOW` + `FOREGROUND_SERVICE_SPECIAL_USE` + khai báo service với `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`
- [x] API tay trong agent: `tapFraction`, `swipeFraction`, `scrollToolbar`, `dumpAllWindows`
- [x] Mở rộng `addLabels`/`confirmImportLabels` (Thêm vào dự án, Tạo mới, Ảnh và video, Gallery, OK, Cho phép, Chọn tất cả, Hoàn tất…)
- [x] `AppViewModel`: `setStepByStep`, `continueStep`, `stopRun`, `toggleFloatingPanel`, `requestOverlayPermission`, `manualTap/Swipe/ScrollToolbar`, `dumpAllWindows`, `refreshOverlayState`
- [x] `CapCutScreen`: thẻ "ĐIỀU KHIỂN TỪNG BƯỚC" + thẻ "THAO TÁC TAY"
- [x] Bump versionCode 12 / versionName 1.3.0
- [x] Viết `BUGFIX-1.3.0.md`
- [x] Build APK 1.3.0 và kiểm chứng (16.895.102 bytes, SHA-256 2a39c2cb…, dex có FloatingPanelService/MediaExporter/allRoots/gateWait)
- [x] Commit + push lên `feat/complete-app` (c6e9a6c)

## Bản 1.3.1 — Sửa lỗi "Không cài đè lên được, xung đột"

- [x] Xác định nguyên nhân: `app/build.gradle.kts` KHÔNG có `signingConfig` ⇒ Gradle dùng debug keystore tự sinh trên máy build ⇒ mỗi máy một chữ ký khác nhau ⇒ `INSTALL_FAILED_UPDATE_INCOMPATIBLE`
- [x] Xác nhận bằng `apksigner`: APK 1.3.0 ký bằng keystore sinh lúc 09:36 hôm nay, khác bản 1.2.7 đang cài
- [x] Tạo `nang-release.jks` cố định (RSA 2048, 10.000 ngày, CN=NANG AI EDITOR) và commit vào repo
- [x] Thêm `signingConfigs.create("nang")` đọc từ keystore, cho phép ghi đè bằng `NANG_STORE_PASSWORD`/`NANG_KEY_ALIAS`/`NANG_KEY_PASSWORD`
- [x] Áp `signingConfig` cho CẢ `debug` và `release` ⇒ bản debug cũng cài đè được
- [x] Thêm `SettingsStore.exportJson()` / `importJson()` để giữ API key qua lần gỡ bắt buộc
- [x] Thêm `AppViewModel.exportSettingsToClipboard()` / `importSettingsFromClipboard()`
- [x] Thêm 2 nút **Xuất** / **Nhập** trong thẻ TUỲ CHỌN (tab CapCut)
- [x] Bump versionCode 13 / versionName 1.3.1
- [x] Build thành công, APK 17.035.164 bytes
- [x] Kiểm chứng: chữ ký APK `ccde3797…456a4` KHỚP chữ ký trong `nang-release.jks`
- [x] Viết `BUGFIX-1.3.1.md`
- [x] Commit + push (711e093)
- [ ] Người dùng: Xuất cấu hình → gỡ bản cũ → cài 1.3.1 → Nhập cấu hình → bật lại trợ năng

## Bản 1.4.0 — CHẾ ĐỘ TỰ HÀNH (autonomous loop)

Người dùng báo: *"Vẫn chưa được, nó phải tự làm tự ứng biến trong app CapCut chứ không phải theo trình tự luật lệ, phải có sự thích ứng và tự làm."*

Nguyên nhân: `runPlan()` chạy kịch bản cứng (danh sách nhãn cố định), đi tuần tự, không đọc lại màn hình sau mỗi bước, không đổi cách làm khi bước thất bại.

- [x] `agent/UiSnapshot.kt` — đọc TOÀN BỘ cửa sổ thành danh sách phần tử #id + nhãn + vai trò + toạ độ + cờ
- [x] `agent/AgentDecision.kt` — tap, tap_xy, long_press, swipe, type, scroll, back, home, wait, launch, note, done, fail
- [x] `agent/AgentMemory.kt` — ghi nhớ bài học giữa các lần chạy
- [x] `agent/AutonomousAgent.kt` — vòng lặp perceive → decide → act → verify → adapt
- [x] Kiểm chứng sau MỖI hành động bằng chữ ký màn hình
- [x] Chống lặp + chống kẹt
- [x] Vision: gửi ảnh chụp màn hình khi provider hỗ trợ
- [x] Từng bước + dừng khẩn
- [x] `AppGraph` + `AppViewModel` + `CapCutScreen`
- [x] Bump 1.4.0, build, BUGFIX doc, commit + push

## Bản 1.4.2 — BỎ YÊU CẦU GỬI TỆP (người dùng: "Đéo gửi được hệ thống mày đéo cho tao gửi")

- [x] Dọn ổ đĩa (đã về 83% trước khi build)
- [x] Tạo `agent/Diagnostics.kt` — báo cáo chữ 5 nhóm: quyền trợ năng, chạm thật, chụp màn hình, cây giao diện, model AI
- [x] `AppViewModel`: `runDiagnostics()`, `copyAgentLog()` (clipboard), `shareAgentLog()` (ACTION_SEND text/plain)
- [x] `CapCutScreen`: khối CHẨN ĐOÁN — nút Tự kiểm tra / Sao chép / Chia sẻ + vùng chữ bôi đen được
- [x] Tăng versionCode 16 / versionName 1.4.2
- [x] Build release: `versionCode='16' versionName='1.4.2'`, apksigner PASS, cert ccde3797…
- [x] Xác minh dex có `Diagnostics`, `runDiagnostics`, `copyAgentLog`, `shareAgentLog`, `agentDiag`
- [x] Viết `BUGFIX-1.4.2.md`
- [x] Commit `d602bc5` + push, remote FETCH_HEAD == local HEAD

## Bản 1.4.3 — SỬA 5 LỖI GỐC TỪ NHẬT KÝ THẬT CỦA NGƯỜI DÙNG (OPPO CPH2577, Android 15)

Người dùng dán nguyên báo cáo "TỰ KIỂM TRA" + log 46 dòng và nói:
*"tự làm tự ứng biến trong app capcut"* → *"Giờ AI tự làm tự ứng biến trong app capcut chứ không phải theo trình tự"* →
**"tự làm tự ứng biến trong app capcut chứ không phải theo trình tự"** → cuối cùng: **"nó tự làm tự ứng biến trong app capcut chứ không phải theo trình tự"**.

- [x] Đọc kỹ log: quyền tự động OK 100% (enabled, running, canRetrieveWindowContent, canPerformGestures, tapSelfTest=onCompleted, screenshot=182489 bytes) → lỗi nằm ở LOGIC, không phải máy
- [x] **LỖI 1** — `vn.nang.aieditor` nằm trong `ALLOWED_PACKAGES` → `isCapCutPackage()` trả TRUE cho chính app mình. Log: `Package: vn.nang.aieditor` / `Là CapCut: CÓ`. Sửa: thêm `OWN_PACKAGE`, `isOwnPackage()`, chặn trước mọi thứ, bỏ khỏi danh sách
- [x] **LỖI 2** — `hit()` so khớp ngược: nhãn `"AI"` (2 ký tự) khớp `"khong phai bay gio"` qua `"phAI"`. Log: `đóng nó ("AI")`. Sửa: chỉ so khớp ngược khi nhãn ≥ 5 ký tự
- [x] **LỖI 3** — heuristic "ô lớn nhất = ảnh thu nhỏ" bấm vào ô địa chỉ API. Log: `chọn ô lớn nhất ("https://api.openai.com/v1/chat/completions")`. Sửa: `isJunk()` loại phần tử `editable` + nhãn chứa http/api./openai/gemini/gpt-/endpoint/token/sk-…, áp cho MỌI danh sách ứng viên
- [x] **LỖI 4** — agent VÀO được CapCut (bước 4: `pkg=com.lemon.lvoverseas [CapCut]`) rồi chọn `back` → tự đá mình ra, lặp vô hạn. Sửa: trong CapCut TUYỆT ĐỐI không bấm back, chạm vùng nội dung (w/2, h*0.55)
- [x] **LỖI 5** — Gemini trả HTTP 503 "high demand" mỗi bước, mỗi bước chỉ gọi model 1 lần nên luôn rơi xuống LocalBrain. Sửa: `isTransient()` + 3 lần thử, backoff 1.2s/2.4s/3.6s
- [x] **CHỐT CHẶN** trong `run()`: nếu `isOwnPackage(snapshot.packageName)` → `launchCapCut()` + `delay(2500)` + `continue`, không bao giờ bấm vào chính mình
- [x] Tăng versionCode 17 / versionName 1.4.3
- [x] Build release: `BUILD SUCCESSFUL in 2m 37s`, 45 tasks; APK 11.701.643 bytes
- [x] apksigner PASS, cert SHA-256 `ccde3797…56a4` (giữ nguyên → cài đè được)
- [x] SHA-256 APK: `aea0d2e8d5f9eb9659bbbc319bb9d1f756278a978ebde498add953b9d795ec75`
- [x] Commit `0c4b552` + push `82e6b34..0c4b552`
- [x] Tag `v1.4.3` + GitHub Release có APK (asset `uploaded`, 11.701.643 bytes)
- [x] Viết `BUGFIX-1.4.3.md` trích nguyên văn log làm bằng chứng cho từng lỗi

## Bản 1.4.4 — SỬA LỖI TỪ LOG 1.4.3 (agent bấm vào banner quảng cáo CapCut)

Log 1.4.3 của người dùng cho thấy lỗi 1 đã chết (`Là CapCut: KHÔNG`) và agent
**đã vào được CapCut** (`pkg=com.lemon.lvoverseas [CapCut]`, 56 phần tử). Nhưng
nó bấm vào banner giới thiệu và không nhập được dự án.

- [x] **LỖI D** — `hit()` so khớp CHUỖI CON giữa các từ: `"dong"` khớp `"đóng vai chính"` → banner quảng cáo bị coi là nút "Đóng". Sửa: so khớp theo TỪ (`hasPhrase`), + ứng viên đóng bảng phải có hình dạng NÚT (≤ 4 từ, ≤ 30 ký tự)
- [x] **LỖI E** — chỉ tìm trong phần tử `clickable`; chữ "Tạo dự án mới" của CapCut không mang cờ đó (cờ nằm ở View cha) nên không bao giờ thấy. Sửa: tìm trong TẤT CẢ phần tử, ưu tiên clickable, `ACT_TAP` tự fallback sang chạm toạ độ
- [x] **LỖI F** — thêm `screenKind()` nhận diện màn hình (nhà CapCut / chọn media / trình dựng / cài đặt), ghi vào dòng suy nghĩ + báo cáo chẩn đoán
- [x] **LỖI G** — màn hình chọn media: bấm "Thêm" trước, nếu không có tác dụng thì `tried` đẩy sang chọn ô video lớn nhất, rồi quay lại "Thêm" → vào được dự án
- [x] **LỖI H** — `AiCore.sendWithFallback` chỉ đổi model Gemini khi 400/404, KHÔNG đổi khi 503 → mọi bước rơi xuống bộ não cục bộ. Sửa: 429/500/502/503/504 cũng đổi model; thêm `gemini-3-flash`, `gemini-3.5-pro` vào chuỗi dự phòng
- [x] Tăng versionCode 18 / versionName 1.4.4
- [x] Build release: `BUILD SUCCESSFUL in 2m 57s`, 45 tasks
- [x] apksigner PASS, cert `ccde3797…56a4` (cài đè được)
- [x] SHA-256 APK `7cf273ad1ff45e37a5d9ad2f91e25136b6870e4d0e24ed2d41f58582c7d17877`
- [x] Xác minh dex có `chọn media`, `Màn hình nhận ra`, `Đang ở thư viện`, `gemini-3-flash`

## Bản 1.4.5 — SỬA TREO MẠNG (agent đứng im sau "Bước 1")

Log 1.4.4: `Màn hình nhận ra: nhà CapCut (có nút Dự án mới)` báo NHẦM khi đang ở
app mình; và nhật ký DỪNG ngay sau `Bước 1 · nhìn màn hình` — treo mạng.

- [x] **LỖI I (treo mạng)** — `readTimeout = 90s` × 6 model dự phòng × 3 lần thử = tới **27 phút** chờ một bước. Sửa: `connectTimeout 8s`, `readTimeout 22s`, `NET_BUDGET_MS = 25s` cho toàn bộ mạng của một bước (`withTimeoutOrNull` + `remaining(deadline)`)
- [x] **LỖI J (đường tắt)** — thêm `LocalBrain.fastPath()`: nút "Tạo dự án mới" / "Thêm" / "Xuất" / "Đóng bảng phụ" thì bấm NGAY, không gọi model. Model chỉ dùng khi màn hình mơ hồ
- [x] **LỖI K (báo nhầm màn hình)** — `screenKind()` khớp cụm "du an moi" trong chính dòng nhật ký "mục tiêu: … tạo dự án mới". Sửa: chỉ xét nhãn ≤ 60 ký tự, loại nhãn chứa "muc tieu"/"bat dau tu hanh"/"tu kiem tra"/"nhat ky"; Diagnostics chỉ in khi ĐANG ở CapCut
- [x] Phát tín hiệu `Bước N · đang quyết định…`, `Đang hỏi model (lần x/3, còn Ns)…` để không còn màn hình đứng im
- [x] Tăng versionCode 19 / versionName 1.4.5
- [x] Build release: `BUILD SUCCESSFUL in 1m 18s`
- [x] apksigner PASS, cert `ccde3797…56a4` (cài đè được)
- [x] SHA-256 APK `bf0ac2af5de25bb7796f359de4f801738a84ecb931a264d5edad9366252f06a9`
- [x] Xác minh dex có `đang quyết định`, `Đang hỏi model`, `Hết ngân sách chờ model`, `Bấm ngay theo màn hình`

## Bản 2.0.0 — "NANG DIRECTOR": app tự dựng video như AI trong video TikTok

Người dùng gửi video TikTok (AI học style từ video mẫu rồi tự dựng: nhạc nền, chữ overlay,
cắt nhịp nhanh) và báo **app không hoạt động**: AI không tương tác được vào điện thoại,
"làm video nó cứ bị lỗi".

Truy tận gốc (đọc code, không đoán):

- **LỖI L** — `RenderPipeline` phụ thuộc **plugin ffmpeg bên ngoài** cho mọi thứ thực sự tạo ra
  "video đẹp": đổi tốc độ, chuẩn hoá kích thước, chuyển cảnh, nhạc nền có âm lượng, burn phụ đề.
  Không cài plugin ⇒ clip khác kích thước là `throw VideoEngineException("… Cài plugin ffmpeg …")`.
  Đây chính là "làm video nó cứ bị lỗi". **Sửa: viết bộ dựng hình native bằng MediaCodec + GLES.**
- **LỖI M** — Toàn bộ "AI tự edit" chỉ có một đường: bấm mù vào CapCut qua Accessibility tree.
  CapCut vẽ timeline/canvas bằng custom view, gần như **không có node** ⇒ agent bấm toạ độ mò,
  không bao giờ dựng được gì. **Sửa: thêm đường dựng native (Director) không cần CapCut.**
- **LỖI N** — Không có khái niệm **học style từ video mẫu** (đúng thứ video TikTok trình diễn).
- **LỖI O** — Agent không có ảnh chụp màn hình có đánh số cho model ⇒ model mù, chỉ đọc text.

### A. Engine dựng hình native — bỏ hẳn phụ thuộc ffmpeg
- [x] `editor/VideoCompositor.kt`: EGL + GLES2, `MediaCodec` decode → texture → Canvas/quad (scale-cover,
      xoay theo `KEY_ROTATION`) → `MediaCodec` encode H.264 (`COLOR_FormatSurface`) → `MediaMuxer`
- [x] Overlay chữ vẽ bằng `android.graphics.Canvas` lên Bitmap → texture, alpha theo animation (fade/pop)
- [x] `editor/AudioMixer.kt`: decode PCM từng clip + nhạc nền (loop) → trộn theo âm lượng/tốc độ → encode AAC
- [x] Ghép video-only + AAC bằng `NativeVideoEngine.muxAudio` (đường đã kiểm chứng)
- [x] `RenderPipeline` dùng compositor làm đường MẶC ĐỊNH; lỗi ⇒ fallback engine cũ, không làm chết render

### B. Học style từ video mẫu (đúng như video TikTok)
- [x] `style/StyleProfile.kt`: nhịp cắt, hook 3s, phụ đề, overlay, nhạc, màu, chuyển cảnh; lưu/đọc JSON, gộp nhiều mẫu
- [x] `style/StyleLearner.kt`: cắt thật bằng **frame-diff** (MediaMetadataRetriever) + phân tích ảnh bằng model vision
- [x] Fallback offline: suy ra nhịp cắt/hook/overlay từ số đo, không cần mạng

### C. Director — footage + style + yêu cầu ⇒ EditPlan
- [x] `editor/Director.kt`: gọi model (JSON schema) hoặc dựng offline từ StyleProfile
- [x] `EditPlan.overlays[]` + `toJson`/`fromJson`

### D. Sửa tương tác điện thoại (Set-of-Mark)
- [x] `UiSnapshot.toPrompt()` có toạ độ chuẩn hoá + lưới toạ độ cho vùng canvas
- [x] `AutonomousAgent`: chụp màn hình có **đánh số ô** (Set-of-Mark) khi cây node < 4 phần tử
- [x] Kiểm tra node còn sống trước khi bấm, fallback toạ độ
- [x] Báo rõ "CapCut chưa cài" thay vì lặp vô hạn

### E. UI + phát hành
- [x] `ui/screens/DirectorScreen.kt` + tab "DIRECTOR" + ViewModel
- [x] Test: StyleProfile JSON, Director offline, EditPlan overlay
- [x] versionCode 20 / versionName 2.0.0, build APK, verify dex, `BUGFIX-2.0.0.md`, commit + push

# BUGFIX 2.0.0 — NANG DIRECTOR

> Bản này không phải bản "sửa lỗi nhỏ". Nó thay đổi **cách app dựng video**.
> Từ 2.0.0, NANG tự dựng video ngay trong app, không cần CapCut, không cần ffmpeg,
> không cần mạng. Tab CapCut trở thành đường dự phòng.

---

## 1. Người dùng nói gì

> "Nhìn video với con AI đang edit này và làm app Nang AI Edit của tôi cũng như vậy,
> chỉnh sửa giờ app đang không hoạt động, AI không tương tác được vào điện thoại để
> chỉnh sửa làm video nó cứ bị lỗi, tìm mọi cách để khắc phục."

Ba vấn đề tách biệt trong một câu:

1. **App không dựng được video** — báo lỗi, không ra file.
2. **AI không "tương tác" được vào điện thoại** — agent bấm mà không có tác dụng.
3. **Không giống video mẫu** — không có khái niệm học phong cách.

---

## 2. Bốn nguyên nhân gốc

### LỖI L — Bộ dựng phụ thuộc vào thứ người dùng không có

`RenderPipeline` (1.4.x) gọi `ffmpeg` bên ngoài cho **mọi** việc khó: đổi tốc độ, chuẩn
hoá kích thước, chuyển cảnh, chỉnh âm lượng nhạc, ghi phụ đề vào hình. Máy không cài
plugin ffmpeg thì:

* clip khác kích thước → `VideoEngineException("… Cài plugin ffmpeg …")`
* đổi tốc độ → lỗi
* có nhạc nền → lỗi
* phụ đề burn-in → lỗi

Nói cách khác: **đường dựng video mặc định là đường không chạy được trên máy thật.**
Người dùng thấy đúng như họ mô tả — "làm video nó cứ bị lỗi".

### LỖI M — "AI tự edit" chỉ là bấm mù trong CapCut

Đường duy nhất để AI "tự làm" là `CapCutAgent` / `AutonomousAgent`: đọc cây trợ năng
rồi `dispatchGesture`. Nhưng dòng thời gian, khung xem trước và trình soạn thảo của
CapCut là **custom view** — gần như không có node trợ năng nào. Agent nhận về cây rỗng,
model phải đoán toạ độ, bấm sai, màn hình không đổi, hết bước.

Thêm ba lỗi phụ trong cùng đường này:

* node đọc ở bước trước có thể đã bị thu hồi; `performAction` trả `false` **không kèm
  lỗi**, agent tưởng đã bấm;
* không mở được CapCut thì vòng lặp `continue` thử lại 30 lần rồi báo "hết bước" —
  người dùng không hiểu vì sao;
* ảnh gửi cho model là ảnh **trơn**, không có số hiệu, nên `{"id":7}` trong prompt
  không trỏ được vào đâu trên ảnh.

### LỖI N — Không có khái niệm "học phong cách"

Video TikTok mà người dùng gửi cho thấy AI **xem video mẫu rồi bắt chước**: nhịp cắt,
cỡ chữ, vị trí hook, mật độ caption. App 1.4.x không có bất kỳ khái niệm nào như vậy —
mỗi lần dựng đều bắt đầu từ số 0 và chỉ có một kiểu duy nhất.

### LỖI O — Ảnh chụp màn hình không có "Set-of-Mark"

Prompt liệt kê phần tử `#1 … #N` theo thứ tự cây view, còn ảnh gửi kèm là ảnh thật
không đánh dấu. Hai nguồn thông tin rời rạc ⇒ model không thể ánh xạ số hiệu sang điểm
ảnh.

---

## 3. Cách chữa

### 3.1 Bộ dựng native trên GPU (`editor/VideoCompositor.kt`)

Đường ống hoàn toàn trong app, dùng MediaCodec + OpenGL ES 2.0:

```
MediaCodec decode → SurfaceTexture (GL_TEXTURE_EXTERNAL_OES)
                  → shader GLES2: scale-cover + xoay
                  → overlay chữ (Canvas → Bitmap → texture 2D)
                  → MediaCodec H.264 (COLOR_FormatSurface)
                  → MediaMuxer
```

Những gì nó làm được mà 1.4.x phải nhờ ffmpeg:

| Việc | 1.4.x | 2.0.0 |
|---|---|---|
| Clip khác kích thước | ✗ cần ffmpeg | ✓ scale-cover trong shader |
| Đổi tốc độ (0.25×–4×) | ✗ cần ffmpeg | ✓ PTS qua `eglPresentationTimeANDROID` |
| Xoay clip quay dọc/ngang | ✗ | ✓ ma trận xoay trong shader |
| Chữ / hook / caption | ✗ | ✓ texture 2D, có fade / pop / slide-up |
| Nhạc nền + âm lượng | ✗ cần ffmpeg | ✓ `AudioMixer` |
| Phụ đề burn-in | ✗ cần ffmpeg | ✓ overlay của compositor |

Điểm quan trọng: **PTS được tính lại theo tốc độ**, nên video tua nhanh không bị mất
tiếng và không bị giật. Mỗi khung hình chờ `CountDownLatch` từ `onFrameAvailable`
(timeout 4 s) thay vì `sleep` — nếu clip hỏng thì bỏ qua chứ không treo cả app.

### 3.2 Trộn âm thanh (`editor/AudioMixer.kt`)

MediaCodec giải mã PCM → cộng dồn vào buffer Float stereo 44.1 kHz → MediaCodec mã hoá
AAC-LC 128 kbps → `NativeVideoEngine.muxAudio`. Có nội suy tuyến tính khi đổi tốc độ,
lặp (loop) khi nhạc ngắn hơn video, và giới hạn âm lượng từng track. Nếu trộn hỏng thì
pipeline vẫn trả video không tiếng thay vì ném lỗi.

### 3.3 Học phong cách (`style/StyleProfile.kt`, `style/StyleLearner.kt`)

Hai lớp, lớp đầu **luôn chạy được kể cả offline**:

1. **Đo nhịp cắt bằng so sánh khung hình.** `MediaMetadataRetriever` lấy khung mỗi
   200 ms, thu về 64×64 luma, tính trung bình hiệu số tuyệt đối giữa hai khung liên
   tiếp. Ngưỡng cắt = `max(mean + 2σ, mean × 1.8, 6)`. Từ danh sách điểm cắt suy ra
   nhịp trung bình, độ dao động, độ dài hook, fps, tỉ lệ khung.
2. **Đọc bố cục bằng model nhìn ảnh** (nếu có provider vision). Ghép 4 khung thành
   montage 360×640, gửi kèm prompt xin JSON `{cut_rhythm_sec, overlay_font_size,
   overlay_animation, hook_style, …}`. Kết quả được **trộn có trọng số** với số đo
   thực (vision nặng 1.5) — model không thể ghi đè một phép đo bằng một lời đoán.

`StyleProfile` lưu xuống `filesDir/style_profile.json`, mọi giá trị đều bị kẹp trong
khoảng hợp lý (nhịp 0.4–12 s, chữ 20–140 px, âm lượng 0–1) để model trả số vô lý
không làm hỏng lần dựng sau.

### 3.4 Director (`editor/Director.kt`)

Biến "footage + phong cách + một câu tiếng Việt" thành `EditPlan`.

* Có AI: gửi model mô tả phong cách + danh sách media thật, nhận JSON.
* Không AI / mất mạng / hết hạn mức: **tự tính** kế hoạch từ số đo — chia footage
  thành cảnh dài đúng bằng nhịp cắt đã học, tổng ≤ 60 s, thêm hook ở 3 giây đầu và
  caption rải đều theo `overlayDensity`.
* `harmonize()` loại bỏ mọi URI model bịa ra và khôi phục overlay/nhạc từ kế hoạch
  offline — model không thể làm mất footage của người dùng.

### 3.5 Set-of-Mark cho điện thoại (`agent/MarkOverlay.kt`)

Khi cây node nghèo (< 4 phần tử — đúng lúc CapCut đang ở dòng thời gian), ảnh gửi cho
model được vẽ thêm:

* khung xanh quanh từng phần tử + **huy hiệu số hiệu `#id`** (khớp đúng số trong prompt);
* khung xám gạch chéo cho phần tử bị tắt;
* **lưới toạ độ có nhãn bằng toạ độ thật của máy**, để `tap_xy` dùng được ngay.

Prompt cũng được thêm một khối giải thích cách đọc ảnh đó.

### 3.6 Ba lỗi phụ của agent

* `nodeAlive()` — `refresh()` + `isVisibleToUser` + so khung trước khi bấm; node chết
  thì bấm thẳng theo toạ độ đã đọc, và log ghi rõ "node đã cũ".
* `launchCapCutTracked()` — đếm số lần thất bại; 2 lần liền không mở được thì kết thúc
  với thông báo *"Không tìm thấy CapCut trên máy này… hãy dùng tab DIRECTOR"* thay vì
  quay 30 vòng rồi báo "hết bước".
* `StyleProfile.fromJson` bóc JSON khỏi ```json … ``` trước khi parse (trước đây ném
  `JSONException` chỉ vì model nói thêm một câu).

---

## 4. Tab DIRECTOR

Màn hình mới, 5 bước đúng thứ tự người dùng nghĩ:

1. **FOOTAGE** — video gốc, cộng nút chọn nhạc nền.
2. **VIDEO MẪU** — chọn 1–3 video muốn giống.
3. **PHONG CÁCH ĐÃ HỌC** — hiện rõ nhịp cắt, hook, cỡ chữ, animation; xoá được.
4. **BẠN MUỐN GÌ** — một câu tiếng Việt.
5. **DỰNG BẰNG NANG** — một nút, ra file mp4.

Không bước nào mở CapCut. Nút "Chỉ lập kế hoạch" cho phép xem kế hoạch trước khi dựng.

---

## 5. Kiểm chứng

```
./gradlew testDebugUnitTest      → 19 tests, 0 failed
./gradlew assembleDebug          → BUILD SUCCESSFUL
APK: 17.091.837 bytes
versionCode 20 · versionName 2.0.0 · minSdk 26 · targetSdk 35
```

Test mới:

* `StyleProfileTest` — round-trip JSON đủ 20 trường; bóc JSON khỏi văn bản có ```json;
  kẹp giá trị vô lý; `merge()` trộn đúng trọng số và cộng dồn `samples`; `describe()`
  không rỗng.
* `DirectorTest` — `offlinePlan` chia cảnh theo nhịp đã học; **không bịa URI**; tổng
  ≤ 60 s; luôn có hook; `overlayDensity = 0` chỉ còn hook; nhạc nền được giữ.
* `EditPlanTest` — parse `overlays[]`, kẹp `font_size` về 200, `start` không âm,
  `end ≥ start + 200`, và round-trip giữ `box_color`.

---

## 6. Nâng cấp

APK ký bằng cùng keystore (`nang-release.jks`, SHA-256 `ccde3797…56a4`) nên cài đè
lên bản 1.4.5 được, không mất dữ liệu. Lần đầu mở tab DIRECTOR nên bấm **Học phong
cách** với 1–3 video mẫu — đó là bước làm cho video ra giống video bạn thích.

Nếu vẫn muốn dùng CapCut: tab CapCut vẫn còn, giờ có ảnh đánh số ô nên agent bấm đúng
hơn nhiều. Nhưng đường đó vẫn phụ thuộc giao diện CapCut; đường Director thì không.

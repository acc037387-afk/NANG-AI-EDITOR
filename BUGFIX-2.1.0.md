# NANG AI EDITOR 2.1.0 — Dạy AI biết các nút CapCut & học chỉnh sửa

**Phiên bản:** 2.1.0 (versionCode 21)
**Nhánh:** `feat/complete-app`
**Ngày:** 11/12/2025

---

## 1. Lỗi người dùng báo

> "Ở phần chạy trong CapCut nó vào được chỉnh sửa rồi nhưng lại không biết làm gì tiếp, cứ bị mắc kẹt ở phần phụ đề, mấy cái khác không thấy nó bấm. Phải tạo cho nó học các nút, học chỉnh sửa trên CapCut."

Mô tả chính xác của hiện tượng:

- App mở được CapCut, vào được màn hình chỉnh sửa.
- Bấm được nút **"Phụ đề"** — panel phụ đề mở ra.
- **Rồi đứng hình.** Không bấm "Tự động tạo phụ đề", không chọn ngôn ngữ, không bấm "Tạo", không chờ nhận dạng giọng nói, không bấm "Xong".
- Các mục khác (xuất video, nhạc, cắt, tỉ lệ, hiệu ứng) **không được bấm tới**.

## 2. Nguyên nhân gốc (đã tìm ra trong mã nguồn)

`CapCutAgent.runPlan` xử lý **mỗi bước kịch bản bằng đúng MỘT lần bấm**:

```kotlin
// Bản 2.0.0 — sai
clickVerified(candidatesFor(step, raw))
delay(300)
// → chuyển ngay sang bước tiếp theo
```

Với bước "phụ đề", nó bấm "Phụ đề" để **mở panel**, rồi coi như bước đó đã xong và
nhảy sang bước xuất video. Toàn bộ quy trình thật sự phía sau — vốn là 5 thao tác
liên tiếp và **một khoảng chờ 20–90 giây** cho nhận dạng giọng nói — **không hề được thực hiện**.

Đó chính là cảm giác "vào được rồi nhưng không biết làm gì tiếp".

Ngoài ra còn 3 lỗi phụ:

1. **Không có từ điển nút.** Agent so khớp chuỗi thô, nên khi CapCut đổi nhãn
   ("Phụ đề" ↔ "Captions" ↔ "PHỤ ĐỀ" ↔ "Phu de") là agent "không thấy nút".
2. **Nhầm mục đích nút.** "Tự động tạo phụ đề" bị từ khoá "tạo" kéo về nhóm
   GENERATE, khiến agent bấm nút "Tạo" ở màn hình khác.
3. **Không có khái niệm chờ.** CapCut xử lý nặng (nhận dạng giọng nói, xuất video)
   mất hàng chục giây; agent cũ bỏ cuộc sau vài trăm mili-giây.

## 3. Cách khắc phục — 3 tầng "học"

### Tầng 1 — Bộ não biết nút (`capcut/CapCutKnowledge.kt`)

Mỗi nút CapCut được gán một **MỤC ĐÍCH** thay vì một chuỗi chữ cứng:

| Mục đích | Nghĩa | Ví dụ nhãn nhận ra |
|---|---|---|
| `AUTO_CAPTIONS` | Tự động tạo phụ đề | "Tự động tạo phụ đề", "Auto captions", "Nhận dạng giọng nói" |
| `OPEN_CAPTIONS` | Mở bảng phụ đề | "Phụ đề", "Captions", "Subtitle" |
| `LANGUAGE` | Chọn ngôn ngữ | "Tiếng Việt", "Vietnamese", "Language" |
| `GENERATE` | Bắt đầu tạo | "Tạo", "Start", "Bắt đầu" |
| `CONFIRM` | Xác nhận / Xong | "Xong", "Done", "Hoàn tất", "✓" |
| `EXPORT` | Xuất video | "Xuất", "Export", "Xuất video" |
| `AUDIO` | Âm thanh / Nhạc | "Âm thanh", "Nhạc", "Music" |
| `TRIM` | Cắt / Chia | "Cắt", "Chia", "Split" |
| `RATIO` | Tỉ lệ khung hình | "Tỉ lệ khung hình", "9:16", "Aspect ratio" |
| `EFFECTS` | Hiệu ứng / Bộ lọc | "Hiệu ứng", "Bộ lọc", "Filters" |

…tổng cộng **17 mục đích**, phủ toàn bộ thanh công cụ CapCut, cả tiếng Việt lẫn tiếng Anh.

**Chuẩn hoá nhãn** (`capcutNorm`): bỏ dấu tiếng Việt bằng Unicode NFD + `\p{Mn}`,
`đ → d`, bỏ ký tự lạ, gộp khoảng trắng, chữ thường. Nhờ vậy:

```
"Phụ đề"  →  "phu de"
"PHỤ ĐỀ"  →  "phu de"
"Phu de"  →  "phu de"
"Captions"→  "captions"
```

**Chấm điểm theo từ khoá dài nhất** (`Purpose.of`): nhãn "Tự động tạo phụ đề"
khớp `"tu dong tao phu de"` (20 ký tự) nên thắng `"tao"` (3 ký tự) ⇒ ra
`AUTO_CAPTIONS`, **không còn nhầm sang GENERATE**. Từ khoá ≤ 4 ký tự bắt buộc
khớp nguyên từ (regex `(^| )kw( |$)`) để "ok" không khớp trong "tokyo".

### Tầng 2 — Kỹ năng nhiều bước (`capcut/CapCutSkill.kt`)

Thay vì "một bước = một cú bấm", mỗi kỹ năng là **quy trình đúng như người dùng làm tay**,
có điều kiện chờ thật:

```kotlin
data class SkillStep(
    val purpose: Purpose,
    val labels: List<String>,
    val optional: Boolean,          // trượt không tính là hỏng
    val waitForLabels: List<String>,// chờ màn hình chuyển trạng thái
    val longWaitMs: Long,           // chờ xử lý nặng (nhận dạng / xuất)
    val minWaitMs: Long,            // không bấm sớm hơn ngần này
    val scrollToFind: Boolean,      // cuộn thanh công cụ tìm nút
    val timeoutMs: Long,
    val settleMs: Long
)
```

**Kỹ năng `auto_captions` — sửa đúng lỗi "kẹt ở phụ đề", 5 bước:**

| # | Bước | Bắt buộc | Chờ |
|---|---|---|---|
| 1 | Mở bảng **Phụ đề** | ✅ | chờ panel hiện "Tự động tạo phụ đề" (14 s) |
| 2 | Bấm **"Tự động tạo phụ đề"** | ✅ | chờ hộp thoại hiện "Tạo"/"Ngôn ngữ" (12 s) |
| 3 | Chọn **ngôn ngữ** (nếu CapCut hỏi) | ⬜ | 4 s |
| 4 | Bấm **"Tạo"** để bắt đầu nhận dạng | ✅ | 8 s |
| 5 | **Chờ nhận dạng giọng nói** rồi bấm **"Xong"** | ⬜ | **tối đa 120 s**, không bấm trước 6 s |

Bước 5 chính là chỗ agent cũ "đứng hình": nó báo tiến trình
`"CapCut đang xử lý: 45% — vẫn chờ…"` và kiên nhẫn tới 2 phút.

**Các kỹ năng khác:**

- `export` — mở xuất → bấm "Xuất video" → chờ xuất xong **tối đa 180 s**.
- `add_music` — Âm thanh → Nhạc → xác nhận chèn.
- `trim` — Cắt → Chia.
- `ratio` — Tỉ lệ khung hình → chọn 9:16 / 16:9 / 1:1.
- `effects` — Hiệu ứng → Áp dụng.

`CapCutSkills.forStep(raw)` tự ánh xạ câu kịch bản ("Tạo phụ đề tự động",
"Xuất video 1080p", "Thêm nhạc nền", "Cắt đoạn đầu"…) sang kỹ năng tương ứng —
có dấu hay không dấu đều được.

### Tầng 3 — Chế độ HỌC NÚT (người dùng dạy app)

Đây là phần trả lời trực tiếp yêu cầu *"phải tạo cho nó học các nút"*.

Bật công tắc **"Chế độ học"** trong màn hình CapCut của app, rồi **tự tay bấm** các nút
trong CapCut như bạn vẫn làm. App sẽ:

1. Bắt sự kiện `TYPE_VIEW_CLICKED` của AccessibilityService (chỉ khi là gói CapCut).
2. Ghi lại: **màn hình nào** (`screenKey` — dấu vân tay của tập nhãn đang hiển thị),
   **nhãn nút**, **vai trò**, **toạ độ tương đối** (0..1), **mục đích** suy ra.
3. Sau 1,2 giây, đọc màn hình mới và ghi **đích đến** (`nextScreenKey`) ⇒ app biết
   "bấm nút này thì sang màn hình kia".
4. Lưu bền vững vào `capcut_knowledge.json` trong bộ nhớ app.

Mỗi nút có điểm tin cậy `hits*3 - misses`: bấm ăn nhiều lần thì được ưu tiên,
bấm trượt thì bị đẩy xuống. Kho nút được **giới hạn 600 mục**, tự cắt mục yếu nhất.

Khi agent chạy, `labelsFor(purpose, visible)` trả về theo thứ tự ưu tiên:

1. Nút **đã học thành công** đúng mục đích **và đang hiện trên màn hình** (xếp theo điểm).
2. Nhãn khớp **từ điển** trong số nhãn đang hiện.
3. Khớp mờ với nút đã học.

Nhờ vậy: bạn dạy một lần, các lần sau app tự đi đúng đường đó — kể cả khi CapCut
đổi vị trí nút, vì `labelsFor` chỉ trả về nhãn **thực sự đang hiển thị**.

## 4. Giao diện mới

Trong màn hình **CapCut** của app có thêm 2 thẻ:

**Thẻ "HỌC NÚT CAPCUT"**
- Công tắc bật/tắt **Chế độ học**.
- Dòng **"Đã học: N nút"**.
- Danh sách các lần bấm đã ghi (nhãn → màn hình đích).
- Nút **Làm mới**, **Sao chép kho** (JSON để chia sẻ/backup), **Xoá kho**.

**Thẻ "CHẠY KỸ NĂNG TRỰC TIẾP"**
- **Chạy phụ đề** — chạy ngay kỹ năng `auto_captions` (5 bước, chờ 120 s).
- **Xuất video** — chờ tới 180 s.
- **Thêm nhạc**, **Cắt**, **Tỉ lệ**, **Hiệu ứng**.
- Ghi chú giải thích vì sao phải chờ lâu ở bước nhận dạng giọng nói.

## 5. Kiểm chứng

- **47 unit test — tất cả xanh** (`testDebugUnitTest` BUILD SUCCESSFUL).
  - `CapCutKnowledgeTest` (16 test): nhận diện phụ đề có dấu / không dấu / in hoa;
    `AUTO_CAPTIONS` thắng `GENERATE`; đủ 17 mục đích; `labelsFor` chỉ trả nút đang hiện;
    nút đã học xếp trên từ điển; lưu/đọc lại từ đĩa; cộng điểm hits; trừ điểm misses;
    `linkNext`; `clear`; export/import JSON; `screenKey` không phụ thuộc thứ tự & chữ hoa;
    `screenKey` đổi khi có nút mới; chuẩn hoá nhãn.
  - `CapCutSkillTest` (12 test): `auto_captions` đúng 5 bước / 3 bắt buộc;
    có đúng 1 bước chờ lâu ≥ 120 s với `minWaitMs ≥ 6 s`; bước 1 chờ panel mở;
    bước 2 là `AUTO_CAPTIONS` chứ không phải `GENERATE`; `forStep` ánh xạ đúng
    cả 6 kỹ năng với tiếng Việt có dấu và không dấu; `forStep` trả `null` khi lạc đề;
    `byId`; id duy nhất; xuất video chờ ≥ 180 s; mọi bước có nhãn để bấm;
    `hintLabels` đủ cho 16/17 mục đích.
- **`assembleDebug` BUILD SUCCESSFUL** — APK 17 MB.
- **Dex đã chứa** `CapCutKnowledge`, `CapCutKnowledgeKt`, `CapCutSkill`, `CapCutSkills`,
  `SkillStep`, `KnownButton`, `Purpose`, `Purpose$Companion`.
- **Chữ ký:** `CN=NANG AI EDITOR, O=NANG, C=VN`, SHA-256
  `ccde37972946a698471149186be6e20fafa63a23fb10339189d11921324456a4`
  — **giống hệt bản 2.0.0**, nên cài đè trực tiếp, không cần gỡ app cũ.
- **`versionCode 21`, `versionName 2.1.0`**.

## 6. Cách dùng để hết kẹt ở phụ đề

1. Cài APK 2.1.0 (cài đè, giữ nguyên dữ liệu).
2. Mở app → bật **Trợ năng** cho NANG AI EDITOR (nếu chưa).
3. Mở CapCut, vào một dự án có video.
4. Quay lại app → màn hình **CapCut** → bấm **"Chạy phụ đề"**.
5. App sẽ: mở Phụ đề → bấm "Tự động tạo phụ đề" → chọn ngôn ngữ → bấm "Tạo"
   → **chờ tới 2 phút** (có hiện % tiến trình) → bấm "Xong".
6. Nếu CapCut của bạn có giao diện lạ (bản mới, ngôn ngữ khác), hãy bật
   **"Chế độ học"**, tự tay làm mẫu một lần, rồi tắt đi và bấm **"Chạy phụ đề"** lại.
   Lần này app đi đúng đường bạn vừa dạy.

> **Lưu ý:** trong lúc chờ nhận dạng giọng nói, đừng chạm vào màn hình —
> CapCut cần thời gian xử lý. App sẽ tự bấm "Xong" khi xong.

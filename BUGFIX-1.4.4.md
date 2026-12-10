# NANG AI EDITOR 1.4.4 — sửa lỗi từ nhật ký thật của bản 1.4.3

## Nhật ký 1.4.3 đã chứng minh 3 điều

Người dùng dán nguyên văn báo cáo "TỰ KIỂM TRA" + nhật ký tự hành của bản 1.4.3
(OPPO CPH2577, Android 15). Ba dòng quan trọng nhất:

```
Package: vn.nang.aieditor
Là CapCut: KHÔNG
```

→ **Lỗi 1 của bản 1.4.2 đã chết.** App của chính mình không còn bị coi là CapCut.

```
Chưa ở CapCut (đang thấy: vn.nang.aieditor) — mở CapCut…
Đã gửi lệnh mở CapCut — chờ 2.5s
Bước 1 · nhìn màn hình: 56 phần tử, 3 cửa sổ, pkg=com.lemon.lvoverseas [CapCut]
```

→ **Agent đã vào được CapCut thật.** 56 phần tử đọc được, 3 cửa sổ. Đây là lần
đầu tiên trong toàn bộ quá trình phát triển app chạm được tới giao diện CapCut.

```
🧠 [cục bộ] Có bảng phụ đang chặn ("Bạn, thú cưng và nhiều nhân vật khác đóng
   vai chính trong video") — đóng nó để đi tiếp.
▶ bấm #44
   → đã bấm #44 "Bạn, thú cưng và nhiều nhân vật khác đóng vai chính trong video"
   ✓ Cửa sổ đã thay đổi
```

**Đây là lỗi.** Câu đó là một banner giới thiệu của CapCut, không phải hộp thoại
chặn. App tưởng đó là nút "Đóng" và bấm vào nó. Đó là lý do người dùng nói
"chạy nó cứ ấn đi đâu" và "không nhập được dự án".

---

## 5 lỗi gốc và cách sửa

### LỖI D — so khớp chuỗi con giữa các từ (lỗi nặng nhất)

`LocalBrain.hit()` cũ dùng `label.contains(keyword)`. Với tiếng Việt không dấu,
đây là thảm hoạ: `"dong"` (đóng) là chuỗi con của `"đóng vai chính"`, `"cat"`
(cắt) là chuỗi con của `"cát"`, `"huy"` của `"huyện"`, `"loc"` của `"local"`.

**Sửa:** thay `contains` bằng `hasPhrase()` — so khớp theo **từ**. Nhãn được tách
thành danh sách từ, cụm khoá phải xuất hiện như một dãy từ **liền nhau và trùng
khít**, không được khớp giữa từ.

Thêm lớp bảo vệ thứ hai: ứng viên "đóng bảng" phải có **hình dạng nút** —
`looksLikeButton()` đòi nhãn ≤ 4 từ và ≤ 30 ký tự. Nút đóng thật luôn ngắn
("Để sau", "Bỏ qua", "Đóng", "Không phải bây giờ"). Banner quảng cáo thì dài.
Nhờ vậy câu "Bạn, thú cưng và nhiều nhân vật khác đóng vai chính trong video"
không thể lọt vào nhóm đóng bảng nữa, dù nó có chứa từ "đóng".

### LỖI E — chỉ tìm trong phần tử `clickable`

Code cũ lọc `elements.filter { it.clickable }` rồi mới tìm nhãn. Nhưng trong
CapCut, chữ **"Tạo dự án mới"** thường không mang cờ `clickable` — cờ đó nằm ở
`View` cha bao ngoài. Kết quả: nút quan trọng nhất của CapCut **không bao giờ**
xuất hiện trong danh sách ứng viên.

**Sửa:** tìm trong **tất cả** phần tử có diện tích, ưu tiên phần tử clickable
nhưng không loại phần tử không-clickable. `AutonomousAgent.execute()` với
`ACT_TAP` đã có sẵn 3 lớp: thử `clickNodeVerified(node)` (tự leo lên tổ tiên),
nếu thất bại thì `tapAt(cx, cy)` — chạm đúng toạ độ tâm. Nên phần tử không
clickable vẫn bấm được.

### LỖI F — không biết mình đang ở màn hình nào

**Sửa:** thêm `LocalBrain.screenKind(snapshot)` nhận diện 4 màn hình:
`nhà CapCut (có nút Dự án mới)`, `chọn media (thư viện)`,
`trình dựng phim (có nút Xuất)`, `cài đặt CapCut`. Kết quả được ghi vào đầu mỗi
dòng suy nghĩ (`[màn hình: …]`) và vào báo cáo chẩn đoán
(`Màn hình nhận ra: …`). Lần sau đọc nhật ký là biết ngay nó kẹt ở đâu.

### LỖI G — màn hình chọn media: bấm "Thêm" khi chưa chọn gì

Đây chính là "không nhập được dự án". CapCut mở thư viện, nhưng nút "Thêm" chỉ
có tác dụng **sau khi** đã chọn ít nhất một video.

**Sửa:** trên màn hình `chọn media`, thứ tự được sắp lại và tự giải quyết nhờ
tập `tried`:

1. Bấm "Thêm" (chưa chọn gì) → không có gì xảy ra, màn hình không đổi
2. "Thêm" đã nằm trong `tried` → chuyển sang chọn ô video lớn nhất
3. Màn hình đổi → `tried` được xoá → bấm "Thêm" → **video vào được dự án**

Đồng thời loại `G_NEW_PROJECT` khỏi danh sách tìm khi đã qua màn hình nhà
CapCut, vì chữ "dự án" xuất hiện lung tung ở thư viện và trình dựng.

### LỖI H — Gemini 503 không đổi model

`AiCore.sendWithFallback()` chỉ chuyển sang model kế tiếp khi gặp `400`/`404`
(model bị khai tử). Nhưng log cho thấy `gemini-3.5-flash` trả **503
"This model is currently experiencing high demand"** ở **mọi** bước. Vì 503
không nằm trong danh sách được phép đổi model, toàn bộ agent rơi xuống bộ não
cục bộ — mà bộ não cục bộ thì đang mắc lỗi D và E ở trên.

**Sửa:** `429`, `500`, `502`, `503`, `504` cũng được phép đổi model. Chuỗi dự
phòng mở rộng thành `gemini-3.5-flash` → `gemini-3.5-flash-lite` →
`gemini-flash-latest` → `gemini-3-flash` → `gemini-3.8-flash` → `gemini-3.5-pro`.

---

## Tệp đã thay đổi

| Tệp | Thay đổi |
|---|---|
| `agent/LocalBrain.kt` | Viết lại toàn bộ bộ so khớp: `words()`, `hasPhrase()`, `matches()`, `looksLikeButton()`, `find()`; thêm `screenKind()`; xử lý riêng màn hình chọn media; bỏ biến `clickables` |
| `ai/AiCore.kt` | `sendWithFallback`: 429/500/502/503/504 cũng đổi model; mở rộng `GEMINI_MODEL_FALLBACKS` |
| `agent/Diagnostics.kt` | Thêm dòng `Màn hình nhận ra: …` vào nhóm 4 |
| `app/build.gradle.kts` | `versionCode 18`, `versionName "1.4.4"` |
| `todo.md` | Thêm mục "Bản 1.4.4" |

---

## Kiểm chứng máy

- `BUILD SUCCESSFUL in 2m 57s`, 45 actionable tasks: 45 executed
- `output-metadata.json`: `versionCode: 18`, `versionName: "1.4.4"`
- `apksigner verify --print-certs` → `ccde37972946a698471149186be6e20fafa63a23fb10339189d11921324456a4`
  (giữ nguyên như 1.3.0 → **cài đè được, không cần gỡ**)
- SHA-256 APK: `7cf273ad1ff45e37a5d9ad2f91e25136b6870e4d0e24ed2d41f58582c7d17877`
  (khác hẳn 1.4.3 `aea0d2e8…` → chắc chắn là bản mới)
- Dung lượng: 11.701.643 bytes
- Xác minh dex chứa các chuỗi mới: `chọn media` ✓, `Màn hình nhận ra` ✓,
  `Đang ở thư viện` ✓, `Mục tiêu nhắc tới` ✓, `gemini-3-flash` ✓
- Release `v1.4.4`: asset `uploaded`, HTTP 200, `content-length: 11701643`

---

## Cách kiểm tra trên máy

1. Cài đè `NANG-AI-EDITOR-1.4.4.apk` (không cần gỡ bản cũ).
2. Mở app → tab CapCut → **"Tự kiểm tra"**. Kiểm tra 2 dòng:
   - `Là CapCut:` phải là `KHÔNG` (đang ở app mình)
   - `Màn hình nhận ra:` phải xuất hiện
3. Bấm **"Để AI tự làm"**. Nhật ký mới phải có:
   - `pkg=com.lemon.lvoverseas [CapCut]`
   - `[màn hình: nhà CapCut (có nút Dự án mới)]` — nếu CapCut đang ở trang chủ
   - `Mục tiêu nhắc tới dự án mới — bấm "Tạo dự án mới"`
   - và **không còn** dòng nào bấm vào câu banner dài

---

## Điều tôi vẫn chưa biết

Tôi không có điện thoại thật với CapCut để tự bấm thử. Những gì tôi sửa được là
những gì **nhật ký của bạn chứng minh**. Còn lại vẫn là suy luận:

- Tôi **chưa biết** CapCut trên máy bạn có đặt nhãn đúng là "Tạo dự án mới"
  không, hay nó là một nút chỉ có icon `+` không có chữ. Nếu chỉ có icon thì
  bộ não cục bộ sẽ không nhận ra và phải nhờ model — mà model đang 503.
- Tôi **chưa biết** sau khi bấm "Tạo dự án mới", CapCut có hỏi quyền truy cập
  thư viện ảnh không. Nếu có, đó là một hộp thoại hệ thống và cần nhãn
  "Cho phép" — đã có trong `G_CONFIRM`.
- Tôi **chưa biết** bố cục màn hình thư viện media của CapCut bản bạn dùng.

Vì vậy: nếu vẫn kẹt, nhật ký mới sẽ có dòng `[màn hình: …]` cho tôi biết chính
xác nó đứng ở đâu. Đó là thứ tôi cần nhất — chứ không phải thêm suy đoán.

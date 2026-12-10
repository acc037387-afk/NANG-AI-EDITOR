# NANG AI EDITOR — bản 1.4.3

## Log của bạn đã chỉ ra đúng thủ phạm

Cảm ơn bạn đã gửi báo cáo chẩn đoán. Nó **không phải** vấn đề quyền trợ năng —
mọi thứ về quyền đều hoàn hảo:

```
Bật trong Cài đặt: CÓ
Dịch vụ đang chạy: CÓ
Đọc nội dung cửa sổ: CÓ
Điều khiển cử chỉ (chạm/vuốt): CÓ
Chạm thử: THÀNH CÔNG (onCompleted)
Chụp thử: THÀNH CÔNG (182489 bytes)
```

Máy bạn là **OPPO CPH2577, Android 15** — trợ năng chạy đúng, chạm được thật,
chụp được thật. Nghĩa là lỗi nằm **trong logic của tôi**, không phải ở máy bạn.

Và log chỉ ra chính xác 5 lỗi. Đây là từng lỗi.

---

## LỖI 1 — App của chính mình bị coi là CapCut (nặng nhất)

Trong báo cáo:

```
Package: vn.nang.aieditor
Là CapCut: CÓ          ← SAI
```

Tôi đã để `"vn.nang.aieditor"` nằm trong danh sách `ALLOWED_PACKAGES`. Nên hàm
`isCapCutPackage()` trả về `true` cho chính app NANG AI. Hệ quả dây chuyền:

1. Agent thấy "đang ở CapCut rồi" → **không mở CapCut**.
2. Agent đọc giao diện **của chính nó** và bấm vào đó.
3. Log cho thấy nó bấm tab `"AI"`, rồi bấm vào ô
   `"https://api.openai.com/v1/chat/completions"`.

Đúng như bạn nói: **"cứ ấn vào api không vào app capcut"**. Bạn nói đúng, và
đây là nguyên nhân.

**Sửa:** thêm hằng `OWN_PACKAGE`, hàm `isOwnPackage()`, và `isCapCutPackage()`
giờ **chặn app của mình trước mọi thứ khác**. Đã bỏ `vn.nang.aieditor` khỏi
danh sách CapCut.

---

## LỖI 2 — Nhãn "AI" bị hiểu là nút đóng quảng cáo

Log:

```
🧠 [cục bộ] Có bảng phụ đang chặn ("AI") — đóng nó để đi tiếp.
▶ bấm #6
```

Tại sao? Hàm so khớp nhãn có một nhánh "so khớp ngược": nếu nhãn là một phần
của từ khoá thì coi là khớp. Nhãn `"AI"` (2 ký tự) là một phần của chuỗi
`"khong phai bay gio"` — vì chuỗi đó chứa `"ai"` trong **"phAI"**.

Nên tab "AI" bị nhận nhầm là nút "Không phải bây giờ". Agent bấm nó liên tục.

**Sửa:** so khớp ngược chỉ được phép khi nhãn dài **≥ 5 ký tự**.

---

## LỖI 3 — Bấm trúng ô địa chỉ API

Log:

```
🧠 [cục bộ] Đây là lưới ảnh/video — chọn ô lớn nhất ("https://api.openai.com/v1/chat/completions").
```

Heuristic "ô lớn nhất trên màn hình là thumbnail video" đúng với thư viện ảnh,
nhưng sai hoàn toàn với ô nhập văn bản dài.

**Sửa:** thêm hàm `isJunk()` — loại bỏ khỏi **mọi** danh sách ứng viên:
- mọi phần tử `editable` (nhập được),
- mọi nhãn chứa `http://`, `https://`, `api.`, `api key`, `openai`, `gemini`,
  `anthropic`, `gpt-`, `chat/completions`, `base url`, `endpoint`, `token`,
  `bearer`, `sk-`, `model id`, `model name`.

Agent giờ không bao giờ chạm được vào ô cấu hình kỹ thuật nữa.

---

## LỖI 4 — Vào được CapCut rồi tự đá mình ra

Log:

```
Bước 3 · mở com.lemon.lvoverseas
   ✓ màn hình đã đổi
Bước 4 · nhìn màn hình: 6 phần tử, 1 cửa sổ, pkg=com.lemon.lvoverseas [CapCut]
🧠 [cục bộ] Không còn gì bấm được trên màn hình này — lùi lại một bước...
▶ quay lại
   ✓ màn hình đã đổi
Bước 5 · ... pkg=vn.nang.aieditor
```

Nó **vào được CapCut** (bước 4, package đúng là `com.lemon.lvoverseas`), nhưng
vì lúc đó CapCut chưa vẽ xong nút bấm, bộ não cục bộ chọn `back` — tức là tự
đá mình ra khỏi CapCut, quay về app của mình, rồi lặp lại từ đầu. Vòng lặp
không bao giờ thoát.

**Sửa:** khi đang ở trong CapCut thì **tuyệt đối không bấm back**. Thay vào đó
chạm vào vùng nội dung giữa màn hình (nơi CapCut đặt "Tạo dự án mới" / "Nhập
video"), hoặc chờ màn hình vẽ xong. `back` chỉ dùng khi đã ở ngoài CapCut.

---

## LỖI 5 — Gemini quá tải, agent bỏ cuộc ngay

Log:

```
• Gemini · model=gemini-3.5-flash · vision=CÓ
   lỗi gần nhất: Gemini HTTP 503: This model is currently experiencing high demand.
```

Và mọi bước đều ghi `(lý do: model không trả lời)`. Vì mỗi bước chỉ gọi model
**một lần**, gặp 503 là rơi thẳng xuống bộ não cục bộ — nên AI thông minh
không bao giờ được dùng tới.

**Sửa:** thêm `isTransient()` nhận diện 503 / 429 / 502 / 504 / `UNAVAILABLE` /
`high demand` / `overload` / `timeout` / `rate limit`, rồi **thử lại 3 lần**
với thời gian chờ tăng dần 1.2s → 2.4s → 3.6s. Log sẽ ghi rõ:
`Model tạm lỗi (…) — chờ 1200ms rồi thử lại`.

---

## Thêm một chốt chặn cứng trong vòng lặp

Ngoài 5 lỗi trên, tôi thêm một điều kiện vào vòng lặp chính: **nếu package
đang hiện là app của chính mình thì không được bấm gì cả** — chỉ mở CapCut và
chờ. Đây là hàng rào thứ hai, phòng khi có đường nào khác dẫn agent về lại
giao diện của mình.

```kotlin
if (CapCutAccessibilityService.isOwnPackage(snapshot.packageName)) {
    emit("Bước $i · đang ở app của chính mình — không bấm vào, mở CapCut…")
    launchCapCut()
    delay(2500)
    continue
}
```

---

## File đã sửa

| File | Thay đổi |
|---|---|
| `capcut/CapCutAccessibilityService.kt` | thêm `OWN_PACKAGE`, `isOwnPackage()`; `isCapCutPackage()` chặn app mình; bỏ `vn.nang.aieditor` khỏi `ALLOWED_PACKAGES`; thêm vài package CapCut khác |
| `agent/LocalBrain.kt` | viết lại: `isJunk()` lọc ô nhập/URL/API; `hit()` yêu cầu nhãn ≥ 5 ký tự khi so khớp ngược; trong CapCut không bấm back |
| `agent/AutonomousAgent.kt` | `decide()` thử lại 3 lần khi model tạm lỗi; thêm `isTransient()`; thêm chốt chặn own-package + chốt chặn "app khác" trong vòng lặp |
| `app/build.gradle.kts` | `versionCode = 17`, `versionName = "1.4.3"` |

---

## Cách thử

1. Cài bản 1.4.3 (cài đè được, cùng chữ ký).
2. Mở app → tab **CapCut**.
3. Bấm **Tự kiểm tra** → **Sao chép** → dán vào chat.

Lần này, dòng `Là CapCut:` phải là **KHÔNG** khi bạn đang ở app NANG AI. Nếu
nó vẫn ghi CÓ thì bản cài chưa được cập nhật.

4. Bấm **Để AI tự làm** và xem nhật ký. Những gì bạn nên thấy:
   - `Bước 1 · đang ở app của chính mình — không bấm vào, mở CapCut…`
   - `→ đã gửi lệnh mở CapCut, chờ 2.5s`
   - các bước sau có `pkg=com.lemon.lvoverseas [CapCut]`
   - **không còn** dòng nào bấm vào `https://api.openai.com/...`
   - **không còn** `▶ quay lại` khi đang trong CapCut

---

## Điều tôi vẫn chưa biết

Tôi không có điện thoại thật chạy CapCut, nên tôi không thể tự xác nhận agent
bấm đúng nút trên giao diện CapCut bản của bạn. Những gì tôi sửa được là
**loại bỏ 5 đường sai** đã được log chứng minh. Nếu sau bản này agent vẫn
không tiến, log mới sẽ cho biết nó kẹt ở màn hình CapCut nào — và lúc đó tôi
sẽ có dữ liệu thật để sửa tiếp, thay vì đoán.

Điểm quan trọng: bây giờ nó **bắt buộc phải ở trong CapCut** mới được bấm, nên
mọi dòng log tiếp theo sẽ nói về CapCut, không còn nói về app của tôi nữa.

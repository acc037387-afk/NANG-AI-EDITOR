# NANG AI EDITOR 1.2.6 — Sửa TRIỆT ĐỂ lỗi "đã cấp quyền mà không tự chỉnh sửa được"

Báo cáo của bạn: *"app không tự chỉnh sửa được mặc cho tôi đã cấp quyền điều khiển
trên màn hình điện thoại rồi"*.

Lần này tôi không sửa theo phỏng đoán. Tôi đọc lại toàn bộ chuỗi thao tác
(`CapCutAgent` → `CapCutAccessibilityService` → `accessibility_service_config.xml`)
và tìm ra **5 nguyên nhân gốc**, trong đó nguyên nhân #1 một mình đã đủ khiến
**mọi cú bấm đều vô hiệu**.

---

## Nguyên nhân gốc #1 (QUYẾT ĐỊNH): thiếu `canPerformGestures="true"`

`app/src/main/res/xml/accessibility_service_config.xml` trước đây **không khai báo**
`android:canPerformGestures`. Hệ quả:

* Android không cấp `CAPABILITY_CAN_PERFORM_GESTURES` cho dịch vụ.
* `dispatchGesture()` **trả về `false` ngay lập tức**, không có cú chạm nào được thực hiện.
* CapCut vẽ thanh công cụ bằng custom view, phần lớn node **không có cờ `isClickable`**
  → `performAction(ACTION_CLICK)` cũng trả `false`.
* Kết quả: app "chạy" kịch bản, ghi log, nhưng **không bấm được gì cả**. Đúng hiện
  tượng bạn mô tả: đã cấp quyền trợ năng mà app không tự chỉnh sửa.

**Sửa:** thêm `android:canPerformGestures="true"` (và đổi
`accessibilityEventTypes` sang `typeAllMask` để không bỏ sót sự kiện giao diện).

Đã kiểm chứng **trong APK đã biên dịch**, không chỉ trong source:

```
aapt2 dump xmltree --file res/xml/accessibility_service_config.xml app-debug.apk
  A: android:canPerformGestures(0x0101050d)=true
  A: android:accessibilityEventTypes(0x01010380)=0xffffffff
```

---

## Nguyên nhân gốc #2: `clickNode()` bỏ cuộc quá sớm

Bản cũ chỉ tìm tổ tiên `isClickable` trong **6 cấp**; nếu không thấy thì chạm cử chỉ
tại `bounds` của node — nhưng CapCut hay trả **bounds 0×0** cho node chữ, và code
`return false` luôn. Tức là cả hai đường đều chết.

**Sửa — 3 lớp, không bỏ cuộc:**

1. `ACTION_CLICK` trên node hoặc tổ tiên trong **12 cấp**.
2. `ACTION_ACCESSIBILITY_FOCUS` + `ACTION_CLICK` trực tiếp trên node.
3. Chạm bằng cử chỉ tại tâm node, hoặc **tâm tổ tiên gần nhất có kích thước > 4px**.

Thêm `tap(x,y)`, `swipeUp()`, `centerOf()`, `refreshRoot()` (node CapCut bị "stale"
liên tục nên phải `refresh()` trước khi thao tác).

---

## Nguyên nhân gốc #3: một bước trượt là dừng CẢ kịch bản

```kotlin
if (!result.ok) {
    emit(StepResult("Dừng kịch bản", ...))
    return results          // ← giết toàn bộ kịch bản
}
```

Chỉ cần bước đầu ("phụ đề") không khớp nhãn là **mọi bước sau không bao giờ chạy**,
kể cả "xuất". Người dùng thấy log "Không tìm thấy nút…" rồi im lặng.

**Sửa:** mỗi bước được thử độc lập; trượt thì ghi lý do + ảnh chụp text đang hiển thị
rồi **đi tiếp**. Cuối cùng có dòng "Tổng kết: hoàn tất N/M bước".

---

## Nguyên nhân gốc #4: bấm xong không kiểm chứng

Bản cũ gọi `clickNode()` rồi tin luôn là đã bấm. Không biết cú bấm có ăn hay không.

**Sửa:** thêm `screenSignature()` (băm text hiển thị + số node) và `clickVerified()`:

1. Chụp dấu vân tay màn hình.
2. Bấm.
3. Chờ 650 ms, so dấu vân tay.
4. Nếu không đổi → **chạm lại bằng cử chỉ tại tâm node** rồi so lại.
5. Hết thời gian → trả lỗi kèm danh sách text đang có.

---

## Nguyên nhân gốc #5: nhãn cứng không khớp bản CapCut trên máy

Danh sách nhãn cũ chỉ vài từ, không có "Dự án mới", "Chữ", "Tách", "Chuyển cảnh"…
và không có đường dự phòng.

**Sửa:**

* Bộ nhãn Việt + Anh rộng theo từng nhóm chức năng (phụ đề, xuất, nhạc, cắt, hiệu ứng,
  chuyển cảnh, tốc độ, tỉ lệ khung hình, sticker, lọc, zoom, lưu).
* **Fallback AI:** nếu không khớp từ khoá, app gửi danh sách text **đang thực sự hiển thị**
  cho AI đã cấu hình và hỏi "bấm nhãn nào để đạt mục tiêu này". AI chỉ được chọn trong
  danh sách có thật — không bịa nhãn.
* Thêm `ensureImported()` (Thêm → ✓/Nhập/Tiếp theo) và `ensureEditor()` để không bấm mù
  khi chưa vào được dự án.
* Nếu chưa có kịch bản AI, luồng mặc định được suy ra từ chính `EditPlan`
  (phụ đề/nhạc/hiệu ứng/xuất) thay vì luôn luôn `["phụ đề","xuất"]`.

---

## Tự kiểm tra mở rộng: 9 mục

Thêm **mục 8 — Quyền thao tác cử chỉ** (`canPerformGestures()`) và
**mục 9 — Nút bấm đọc được** (`clickableLabels()`).

Nếu mục 8 báo ✗ thì đúng là bản APK cũ thiếu `canPerformGestures` → cài bản 1.2.6,
tắt/bật lại trợ năng là hết.

---

## Đã kiểm chứng trên APK phát hành

| Hạng mục | Kết quả |
|---|---|
| `versionCode` / `versionName` | `10` / `1.2.6` |
| `canPerformGestures` trong APK | `true` (0x0101050d) |
| `accessibilityEventTypes` | `0xffffffff` (typeAllMask) |
| `CapCutAccessibilityService exported` | `true` |
| Chữ ký SHA-256 | `e02e931b31202065d81f3f8f14464e189133a52ba9a9ee62502eb51b3674ac20` (trùng bản 1.2.5 → nâng cấp giữ dữ liệu) |
| Build | `BUILD SUCCESSFUL` |

---

## Cách dùng sau khi cài

1. Cài đè `NANG-AI-EDITOR-1.2.6-debug.apk` (cùng chữ ký, không mất dữ liệu/API key).
2. **Tắt rồi bật lại** trợ năng cho NANG AI EDITOR — bắt buộc, vì hệ thống chỉ đọc lại
   `canPerformGestures` khi dịch vụ được bind lại.
3. Mở CapCut một lần, quay lại app, bấm **"Tự kiểm tra"** → cả 9 mục phải ✓
   (mục 9 cần đang mở CapCut).
4. Bấm **"Chạy trên CapCut"**. Log sẽ hiện từng bước kèm "✓ màn hình đã đổi" hoặc lý do
   cụ thể nếu trượt — không còn im lặng.

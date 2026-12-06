# Sửa lỗi CapCut — bản 1.2.1 (versionCode 5)

Lỗi được báo: *"phần thao tác khi vào CapCut nhưng nó không hiện gì cả và không tự chỉnh sửa, tự động đọc được"*.

Có **6 nguyên nhân độc lập** cùng gây ra hiện tượng này. Bản 1.2.1 sửa cả 6.

---

## 1. `android:packageNames` chặn việc đọc màn hình (nguyên nhân nặng nhất)

`accessibility_service_config.xml` khai báo cứng:

```
android:packageNames="com.lemon.lvoverseas,com.lemon.lv,..."
```

Khi thuộc tính này có mặt, Android **chỉ trả `rootInActiveWindow` cho đúng các
package trong danh sách**. CapCut cài từ OPPO App Market / ColorOS / bản mod
thường có package khác (hoặc đổi tên), nên:

- Service vẫn "đã bật" trong Cài đặt,
- nhưng `root()` trả `null`,
- `visibleTexts()` trả danh sách rỗng,
- `find()` không tìm thấy nút nào,
- agent không bấm được gì và log trống.

**Sửa:** bỏ hẳn `packageNames` khỏi XML. Việc lọc an toàn chuyển xuống code:
`onAccessibilityEvent` chỉ ghi nhận sự kiện của CapCut hoặc chính app này, và
`runPlan` chỉ thao tác khi `isCapCutPackage(pkg)` đúng. Nhờ vậy vẫn không đọc
ngân hàng / ví / tin nhắn, mà đọc được mọi bản CapCut.

## 2. Log chỉ hiện sau khi chạy xong

`AppViewModel.runCapCut()` cũ:

```kotlin
val results = graph.capcut.runPlan(...)
capcutLog.addAll(results)   // ← chỉ chạy khi TOÀN BỘ kịch bản kết thúc
```

Trong suốt 10–60 giây agent đang bấm, UI hoàn toàn trống → "không hiện gì cả".

**Sửa:** `runPlan` nhận callback `onStep: (StepResult) -> Unit` và phát từng
bước ngay lập tức. ViewModel thêm vào `capcutLog` trong callback, đồng thời
cập nhật `status`. Người dùng thấy "Bắt đầu → Trợ năng → Tìm CapCut → Mở CapCut
→ CapCut foreground → Màn hình → Đang tìm nút… → Đã bấm…" theo thời gian thực.

## 3. Trạng thái trợ năng bị "đóng băng"

`CapCutScreen` cũ:

```kotlin
var connected by remember { mutableStateOf(CapCutAccessibilityService.connected()) }
```

Chỉ đọc **một lần** lúc mở màn hình. Người dùng bấm "Bật trợ năng", bật trong
Cài đặt, quay lại app → vẫn hiện "Chưa bật", và nếu bấm chạy thì `runPlan`
return ngay với một dòng lỗi.

**Sửa:** `LaunchedEffect` cập nhật mỗi 1 giây, dùng cả `connected()` (instance
đã bind) và `enabledInSettings()` (đã bật trong Settings nhưng chưa bind).
Hiển thị 3 trạng thái: Đã kết nối / Đã bật – đang kết nối lại / Chưa bật.

## 4. Không dò được CapCut thực tế trên máy

Cũ chỉ kiểm tra 4 package cứng. Bản OPPO/mod không khớp → "Không thấy CapCut".

**Sửa:** `installedCapCutPackages()` dò thêm qua:
- danh sách app có launcher (`ACTION_MAIN` + `CATEGORY_LAUNCHER`),
- các app nhận chia sẻ video (`ACTION_SEND` / `SEND_MULTIPLE`, `video/*`),

rồi lọc theo `lemon` / `capcut` / `jianying`. Không cần quyền
`QUERY_ALL_PACKAGES`; manifest chỉ thêm `<queries>` cho SEND video.

## 5. Bấm mù khi CapCut chưa lên foreground

Cũ: share intent xong `delay(3500)` rồi bấm ngay "Thêm/Add". CapCut khởi động
lạnh trên OPPO thường mất 5–10 giây, hoặc đang hiện hộp thoại quyền ảnh.

**Sửa:** `waitForCapCut(pkg, 15s)` poll `activePackage()` / `lastPackage` cho
tới khi CapCut thật sự ở foreground; ghi lại package đang thấy vào log; thử bấm
"Cho phép / Allow / Đồng ý" nếu có hộp thoại quyền; thêm nhiều biến thể nhãn
("Bắt đầu tạo", "Start creating", "Chọn video", "Select").

## 6. Nút chỉ có contentDescription, không có text

Nhiều nút của CapCut đặt `contentDescription` mà không đặt `text`. `find(text=…)`
cũ chỉ so `node.text`.

**Sửa:** `find()` mặc định so cả `contentDescription` khi truyền `text`;
`clickText` thử `find(text=…)` rồi `find(description=…)`; sau ~2.4 giây không
thấy thì `scrollForward()` để lộ thanh công cụ dưới; và phát log "Đang tìm: …"
trước mỗi lần chờ để UI không bị "đứng im".

---

## Thay đổi kèm theo

- Thêm nút **"Mở CapCut"** (chỉ mở + đọc màn hình, không bấm kịch bản).
- Thêm nút **"Đọc màn hình"** và **"Kiểm tra + đọc màn hình"**: ghi thẳng
  package hiện tại + tối đa 25 thành phần đang hiển thị vào nhật ký, để người
  dùng thấy agent "nhìn" được gì.
- Nhật ký được đưa lên ngay dưới thẻ trợ năng, hiển thị **mới nhất ở trên**,
  tự cuộn tới khi có bước mới, có nhãn "ĐANG CHẠY" và dấu `…` cho bước đang
  thực hiện.
- Cảnh báo rõ khi công tắc trợ năng bị mờ do Android 13+ chặn app cài ngoài
  ("Cho phép cài đặt bị hạn chế").

## Kiểm thử trên máy

1. Cài `NANG-AI-EDITOR-1.2.1-debug.apk` (nâng cấp trực tiếp từ 1.2.0, cùng chữ ký).
2. Cài đặt → Trợ năng → NANG AI EDITOR → bật. Nếu công tắc mờ: App info → ⋮ →
   Cho phép cài đặt bị hạn chế.
3. Mở tab CapCut → trạng thái phải chuyển thành "Đã kết nối" trong ~1 giây.
4. Bấm "Đọc màn hình" → nhật ký phải hiện package + các thành phần.
5. Mở CapCut thủ công rồi quay lại bấm "Đọc màn hình" → phải thấy chữ của CapCut.
6. Bấm "Chạy trên CapCut" → các bước hiện dần; nếu dừng, log ghi rõ màn hình
   đang có những gì để xử lý.

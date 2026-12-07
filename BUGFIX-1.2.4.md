# NANG AI EDITOR — v1.2.4

Sửa lỗi: **"trợ năng không thành công, chia sẻ màn hình để AI thấy được không hoạt động, mọi thứ đều không hoạt động"**

Lần này không đoán nữa — đã rà cả chuỗi và tìm ra **3 lỗi thật**, trong đó lỗi #1 giải thích
đúng hiện tượng "bật trợ năng rồi mà vẫn không có gì xảy ra".

---

## Lỗi #1 (NGHIÊM TRỌNG NHẤT) — AccessibilityService khai báo `exported="false"`

**File:** `app/src/main/AndroidManifest.xml`

```xml
<!-- TRƯỚC (SAI) -->
<service android:name=".capcut.CapCutAccessibilityService"
         android:exported="false"
         android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
```

AccessibilityService **không phải** do app tự khởi động. Nó do **tiến trình hệ thống**
(`com.android.settings`, `com.android.systemui`) bind tới — khác UID với app.

Với `exported="false"`, hệ thống **không được phép** bind. Kết quả:

* Công tắc trong Cài đặt → Trợ năng có thể vẫn gạt được (Settings chỉ đọc metadata),
  nhưng `onServiceConnected()` **không bao giờ chạy**;
* `CapCutAccessibilityService.instance` luôn `null`;
* `rootInActiveWindow` không bao giờ được gọi ⇒ **không đọc được màn hình**;
* mọi bước "Chạy trên CapCut" thất bại ngay từ bước 1.

Đây chính là lý do "đã cấp quyền rồi mà không hoạt động". Bảo mật không bị giảm vì
truy cập vẫn bị chặn bởi `android.permission.BIND_ACCESSIBILITY_SERVICE` (chỉ hệ thống giữ).

```xml
<!-- SAU (ĐÚNG) -->
<service android:name=".capcut.CapCutAccessibilityService"
         android:exported="true"
         android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
```

Đã kiểm chứng trong APK build ra bằng `aapt2 dump xmltree`:

```
A: android:exported(0x01010010)=true
A: android:permission(0x01010006)="android.permission.BIND_ACCESSIBILITY_SERVICE"
```

---

## Lỗi #2 — Sai thứ tự khởi tạo MediaProjection (Android 14+)

**File:** `app/src/main/java/vn/nang/aieditor/capture/ScreenCaptureService.kt`

Code cũ gọi `startForeground(type = mediaProjection)` **trước** rồi mới
`getMediaProjection()`.

Từ Android 14 (và vì app targetSdk = 35 nên luật này áp dụng), nếu start foreground
service với type `mediaProjection` khi **chưa có token** MediaProjection, hệ thống ném
`SecurityException` và **kill service ngay lập tức**. Người dùng thấy: hộp thoại "Bắt đầu
chia sẻ" → bấm Cho phép → không có gì xảy ra.

Thứ tự đúng đã được áp dụng:

```
1. getMediaProjection(resultCode, data)
2. startForeground(NOTIFICATION_ID, notification, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
3. projection.registerCallback(...)          // phải trước createVirtualDisplay
4. projection.createVirtualDisplay(...)
```

Ngoài ra mỗi bước đều được bọc `try/catch` và **ghi lại lý do thật** vào
`ScreenCaptureService.lastError` thay vì im lặng trả `null`.

---

## Lỗi #3 — Không có thông tin chẩn đoán, người dùng chỉ thấy "không hoạt động"

Đã thêm nút **"Tự kiểm tra"** (màu vàng) trong tab CapCut. Nó kiểm tra và ghi rõ
✓/✗ từng mắt xích vào nhật ký:

1. Trợ năng đã bật trong Cài đặt chưa (đọc `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`)
2. Hệ thống đã **bind** được service chưa (`instance != null`) — đây là chỗ lỗi #1 hiện ra
3. `rootInActiveWindow` có đọc được không + package đang hiển thị
4. Quyền `POST_NOTIFICATIONS` (Android 13+ chặn thông báo foreground service nếu thiếu)
5. `ScreenCaptureService` đã sẵn sàng chưa + `lastError` cụ thể
6. **Chụp thử thật** một khung hình, báo tên file + dung lượng KB
7. Đã cấu hình API key AI chưa

Kết quả cuối: `Tự kiểm tra: TẤT CẢ ĐỀU ĐẠT` hoặc `Tự kiểm tra: N mục cần sửa`.

Thêm nữa: trước khi mở hộp thoại chia sẻ màn hình, app **xin quyền thông báo** trước
(Android 13+) để foreground service không bị hệ thống dừng.

---

## Cách dùng bản 1.2.4

1. Cài `NANG-AI-EDITOR-1.2.4-debug.apk` (nâng cấp trực tiếp, **giữ nguyên API key** —
   chữ ký SHA-256 giống hệt bản 1.2.3).
2. Tab **CapCut** → bấm **"Bật trợ năng"**.
   * Nếu công tắc bị **mờ**: App info → ⋮ → *Cho phép cài đặt bị hạn chế* → quay lại bật.
   * **Tắt rồi bật lại** công tắc (bản cũ đã bật với service hỏng, cần bind lại).
3. Bấm **"Tự kiểm tra"** → gửi lại cho tôi 7 dòng ✓/✗.
4. Bấm **"AI nhìn màn hình (chụp + phân tích)"** → chọn *Bắt đầu chia sẻ*.

Nếu mục 1 ✓ mà mục 2 ✗: khởi động lại máy rồi thử lại — đó là dấu hiệu ColorOS giữ
trạng thái service cũ trong bộ nhớ.

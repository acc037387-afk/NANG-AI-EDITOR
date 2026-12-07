# NANG AI EDITOR — v1.2.5

Sửa lỗi: **"Bật cái chia sẻ lên là nó tự dừng, có hoạt động đâu."**

## Nguyên nhân: tôi đã đảo ngược thứ tự trong bản 1.2.4

Bản 1.2.4 gọi `getMediaProjection()` **trước** `startForeground()`.

Android bắt buộc: muốn lấy được token MediaProjection thì **phải có foreground service
kiểu `mediaProjection` đang chạy trước đã**. Nếu không, hệ thống ném:

```
java.lang.SecurityException: Media projections require a foreground service of type
ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
    at android.media.projection.MediaProjectionManager.getMediaProjection
```

Trong 1.2.4 tôi bọc lời gọi đó trong `try/catch` → bắt được lỗi → ghi `lastError` →
gọi `stopSelf()`. Vì vậy bạn thấy đúng hiện tượng: **vừa bật chia sẻ là service tự dừng**,
không có thông báo, không có gì xảy ra.

## Cách sửa trong 1.2.5

Thứ tự đúng, cố định trong code:

```
1. startForeground(NOTIFICATION_ID, notification, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
2. getMediaProjection(resultCode, data)        <-- có thử lại
3. projection.registerCallback(...)            <-- phải trước createVirtualDisplay
4. projection.createVirtualDisplay(...)
```

Thêm điểm quan trọng: `startForegroundService()` → `onStartCommand()` **không đồng bộ**,
nên lần `getMediaProjection()` đầu tiên vẫn có thể chạy quá sớm và bị từ chối. Vì vậy
bản 1.2.5 **tự thử lại 8 lần, mỗi lần cách 250ms** khi gặp `SecurityException`, thay vì
bỏ cuộc ngay.

## Không còn im lặng nữa

Dưới nút "AI nhìn màn hình (chụp + phân tích)" giờ có **một dòng trạng thái sống**, cập
nhật mỗi giây:

* `✓ Đang chia sẻ màn hình — sẵn sàng chụp` — chạy được
* `… Service đang khởi động` — đang chờ
* `✗ <lý do cụ thể>` — in đúng câu lỗi hệ thống trả về

Nếu vẫn lỗi, bạn chỉ cần đọc dòng chữ đỏ đó là tôi biết phải sửa gì.

## Cài đặt

Cùng chữ ký SHA-256 với 1.2.3/1.2.4 → cài đè, **giữ nguyên API key**.

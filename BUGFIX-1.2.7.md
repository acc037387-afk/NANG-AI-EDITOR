# NANG AI EDITOR — Bản 1.2.7

**Lỗi người dùng báo:** *"Nó không tương tác chạm vào được điều khiển được màn hình ứng dụng thì sao mà edit được"*

Bản 1.2.7 sửa đúng lỗi này: app **báo "đã bấm" nhưng thực tế không có cú chạm nào xảy ra**.

---

## 1. Nguyên nhân gốc

Toàn bộ thao tác trên CapCut đều đi qua `dispatchGesture()` của AccessibilityService.
Trong bản 1.2.6, lệnh gọi là:

```kotlin
dispatchGesture(gesture, null, null)   // ← KHÔNG có GestureResultCallback
```

Đây là lỗi nghiêm trọng vì `dispatchGesture()` trả về `true` **chỉ có nghĩa là "hệ thống đã nhận lệnh"**, chứ không có nghĩa là cú chạm đã được thực thi.

Nếu Android huỷ cử chỉ — vì đang có cử chỉ khác chạy song song, vì ROM ColorOS chặn, vì service mất quyền giữa phiên, vì toạ độ nằm ngoài màn hình — hệ thống gọi `onCancelled()`. Nhưng vì callback là `null`, app **không bao giờ biết** điều đó.

Kết quả người dùng thấy:
- Nhật ký ghi `Đã bấm "Phụ đề" ✓`
- Màn hình CapCut **không có gì thay đổi**
- Agent chạy tiếp bước sau trên một giao diện chưa hề mở → toàn bộ kịch bản sai dây chuyền

Đó chính là "không chạm vào được mà vẫn báo thành công".

---

## 2. Cách sửa

### 2.1. `dispatchAndWait()` — cử chỉ có xác nhận thật

Thay `dispatchGesture(gesture, null, null)` bằng một hàm chờ kết quả thật:

```kotlin
private fun dispatchAndWait(path: Path, durationMs: Long, timeoutMs: Long): Boolean {
    lastGestureError = null
    if (!canPerformGestures()) {
        lastGestureError = "Dịch vụ không có CAPABILITY_CAN_PERFORM_GESTURES"
        return false
    }
    if (!gestureLock.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) {
        lastGestureError = "Cử chỉ trước chưa xong (bị chiếm khoá quá ${timeoutMs}ms)"
        return false
    }
    try {
        val latch = CountDownLatch(1)
        var completed = false
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { completed = true; latch.countDown() }
                override fun onCancelled(g: GestureDescription?) {
                    lastGestureError = "Hệ thống HUỶ cử chỉ (onCancelled) — không có cú chạm nào"
                    latch.countDown()
                }
            },
            gestureHandler
        )
        if (!accepted) { lastGestureError = "dispatchGesture() trả về false — hệ thống từ chối nhận lệnh"; return false }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            lastGestureError = "Hết ${timeoutMs}ms không nhận được onCompleted/onCancelled"; return false
        }
        return completed
    } finally { gestureLock.release() }
}
```

Ba điểm quan trọng:

1. **`GestureResultCallback` thật** — `onCompleted` là bằng chứng duy nhất cho biết cú chạm đã chạy.
2. **`CountDownLatch`** — biến sự kiện bất đồng bộ thành kết quả đồng bộ để code gọi biết chờ.
3. **`Semaphore` khoá 1** — `dispatchGesture()` sẽ **huỷ cử chỉ trước** nếu gọi chồng. Khoá này đảm bảo mỗi lúc chỉ một cử chỉ, tránh tự huỷ chính mình.

### 2.2. `HandlerThread` riêng cho callback

Callback được giao cho `Handler` của một `HandlerThread` riêng (`nang-gesture`), không dùng main looper. Nếu dùng main looper mà code gọi lại đang chờ trên main thread thì sẽ deadlock. `onDestroy()` gọi `quitSafely()` để dọn thread.

### 2.3. `clickNodeVerified()` — ba tầng, tầng cuối có xác nhận

```
Tầng 1: ACTION_CLICK trên node hoặc tổ tiên (12 cấp) đang isClickable  → trả về ngay nếu true
Tầng 2: ACTION_ACCESSIBILITY_FOCUS + ACTION_CLICK trên chính node       → trả về ngay nếu true
Tầng 3: tapAndWait(tâm node) → chờ onCompleted thật
```

Nếu node có bounds `0×0` (CapCut rất hay trả vậy cho node chữ), `centerOf()` đi lên **10 cấp cha** để tìm node có kích thước thật. Không tìm được thì ghi `lastGestureError = "Node không có toạ độ (bounds 0×0)"` chứ không im lặng.

### 2.4. Lý do thật được đưa vào nhật ký

`CapCutAccessibilityService.lastGestureError` là `@Volatile`, được `CapCutAgent` đọc lại và chèn vào `StepResult.detail`:

```
Thấy "Phụ đề" nhưng KHÔNG bấm được: Hệ thống HUỶ cử chỉ (onCancelled) — không có cú chạm nào. Đang có: ...
```

Người dùng không còn thấy "Đã bấm ✓" giả nữa.

### 2.5. Mục 10 trong Tự kiểm tra — chạm thử thật

`tapSelfTest()` chạm vào vùng trạng thái trên cùng màn hình (y = 6, an toàn, không bấm trúng nút nào) rồi chờ `onCompleted`:

- Đạt: `Chạm thử tại (540,6): hệ thống xác nhận onCompleted ✓ — app chạm được màn hình`
- Hỏng: `Chạm thử tại (540,6) THẤT BẠI: <lý do thật>`

Đây là bằng chứng duy nhất không thể giả: hoặc hệ thống chạy xong cử chỉ, hoặc không.

### 2.6. Nút "Chạm thử màn hình" + dòng tình trạng cử chỉ trên UI

Trong tab **CapCut → TRỢ NĂNG (ACCESSIBILITY)** giờ có:

- Dòng tình trạng cập nhật mỗi 1,5 giây: `Cử chỉ: có quyền cử chỉ` (xanh) hoặc `Cử chỉ: THIẾU quyền cử chỉ • lỗi gần nhất: ...` (đỏ)
- Nút **"Chạm thử màn hình"** — bấm là biết ngay app có chạm được hay không, không cần đoán.

---

## 3. Bảng đối chiếu bản 1.2.6 → 1.2.7

| Hạng mục | 1.2.6 | 1.2.7 |
|---|---|---|
| `canPerformGestures` trong XML | ✅ có | ✅ có |
| `dispatchGesture` callback | ❌ `null` | ✅ `GestureResultCallback` thật |
| Biết được `onCancelled` | ❌ không | ✅ có, ghi `lastGestureError` |
| Chờ cử chỉ hoàn tất | ❌ không | ✅ `CountDownLatch` + timeout |
| Chống chồng cử chỉ | ❌ không | ✅ `Semaphore(1)` |
| Thread cho callback | ❌ main looper | ✅ `HandlerThread` riêng |
| `centerOf` khi bounds 0×0 | 6 cấp cha | 10 cấp cha |
| Lý do hỏng trong nhật ký | chung chung | lý do thật từ hệ thống |
| Tự kiểm tra | 9 mục | **10 mục** (mục 10 chạm thật) |
| UI hiện tình trạng cử chỉ | ❌ không | ✅ dòng live + nút chạm thử |

---

## 4. Kiểm chứng trên APK đã build

APK: `NANG-AI-EDITOR-1.2.7-debug.apk` (16.845.742 bytes)

```
package: name='vn.nang.aieditor' versionCode='11' versionName='1.2.7'
minSdkVersion:'26'  targetSdkVersion:'35'  compileSdkVersion='35'
```

Cấu hình trợ năng trong APK:

```
android:canRetrieveWindowContent = true
android:canPerformGestures       = true
android:canTakeScreenshot        = true
android:exported                 = true
```

Mã cử chỉ đã vào APK (dex):

```
classes4.dex -> có lớp GestureResultCallback + chuỗi "Hệ thống HUỶ cử chỉ (onCancelled)"
```

Chữ ký:

```
Signer #1 certificate SHA-256 digest:
e02e931b31202065d81f3f8f14464e189133a52ba9a9ee62502eb51b3674ac20
```

Trùng khớp với các bản trước → cài đè được, không cần gỡ app.

---

## 5. Cách kiểm tra trên OPPO A58 (quan trọng)

Sau khi cài 1.2.7:

1. Vào **Cài đặt → Trợ năng → NANG AI EDITOR** → **tắt** rồi **bật lại**.
   Bắt buộc: XML cấu hình chỉ được đọc lại khi service khởi động lại.
2. Mở app → tab **CapCut** → bấm **"Tự kiểm tra"**.
3. Đọc **mục 10**. Có đúng hai khả năng:
   - `✓ Chạm thử tại (540,6): hệ thống xác nhận onCompleted — app chạm được màn hình`
     → Cử chỉ chạy được. Bấm **"Chạy trên CapCut"** là agent thao tác thật.
   - `✗ Chạm thử ... THẤT BẠI: <lý do>`
     → Lý do sẽ nói rõ: thiếu quyền cử chỉ / hệ thống huỷ / hết thời gian.
4. Cũng có thể bấm nút **"Chạm thử màn hình"** ở khối TRỢ NĂNG để thử nhanh.

Nếu mục 10 báo `THIẾU quyền cử chỉ` dù đã bật trợ năng: ColorOS đang giữ cấu hình cũ. Vào
**App info → ⋮ → "Cho phép cài đặt bị hạn chế"**, rồi tắt/bật trợ năng lần nữa.

---

## 6. Giới hạn cần nói thật

- Bản 1.2.7 đảm bảo app **biết chính xác** cử chỉ có chạy hay không, và **không báo thành công giả**. Đây là điều kiện bắt buộc để thao tác được, nhưng chưa phải toàn bộ.
- Việc bấm đúng nút vẫn phụ thuộc nhãn trên bản CapCut cụ thể của máy bạn. Nếu nhãn khác, nhật ký sẽ ghi `Không thấy nút ... Đang có: <danh sách nhãn thật>` — gửi dòng đó cho tôi để bổ sung nhãn.
- Nếu mục 10 đạt mà một bước cụ thể vẫn hỏng, lỗi nằm ở **nhãn nút**, không phải ở cử chỉ. Hai loại lỗi này giờ đã phân biệt được rõ trong nhật ký.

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

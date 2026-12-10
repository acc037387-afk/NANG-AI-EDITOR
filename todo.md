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

# Sửa lỗi CapCut: không hiện gì + không đọc màn hình

## 1. Trợ năng / đọc màn hình
- [x] Bỏ giới hạn `packageNames` trong XML (nguyên nhân chính không đọc được CapCut bản khác)
- [x] Thêm `activePackage()`, `enabledInSettings()`, `scrollForward()`, tìm theo contentDescription
- [x] Ghi nhận thời điểm sự kiện cuối để biết service còn sống

## 2. CapCutAgent
- [x] Dò CapCut thực tế trên máy (kể cả bản mod) qua launcher + share intent
- [x] `runPlan` phát log từng bước qua callback `onStep`
- [x] Chờ CapCut lên foreground trước khi bấm, chụp snapshot màn hình vào log
- [x] `clickText` báo "đang tìm nút", tìm cả text + contentDescription, cuộn khi cần
- [x] Thêm `readScreen()`, `openCapCutOnly()`

## 3. UI
- [x] AppViewModel: stream log ngay khi chạy, thêm `readScreen()`, `launchCapCut()`
- [x] CapCutScreen: trạng thái trợ năng tự cập nhật, log đưa lên trên + tự cuộn

## 4. Build & phát hành
- [x] Build APK 1.2.1 (versionCode 5), verify chữ ký
- [x] Commit + push nhánh feat/complete-app

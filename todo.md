# TODO 2.1.0 — Dạy NANG biết các nút CapCut & học chỉnh sửa

## Vấn đề người dùng báo
- Vào được CapCut, bấm được "Phụ đề" nhưng **không biết làm gì tiếp** → kẹt ở phần phụ đề.
- Các mục khác không bấm.
- Yêu cầu: "phải tạo cho nó **học các nút**, học chỉnh sửa trên CapCut".

## A. Bộ não biết nút (tri thức CapCut)
- [x] A1. `capcut/CapCutKnowledge.kt`: enum `Purpose` — từ điển ~17 mục đích (VI+EN, có/không dấu) cho mọi nút CapCut.
- [x] A2. `Purpose.of(label)`: chấm điểm theo từ khoá dài nhất ⇒ "Tự động tạo phụ đề" ra AUTO_CAPTIONS, không nhầm thành GENERATE.
- [x] A3. `CapCutKnowledge`: lưu JSON bền vững các nút đã học (screenKey + elemKey + toạ độ + nextScreen), điểm hits/misses.
- [x] A4. API vàng: `labelsFor(purpose, visible)` — trả về **nhãn đang hiện trên màn hình** đúng mục đích, ưu tiên nút đã học thành công.

## B. Kỹ năng nhiều bước (hết kẹt)
- [x] B1. `capcut/CapCutSkill.kt`: `SkillStep` có `waitForLabels`, `longWait`, `optional`, `scrollToFind`.
- [x] B2. Skill `AUTO_CAPTIONS`: mở Phụ đề → Tự động tạo phụ đề → ngôn ngữ → Tạo → **chờ tối đa 120s** → Xong.
- [x] B3. Skill `EXPORT`, `ADD_MUSIC`, `TRIM`, `RATIO`, `EFFECTS`.
- [x] B4. `CapCutSkills.forStep(raw)` ánh xạ bước kịch bản → skill.

## C. Chế độ HỌC NÚT (người dùng dạy app)
- [x] C1. `CapCutAccessibilityService`: bắt `TYPE_VIEW_CLICKED` khi bật chế độ học → ghi (screenKey, nhãn, toạ độ, màn hình sau khi bấm).
- [x] C2. Ghi thẳng vào `CapCutKnowledge` + giữ buffer để UI hiển thị.
- [x] C3. `CapCutAgent.drainLearned()` + `knowledgeSummary()` + `clearKnowledge()`.

## D. Nối vào agent
- [x] D1. `CapCutAgent.achieve(purpose, extraLabels)` — vòng lặp tới khi đạt mục đích.
- [x] D2. `CapCutAgent.runSkill(skill)` thay cho bấm-một-nút.
- [x] D3. `runPlan` dùng skill cho từng bước; có `stuckGuard` (màn hình không đổi 3 lần → cuộn/back/thử nút khác).
- [x] D4. `runSkillNow(purpose)` cho UI chạy trực tiếp "Chạy phụ đề" / "Chạy xuất".

## E. UI
- [x] E1. `AppViewModel`: learnMode, learnedTaps, knowledgeCount, runSubtitleSkill, runExportSkill, clearKnowledge.
- [x] E2. `CapCutScreen`: thẻ "HỌC NÚT & KHO NÚT" + 2 nút chạy skill.

## F. Kiểm chứng
- [x] F1. `CapCutKnowledgeTest` (≥6 test) + `CapCutSkillTest` (≥5 test).
- [x] F2. `testDebugUnitTest` xanh toàn bộ.
- [x] F3. `assembleDebug` BUILD SUCCESSFUL, versionCode 21 / 2.1.0.
- [x] F4. Kiểm tra dex có class mới; `apksigner verify`.
- [x] F5. `BUGFIX-2.1.0.md`.
- [x] F6. Commit + push `feat/complete-app`, tạo release v2.1.0.

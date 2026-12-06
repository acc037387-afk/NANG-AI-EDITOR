# Rà soát toàn bộ lỗi – bản 1.2.0

Tài liệu này liệt kê từng lỗi tìm thấy khi đọc lại toàn bộ mã nguồn, nguyên nhân và cách đã sửa.
Mọi thay đổi đều được biên dịch lại (`assembleDebug`) và chạy unit test (`testDebugUnitTest`) thành công.

## Nhóm 1 – Mất tiếng / ghép clip sai (engine)

1. **`NativeVideoEngine.muxAudio` làm video mất toàn bộ âm thanh.**
   Khi giữ tiếng gốc, track audio không được `selectTrack`, và extractor đã đọc hết file ở lượt video
   nên lượt audio không còn sample nào. Sửa: chọn cả track video + audio, bỏ qua sample không đúng track
   ở lượt video, `seekTo(0)` trước khi đọc audio.

2. **`muxAudio` ghi PTS âm.** Audio bắt đầu trước video vài ms sau khi seek khiến `MediaMuxer` lỗi.
   Sửa: `coerceAtLeast(0)` cho mọi presentation timestamp.

3. **`concat` mất tiếng nếu clip đầu tiên không có audio.**
   Track audio chỉ được lấy từ clip 0. Sửa: lấy từ clip đầu tiên *có* tiếng, và chỉ ghép audio khi
   định dạng (mime) khớp để muxer không từ chối.

4. **`trim` ghi PTS âm** ở các sample audio trước mốc sync gần nhất. Sửa tương tự mục 2.

## Nhóm 2 – Kế hoạch AI không được thực thi (render)

5. **`speed` của từng clip bị bỏ qua hoàn toàn.** Thêm `FfmpegBridge.applySpeed` (setpts + atempo,
   xử lý cả tốc độ ngoài khoảng 0.5–2) và gọi trong pipeline.

6. **`transition` bị bỏ qua hoàn toàn.** Thêm `fadeEdges` (fade in/out hai đầu clip) cho mọi giá trị
   khác `none`; có cảnh báo rõ nếu chưa cài ffmpeg.

7. **Clip khác độ phân giải làm `concat` ném lỗi, không render được.**
   Thêm bước chuẩn hoá từng clip về đúng khung xuất (`normalize`: scale + pad + fps) trước khi ghép.

8. **`music_volume` bị bỏ qua khi chỉ có nhạc nền.** Thêm `FfmpegBridge.setMusic` với `volume` thật,
   hỗ trợ cả chế độ giữ tiếng gốc và thay hẳn tiếng gốc.

9. **Có cả nhạc nền và voiceover thì voiceover bị mất.** Trộn hai lượt: nhạc trước, chồng giọng nói sau.

10. **Độ phân giải xuất tính sai cho 16:9 / 1:1 / 4:5** (luôn dùng 1080×1920). Sửa bằng
    `targetDimensions()` theo `aspect_ratio` + `resolution`.

11. **Whisper không trả `segments` thì mất phụ đề.** Thêm fallback một cue 0 → hết video kèm cảnh báo.

12. **`usedFfmpeg` báo sai** (chỉ kiểm tra đã cài, không kiểm tra có dùng). Nay theo dõi cờ thực tế.

## Nhóm 3 – Crash / treo

13. **`RenderService.stop()` dùng `startService()` từ background** → `IllegalStateException` trên
    Android 8+. Sửa: `stopService()`.

14. **`OutputStore.publishVideo` để lại dòng `IS_PENDING=1` vĩnh viễn** khi ghi file lỗi (video vô hình
    trong thư viện). Sửa: bọc try/catch và xoá dòng MediaStore khi thất bại.

15. **`ScreenCaptureService.setup` không nhận token mới** (`if (projection != null) return`) nên lần cấp
    quyền thứ hai không có tác dụng; và nếu `getMediaProjection` trả null thì foreground service chạy mãi
    mà không có reader. Sửa: `release()` trước khi setup, `stopSelf()` khi thất bại.

16. **`acquireLatestImage()` có thể ném `IllegalStateException`** khi đạt `maxImages`. Sửa: bọc
    `runCatching`.

## Nhóm 4 – CapCut / AI

17. **Danh sách package CapCut không đồng bộ ở 4 nơi.** App dò ra `com.lemon.lvoverseas.intl` /
    `com.lemon.capcut` nhưng lại từ chối điều khiển. Sửa: đồng bộ `ALLOWED_PACKAGES`,
    `accessibility_service_config.xml` và `<queries>` trong manifest.

18. **Parser AI chỉ lấy `parts[0]` / `content[0]`.** Gemini có thể trả nhiều part (part đầu là "thought"),
    Claude trả nhiều block. Sửa: nối tất cả block text, bỏ qua thought; báo rõ khi bị cắt vì `max_tokens`.

19. **AI bịa đường dẫn media → render chết ở bước tìm file.** Thêm `Planner.validate()` lọc clip không
    khớp Studio và ghi chú số clip bị bỏ.

20. **Nhập video làm đầy bộ nhớ trong.** Thêm kiểm tra dung lượng trống tối thiểu trước khi copy.

## Còn lại / giới hạn đã biết

- Burn phụ đề, hiệu ứng màu, đổi tốc độ, chuẩn hoá độ phân giải cần plugin ffmpeg (arm64). Không có
  ffmpeg thì app vẫn cắt/ghép/thay nhạc/phụ đề .srt, nhưng có cảnh báo rõ thay vì im lặng.
- Chuyển cảnh hiện là fade mềm, chưa phải crossfade `xfade` thật.
- Điều khiển CapCut phụ thuộc phiên bản UI; khi không thấy nút, agent dừng và liệt kê chữ đang có trên màn hình.

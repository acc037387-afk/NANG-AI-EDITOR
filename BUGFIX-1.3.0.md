# BUGFIX 1.3.0 — Ba lỗi người dùng báo sau khi bấm "Chạy trên CapCut"

Phiên bản: **1.3.0** (versionCode 12)
Nhánh: `feat/complete-app`

---

## Lỗi người dùng báo

> "Đã bấm 'Chạy trên CapCut' rồi và nó vào app nhưng lại rất khó thao tác và không
> tương tác được với CapCut để chỉnh sửa video thực sự là không, và con AI rất khó
> thao tác chỉnh sửa lại. Thêm nữa khi bấm 'Chạy trên CapCut' app tự nhập video
> nhưng video chỉ nhập được có 3 giây, còn các giây khác không có video nào. Bấm
> chạy cũng bị y như vậy."

Tách thành ba lỗi riêng:

| # | Triệu chứng | Nguyên nhân gốc |
|---|---|---|
| **A** | Video chỉ nhập được **3 giây** | Chia sẻ qua `FileProvider` + MIME cứng `video/mp4` |
| **B** | AI **không tương tác được** với CapCut | Chỉ đọc **một** cửa sổ (`rootInActiveWindow`) |
| **C** | **Rất khó thao tác** | Kịch bản chạy liền 7–15 bước, không có nút can thiệp |

---

## LỖI A — "Chỉ nhập được 3 giây"

### Nguyên nhân gốc

`CapCutAgent.shareMediaToCapCut()` (bản 1.2.7) đóng gói video bằng:

```kotlin
FileProvider.getUriForFile(context, "${context.packageName}.files", file)
// và MIME luôn là "video/mp4"
```

Ba vấn đề cộng dồn:

1. **FileProvider phục vụ file từ CHÍNH tiến trình của app NANG.** Khi kịch bản chạy,
   tiến trình đó đang bận: accessibility service, gọi AI qua mạng, giải mã video.
   CapCut mở `ContentResolver` stream và đọc được vài trăm KB đầu rồi bị nghẽn →
   `MediaExtractor` của CapCut gặp lỗi đọc giữa chừng và **dừng ở ~3 giây đầu**.

2. **Quyền đọc URI theo intent bị thu hồi.** Cờ `FLAG_GRANT_READ_URI_PERMISSION` chỉ
   sống trong phạm vi activity nhận intent. CapCut nhập file trong một activity, rồi
   chuyển sang activity dựng phim — quyền hết hiệu lực, phần còn lại của file không
   đọc được nữa. Kết quả đúng như người dùng thấy: 3 giây có hình, phần sau trống.

3. **MIME cứng `video/mp4`.** Nếu file thật là `.mov`, `.mkv`, `.webm`, `.3gp` thì
   CapCut chọn nhầm bộ giải mã, đọc được header rồi bỏ cuộc.

### Cách sửa

Thêm file mới `app/src/main/java/vn/nang/aieditor/core/MediaExporter.kt`:

* **Xuất sang MediaStore** (`Movies/NANG AI EDITOR`) thay vì FileProvider.
  MediaStore do **tiến trình hệ thống** phục vụ — không phụ thuộc tiến trình app,
  không bị thu hồi quyền, CapCut đọc được **toàn bộ** file.
* Dùng `IS_PENDING = 1` trong lúc ghi rồi `IS_PENDING = 0` khi xong, để CapCut
  không bao giờ thấy file dở dang.
* **MIME thật** theo đuôi file (`mimeOf()`): mp4/m4v → `video/mp4`, mov →
  `video/quicktime`, mkv → `video/x-matroska`, webm, 3gp, avi, ts, flv, wmv, mts.
  Có fallback dò `resolveActivity` để chọn `video/*` nếu CapCut không nhận MIME cụ thể.
* **Kiểm chứng sau khi xuất** — `Exported` mang cả `sizeBytes`, `durationMs`,
  `sourceDurationMs`:
  * `sizeOk` = file > 0 byte
  * `durationOk` = thời lượng đọc lại bằng `MediaMetadataRetriever` khớp thời lượng
    gốc trong sai số 400 ms
  Nếu lệch, agent **ghi log rõ** thay vì im lặng nhập một file hỏng.
* `grantUriPermission()` gọi tường minh cho package CapCut.
* FileProvider chỉ còn là **phương án cuối** khi MediaStore thất bại hoàn toàn.

Thêm `MediaProbe.probeUri(context, uri)` trong `NativeVideoEngine.kt` để đọc được
thời lượng/kích thước từ URI `content://` (dùng cho bước kiểm chứng ở trên).

`ShareOutcome` nay mang thêm `durationReport`, được đẩy vào `StepResult.detail`,
nên người dùng thấy ngay trong nhật ký dạng:

```
Nhập video: 1 file · 47.2s → 47.2s ✓
```

---

## LỖI B — "Không tương tác được với CapCut"

### Nguyên nhân gốc

Toàn bộ các hàm đọc/điều khiển trong `CapCutAccessibilityService` chỉ dùng:

```kotlin
rootInActiveWindow   // ← CHỈ trả về MỘT cửa sổ đang giữ focus
```

CapCut không dựng giao diện trong một cửa sổ duy nhất. Nó dùng **PopupWindow**,
**Dialog**, **BottomSheet** — mỗi thứ là một `AccessibilityWindowInfo` riêng. Nên khi
hộp thoại "Thêm vào dự án" hiện lên, `rootInActiveWindow` có thể vẫn trỏ vào activity
bên dưới, và với agent thì **nút đó không tồn tại**. Agent báo "Không tìm thấy nút",
người dùng thấy AI "không làm gì".

Hai lỗi phụ:

* **So khớp nhãn phân biệt dấu.** `"Phụ đề"` không khớp `"Phu de"`, `"Cắt"` không
  khớp `"Cat"`. Trên máy để ngôn ngữ khác hoặc CapCut đổi cách viết, mọi nhãn trượt.
* **Thanh công cụ ngang không bao giờ được vuốt.** Dải `Cắt / Văn bản / Phụ đề /
  Hiệu ứng / Âm thanh / Bộ lọc` là một `RecyclerView` cuộn ngang. Code cũ gọi
  `ACTION_SCROLL_FORWARD` — vô nghĩa với danh sách ngang. Nên các mục nằm ngoài
  màn hình **không bao giờ bấm tới được**.

### Cách sửa (`CapCutAccessibilityService.kt`)

* **`allRoots()`** — gom root của **mọi** cửa sổ từ `windows`, cộng `rootInActiveWindow`
  lên đầu danh sách, khử trùng bằng `System.identityHashCode`.
* `visibleTexts()`, `find()`, `clickableLabels()`, `setTextInAnyField()`,
  `scrollForwardVerified()` — **viết lại để duyệt `allRoots()`** thay vì một root.
* **`normalize()`** — chuẩn hoá không dấu bằng `java.text.Normalizer` NFD + bỏ `\p{Mn}`
  + `đ→d`, rồi lowercase và gộp khoảng trắng. `matches()` dùng hàm này nên
  `"Phụ đề"` = `"phu de"` = `"PHU DE"`.
* **`findBest(labels)`** — trả về cả node **và** nhãn đã khớp, để log nói rõ AI bấm
  vào chữ nào.
* `find()` ưu tiên: khớp đúng + đang hiển thị → tổ tiên bấm được + hiển thị →
  tổ tiên bấm được → node đầu tiên. Quét tối đa 9000 node, gom 16 ứng viên.
* **`scrollToolbar(forward)`** — tìm node cuộn được ở **nửa dưới màn hình** và gửi
  `ACTION_SCROLL_FORWARD/BACKWARD`; nếu không có node cuộn, **vuốt ngang thật** ở
  `y = 0.90 × chiều cao`. `CapCutAgent.clickVerified()` gọi hàm này ở nhịp 4 và 11
  của vòng thử, nên nhãn nằm ngoài màn hình vẫn tới được.
* `dumpAllWindows(limit)` — đổ cây giao diện **mọi** cửa sổ, có nhãn `── WINDOW n ──`
  để chẩn đoán chính xác nút nằm ở cửa sổ nào.

---

## LỖI C — "Rất khó thao tác"

### Nguyên nhân gốc

`runPlan()` chạy 7–15 bước **một mạch**. Ngay khi CapCut mở, app NANG bị đẩy xuống
nền — người dùng **không còn một nút nào** để bấm. Nếu AI đi sai (bấm nhầm tab, hộp
thoại khác dự kiến), người dùng chỉ biết nhìn. Đó chính là "rất khó thao tác".

### Cách sửa

**1. Chế độ TỪNG BƯỚC** (`CapCutAgent`):

```kotlin
@Volatile var stepByStep: Boolean = false
private var gate: CompletableDeferred<Unit>? = null

fun continueNow() { gate?.complete(Unit) }   // "Bước tiếp"
fun cancelRun()  { cancelled = true; gate?.complete(Unit) }  // "Dừng"
val isWaiting: Boolean get() = gate != null
```

`gateWait(label, onStep)` được gọi sau khi nhập media, sau khi vào editor, sau **mỗi**
bước kịch bản, và trước khi xuất. Khi bật, kịch bản **dừng lại** và phát một
`StepResult(progress = true)` nói rõ đang đứng ở đâu. `cancelled` được kiểm tra ở
đầu mỗi vòng lặp nên "Dừng" có hiệu lực ngay.

**2. BẢNG NỔI** (`overlay/FloatingPanelService.kt` — file mới):

Foreground service vẽ overlay `TYPE_APPLICATION_OVERLAY` **nằm trên CapCut**, kéo được,
nhớ vị trí, có:

| Nút | Việc |
|---|---|
| **▶ Bước tiếp** | Nhả cổng chờ (hoặc bật Từng bước nếu chưa bật) |
| **■ Dừng** | Huỷ kịch bản |
| **Đọc MH** | Liệt kê chữ CapCut đang hiện (tối đa 50 dòng) |
| **Dump** | Đổ cây giao diện mọi cửa sổ ra file + hiện 30 dòng đầu |
| **Chạm tâm** | Chạm thật tại (50%, 50%) |
| **Vuốt ngang** | Vuốt thật từ 82% → 18% theo trục X |
| **◀ Tool / Tool ▶** | Cuộn thanh công cụ CapCut |

Dòng trạng thái trên bảng đọc `CapCutAgent.lastStatus` (agent cập nhật ở mỗi bước) và
đổi màu: đỏ khi trợ năng chưa bật, vàng khi đang chờ xác nhận, trắng khi bình thường.

**3. THAO TÁC TAY** (thẻ mới trong tab CapCut + API trong agent):

`tapFraction(fx, fy)`, `swipeFraction(...)`, `scrollToolbar(forward)`,
`dumpAllWindows()` — người dùng tự chạm/vuốt/cuộn khi AI không tìm thấy nút. Đây là
lối thoát luôn hoạt động, không phụ thuộc việc AI nhận đúng nhãn.

**4. Nhãn rộng hơn** — `addLabels` thêm "Thêm vào dự án", "Add to project", "Tạo mới",
"Create new", "Ảnh và video", "Photos and videos", "Thư viện", "Gallery";
`confirmImportLabels` thêm "OK", "Đồng ý", "Cho phép", "Allow", "Chọn tất cả",
"Select all", "Hoàn tất", "Finish".

---

## Thay đổi kỹ thuật (tổng hợp)

| File | Trạng thái | Nội dung |
|---|---|---|
| `core/MediaExporter.kt` | **MỚI** | Xuất MediaStore + MIME thật + kiểm chứng byte/thời lượng |
| `overlay/FloatingPanelService.kt` | **MỚI** | Bảng nổi điều khiển trên màn hình CapCut |
| `capcut/CapCutAccessibilityService.kt` | sửa | `allRoots()`, `normalize()`, `findBest()`, `scrollToolbar()`, API cử chỉ tay, `dumpAllWindows()` |
| `capcut/CapCutAgent.kt` | sửa | `shareMediaToCapCut()` qua MediaStore, `stepByStep`/`continueNow()`/`cancelRun()`, `lastStatus`, API tay, nhãn rộng |
| `editor/NativeVideoEngine.kt` | sửa | `MediaProbe.probeUri()` đọc metadata từ `content://` |
| `ui/AppViewModel.kt` | sửa | `setStepByStep`, `continueStep`, `stopRun`, `toggleFloatingPanel`, `requestOverlayPermission`, `manualTap/Swipe/ScrollToolbar`, `dumpAllWindows` |
| `ui/screens/CapCutScreen.kt` | sửa | Thẻ "ĐIỀU KHIỂN TỪNG BƯỚC" + "THAO TÁC TAY" |
| `AndroidManifest.xml` | sửa | `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE_SPECIAL_USE`, khai báo `FloatingPanelService` với `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` |
| `app/build.gradle.kts` | sửa | versionCode 12 / versionName 1.3.0 |

---

## Cách dùng sau khi cài 1.3.0

1. Cài APK, **tắt rồi bật lại** trợ năng (bắt buộc — cấu hình service đổi).
2. Tab CapCut → bật **Từng bước**.
3. Bật **Bảng nổi** → cấp quyền "Hiển thị trên ứng dụng khác".
4. Chọn video ở Studio → bấm **Chạy trên CapCut**.
5. CapCut mở, bảng nổi hiện ở góc. Sau mỗi hành động kịch bản **dừng lại**; xem
   CapCut đang ở đâu rồi bấm **▶ Bước tiếp**.
6. Nếu AI bấm sai: bấm **■ Dừng**, dùng **Chạm tâm / Vuốt ngang / Tool ▶** để tự
   sửa, rồi bật lại Từng bước.
7. Nếu vẫn thiếu nút: bấm **Dump**, gửi nội dung file `capcut-dump.txt` cho nhóm
   phát triển — trong đó có đủ mọi cửa sổ và mọi nhãn CapCut đang hiện.

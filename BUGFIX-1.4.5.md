# NANG AI EDITOR 1.4.5 — hết treo mạng, bấm ngay không chờ model

## Nhật ký 1.4.4 nói gì

Người dùng dán báo cáo 1.4.4 và kết luận "Vẫn vậy". Nhưng hai chi tiết trong đó
chỉ ra chính xác hai lỗi mới:

```
Màn hình nhận ra: nhà CapCut (có nút Dự án mới)
```

...trong khi `Package: vn.nang.aieditor`. **Báo nhầm.** App đang ở chính nó, mà
lại bảo là đang ở nhà CapCut. Nguyên nhân: dòng nhật ký
`Bắt đầu tự hành · mục tiêu: Mở CapCut, tạo dự án mới…` nằm ngay trên màn hình,
chứa đúng cụm `du an moi`, nên `screenKind()` khớp.

```
Bắt đầu tự hành · mục tiêu: …
Chưa ở CapCut (đang thấy: vn.nang.aieditor) — mở CapCut…
Đã gửi lệnh mở CapCut — chờ 2.5s
Bước 1 · nhìn màn hình: 50 phần tử, 3 cửa sổ, pkg=com.lemon.lvoverseas [CapCut]
```

**Hết.** Không có dòng nào sau đó. Agent vào được CapCut, đọc được 50 phần tử,
rồi **đứng im**. Đó là "Vẫn vậy".

## Lỗi I — treo mạng (lỗi nặng nhất)

`AiCore.post()` đặt `readTimeout = 90` giây. `sendWithFallback()` thử tối đa
**6 model Gemini** khi gặp lỗi. `decide()` gọi model **3 lần**. Cộng lại:

```
90s × 6 model × 3 lần = 1620 giây = 27 PHÚT
```

Gemini trả 503 liên tục trên máy người dùng, nên mỗi bước agent chờ tới 27 phút
trước khi chịu thua và dùng bộ não cục bộ. Người dùng thấy app đứng im và bấm
Dừng — đúng như nhật ký 1.4.3 (`[X] Đã dừng theo yêu cầu · 1 bước`).

**Sửa ba lớp:**

1. `connectTimeout` 20s → **8s**, `readTimeout` 90s → **22s**. Một model không
   trả lời trong 22 giây thì coi như chết, đổi model khác.
2. Thêm `NET_BUDGET_MS = 25_000` — ngân sách cho **toàn bộ** mạng của một bước.
   Mọi lời gọi được bọc trong `withTimeoutOrNull(remaining(deadline))`. Hết
   ngân sách thì dừng thử, dùng bộ não cục bộ, đi tiếp bước sau.
3. Phát tín hiệu ra nhật ký để không còn màn hình đứng im:
   `Bước N · đang quyết định…`, `Đang hỏi model (lần 1/3, còn 24s)…`,
   `Hết ngân sách chờ model ở bước này — dùng bộ não cục bộ`.

## Lỗi J — phải có đường tắt không cần model

Kể cả đã có ngân sách 25 giây, việc gì cũng hỏi model là sai thiết kế. Nút
"Tạo dự án mới" của CapCut thì nhìn là biết, không cần AI.

**Sửa:** thêm `LocalBrain.fastPath()` chạy **trước** mọi lời gọi mạng. Nó chỉ
trả về kết quả khi màn hình có nút rất rõ:

| Màn hình | Nút | Hành động |
|---|---|---|
| bất kỳ | nút đóng bảng phụ (nhãn ngắn, đúng từ) | bấm ngay |
| nhà CapCut | "Dự án mới" / "Tạo dự án" | bấm ngay |
| chọn media | "Thêm" / "Tiếp" / "Xong" | bấm ngay |
| trình dựng + mục tiêu có "xuất" | "Xuất" / "Export" | bấm ngay |

Màn hình mơ hồ thì mới hỏi model. Nhờ vậy trên máy có Gemini 503, agent vẫn đi
được những bước đầu mà không chờ giây nào.

## Lỗi K — báo nhầm màn hình

`screenKind()` gộp **mọi** nhãn trên màn hình rồi tìm cụm từ. Dòng nhật ký
"mục tiêu: … tạo dự án mới" bị tính là nút CapCut.

**Sửa hai lớp:**

1. Chỉ xét nhãn **ngắn** (≤ 60 ký tự) và loại hẳn nhãn chứa `muc tieu`,
   `bat dau tu hanh`, `tu kiem tra`, `nhat ky`. Dòng log dài bị loại.
2. `Diagnostics` chỉ in dòng `Màn hình nhận ra:` khi **đang thật sự ở CapCut**.
   Ở app của mình thì không in gì.

## Ghi chú: cử chỉ bị huỷ

Báo cáo 1.4.4 có dòng:

```
lỗi gần nhất: Hệ thống HUỶ cử chỉ (onCancelled) — không có cú chạm nào
```

Đây **không** phải lỗi quyền. `tapSelfTest` vẫn trả `onCompleted` — app chạm
được thật. `onCancelled` xảy ra khi cử chỉ đang chạy mà cửa sổ đổi (CapCut
chuyển màn hình giữa lúc chạm). Code đã xử lý: `tapAt()` thất bại thì
`ACT_TAP` chuyển sang `clickNodeVerified`, và ngược lại. Tôi để nguyên, chỉ ghi
lại đây để lần sau không ai nhầm nó với lỗi quyền.

## Tệp đã thay đổi

| Tệp | Thay đổi |
|---|---|
| `ai/AiCore.kt` | `connectTimeout` 8s, `readTimeout` 22s |
| `agent/AutonomousAgent.kt` | `NET_BUDGET_MS = 25_000`; `fastPath()` gọi trước; `withTimeoutOrNull` cho vision và ask; `remaining(deadline)`; `isTransient` nhận thêm "hết thời gian"; emit `đang quyết định…` và `Đang hỏi model…`; import `withTimeoutOrNull` |
| `agent/LocalBrain.kt` | Thêm `fastPath()`; `screenKind()` chỉ xét nhãn ≤ 60 ký tự và loại dòng log |
| `agent/Diagnostics.kt` | Chỉ in `Màn hình nhận ra:` khi đang ở CapCut |
| `app/build.gradle.kts` | `versionCode 19`, `versionName "1.4.5"` |
| `todo.md` | Thêm mục "Bản 1.4.5" |

## Kiểm chứng máy

- `BUILD SUCCESSFUL in 1m 18s`
- `output-metadata.json`: `versionCode: 19`, `versionName: "1.4.5"`
- `apksigner verify --print-certs` → `ccde37972946a698471149186be6e20fafa63a23fb10339189d11921324456a4`
  (không đổi → **cài đè được**)
- SHA-256 APK: `bf0ac2af5de25bb7796f359de4f801738a84ecb931a264d5edad9366252f06a9`
  (khác 1.4.4 `7cf273ad…`)
- Dung lượng: 11.701.647 bytes
- Xác minh dex chứa: `đang quyết định` ✓, `Đang hỏi model` ✓,
  `Hết ngân sách chờ model` ✓, `Bấm ngay theo màn hình` ✓
- Release `v1.4.5`: asset `uploaded`, HTTP 200, `content-length: 11701647`

## Cách kiểm tra trên máy

1. Cài đè `NANG-AI-EDITOR-1.4.5.apk`.
2. Bấm **"Tự kiểm tra"** khi đang ở app mình. Dòng `Màn hình nhận ra:` **phải
   biến mất** — vì đang không ở CapCut. Nếu vẫn hiện, bản mới chưa cài được.
3. Bấm **"Để AI tự làm"**. Nhật ký mới phải **chạy tiếp qua nhiều bước**, không
   dừng ở "Bước 1". Bạn sẽ thấy:
   - `Bước 1 · đang quyết định…`
   - `🧠 [màn hình: nhà CapCut (có nút Dự án mới)] Đang ở nhà CapCut — bấm "…" để mở dự án mới.`
   - hoặc `Đang hỏi model (lần 1/3, còn 24s)…` nếu màn hình mơ hồ
   - `▶ bấm #…` rồi `✓ màn hình đã đổi`

## Điều tôi vẫn chưa biết

- Tôi **chưa biết** CapCut trên máy bạn đặt tên nút là gì. Nếu là icon `+` không
  chữ thì `fastPath` không nhận ra, phải nhờ model — mà model đang 503.
- Tôi **chưa biết** bố cục màn hình thư viện media của bản CapCut bạn dùng.
- Tôi **chưa biết** CapCut có hỏi quyền thư viện ảnh sau khi bấm "Dự án mới"
  không.

Nhưng lần này khác ở một điểm quan trọng: **agent không còn treo**. Dù model
chết hoàn toàn, nó vẫn đi tiếp bằng bộ não cục bộ và ghi lại từng bước. Nhật ký
mới sẽ cho tôi biết nó dừng ở màn hình nào — đó là thứ tôi cần, hơn mọi suy đoán.
